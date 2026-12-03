package io.github.marhotiewer;

import com.fasterxml.jackson.core.JacksonException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * A Beat Saber playlist file ({@code .bplist}, or {@code .json} in the same format) as read from
 * disk: title, author, description, cover image and songs, plus the {@link PlaylistRecipe} if
 * RankedScraper made it from filters.
 *
 * <p>The editing methods change the file itself and keep every field they do not know about
 * (other mods store their own data in playlists). Immutable; read it again after a change.
 *
 * @param path        the file
 * @param title       the playlist title (the file name if it has none)
 * @param author      "" if none
 * @param description "" if none
 * @param image       the cover image bytes (PNG or JPEG), or null if none or unreadable
 * @param songs       the songs that have a level hash, in playlist order
 * @param recipe      the filters it was made from, or null if it was not made by RankedScraper's filters
 * @param modified    the file's last-modified time in epoch milliseconds
 */
public record PlaylistFile(Path path, String title, String author, String description, byte[] image,
                           List<Song> songs, PlaylistRecipe recipe, long modified) {

    /**
     * One song of a playlist.
     *
     * @param hash         lowercase level hash
     * @param key          BeatSaver key ("" if not given)
     * @param name         song name ("" if not given)
     * @param mapper       level author ("" if not given)
     * @param difficulties the difficulties the playlist highlights ({@link RankedDifficulty#ORDER} names), may be empty
     */
    public record Song(String hash, String key, String name, String mapper, List<Difficulty> difficulties) {
        public Song {
            difficulties = List.copyOf(difficulties);
        }
    }

    /** A highlighted difficulty: game mode and the game's name for it (e.g. "ExpertPlus"). */
    public record Difficulty(String characteristic, String name) { }

    /** A file in the Playlists folder that could not be read as a playlist. */
    public record Unreadable(Path path, String reason) { }

    /** Everything found in a Playlists folder. */
    public record Scan(List<PlaylistFile> playlists, List<Unreadable> unreadable) { }

    /** Where the recipe is kept inside the playlist's customData. */
    static final String RECIPE_FIELD = "rankedScraper";

    private static final JsonMapper JSON = new JsonMapper();
    private static final Pattern HASH = Pattern.compile("[0-9a-f]{40}");
    /** Subfolders are categories in game; PlaylistManager shows a few levels of them. */
    private static final int MAX_DEPTH = 4;

    public PlaylistFile {
        songs = List.copyOf(songs);
    }

    /** True if RankedScraper made it from filters, so it can be made again with newer scores. */
    public boolean hasRecipe() {
        return recipe != null;
    }

    /** The lowercase hashes of the songs. */
    public Set<String> hashes() {
        Set<String> set = new LinkedHashSet<>();
        for (Song s : songs) set.add(s.hash());
        return set;
    }

    // ---------------------------------------------------------------- reading

    /** Reads every playlist in the folder and its subfolders, sorted by title. A missing folder gives none. */
    public static Scan readAll(Path dir) throws IOException {
        List<PlaylistFile> found = new ArrayList<>();
        List<Unreadable> unreadable = new ArrayList<>();
        if (dir == null || !Files.isDirectory(dir)) return new Scan(List.of(), List.of());
        List<Path> files;
        try (Stream<Path> walk = Files.walk(dir, MAX_DEPTH)) {
            files = walk.filter(Files::isRegularFile).filter(PlaylistFile::isPlaylistName).sorted().toList();
        } catch (java.io.UncheckedIOException e) { // e.g. a subfolder that cannot be read
            throw e.getCause();
        }
        for (Path f : files) {
            try {
                found.add(read(f));
            } catch (IOException e) {
                // a .json file that is something else entirely is not worth a warning
                if (!f.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")) {
                    unreadable.add(new Unreadable(f, e.getMessage() == null ? e.toString() : e.getMessage()));
                }
            }
        }
        found.sort(Comparator.comparing((PlaylistFile p) -> p.title().toLowerCase(Locale.ROOT)).thenComparing(PlaylistFile::path));
        return new Scan(List.copyOf(found), List.copyOf(unreadable));
    }

    static boolean isPlaylistName(Path p) {
        String n = p.getFileName().toString().toLowerCase(Locale.ROOT);
        return n.endsWith(".bplist") || n.endsWith(".json");
    }

    /** Reads one playlist. */
    public static PlaylistFile read(Path file) throws IOException {
        ObjectNode root = tree(file);
        String fileTitle = file.getFileName().toString().replaceFirst("\\.[^.]+$", "");
        String title = text(root, "playlistTitle");
        List<Song> songs = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (JsonNode s : root.path("songs")) {
            String hash = hashOf(s);
            if (hash.isEmpty() || !seen.add(hash)) continue; // e.g. a key-only entry; PlaylistManager skips those too
            List<Difficulty> diffs = new ArrayList<>();
            for (JsonNode d : s.path("difficulties")) {
                String name = RankedDifficulty.canonicalName(d.path("name").asText(""));
                if (!name.isEmpty()) diffs.add(new Difficulty(d.path("characteristic").asText("Standard"), name));
            }
            songs.add(new Song(hash, text(s, "key").toLowerCase(Locale.ROOT), text(s, "songName"),
                    text(s, "levelAuthorName"), diffs));
        }
        PlaylistRecipe recipe = PlaylistRecipe.fromJson(root.path("customData").get(RECIPE_FIELD));
        return new PlaylistFile(file, title.isEmpty() ? fileTitle : title, text(root, "playlistAuthor"),
                text(root, "playlistDescription"), image(text(root, "image")), songs, recipe,
                Files.getLastModifiedTime(file).toMillis());
    }

    /** The lowercase hash of a song entry from "hash" or "levelid" (custom_level_HASH), or "". */
    static String hashOf(JsonNode song) {
        String hash = text(song, "hash").toLowerCase(Locale.ROOT);
        if (HASH.matcher(hash).matches()) return hash;
        String id = text(song, "levelid").toLowerCase(Locale.ROOT);
        if (id.startsWith("custom_level_")) {
            String h = id.substring("custom_level_".length());
            if (HASH.matcher(h).matches()) return h;
        }
        return "";
    }

    /** Decodes "data:image/png;base64,…", "base64,…" or bare base64; null if there is no usable image. */
    static byte[] image(String value) {
        if (value.isBlank()) return null;
        int comma = value.indexOf(',');
        String data = comma >= 0 && comma < 64 ? value.substring(comma + 1) : value;
        try {
            byte[] bytes = Base64.getMimeDecoder().decode(data.trim());
            return bytes.length == 0 ? null : bytes;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- editing

    /** Changes the title and description. */
    public static void edit(Path file, String title, String description) throws IOException {
        ObjectNode root = tree(file);
        root.put("playlistTitle", title.trim());
        root.put("playlistDescription", description == null ? "" : description.trim());
        save(file, root);
    }

    /** Removes these songs (lowercase hashes); returns how many entries were removed. */
    public static int removeSongs(Path file, Collection<String> hashes) throws IOException {
        ObjectNode root = tree(file);
        Set<String> remove = new HashSet<>();
        for (String h : hashes) remove.add(h.toLowerCase(Locale.ROOT));
        int removed = 0;
        JsonNode songs = root.path("songs");
        if (songs instanceof ArrayNode array) {
            for (int i = array.size() - 1; i >= 0; i--) {
                if (remove.contains(hashOf(array.get(i)))) {
                    array.remove(i);
                    removed++;
                }
            }
        }
        if (removed > 0) save(file, root);
        return removed;
    }

    /**
     * Adds ranked maps at the end, with their ranked difficulties on these platforms highlighted.
     * Maps already in the playlist are skipped. Returns how many were added.
     */
    public static int addSongs(Path file, Collection<RankedSong> add, Set<Platform> platforms) throws IOException {
        ObjectNode root = tree(file);
        ArrayNode songs = root.path("songs") instanceof ArrayNode a ? a : root.putArray("songs");
        Set<String> present = new HashSet<>();
        for (JsonNode s : songs) present.add(hashOf(s));
        int added = 0;
        for (RankedSong song : add) {
            if (!present.add(song.hash())) continue;
            List<RankedDifficulty> diffs = song.difficulties().stream().filter(d -> platforms.contains(d.platform())).toList();
            songs.add(PlaylistWriter.songJson(song, diffs));
            added++;
        }
        if (added > 0) save(file, root);
        return added;
    }

    // ---------------------------------------------------------------- helpers

    private static ObjectNode tree(Path file) throws IOException {
        JsonNode root;
        try {
            root = JSON.readTree(file.toFile());
        } catch (JacksonException e) {
            throw new IOException("Not a valid playlist: " + e.getOriginalMessage(), e);
        }
        if (!(root instanceof ObjectNode o) || (o.has("songs") && !o.path("songs").isArray())
                || (!o.has("songs") && !o.has("playlistTitle"))) {
            throw new IOException("Not a Beat Saber playlist");
        }
        return o;
    }

    private static void save(Path file, ObjectNode root) throws IOException {
        HashCache.writeAtomically(file, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(root));
    }

    private static String text(JsonNode node, String field) {
        JsonNode v = node.get(field);
        return v == null || v.isNull() || !v.isValueNode() ? "" : v.asText("").trim();
    }

    // records with arrays: compare by content, so equal files read twice are equal
    @Override
    public boolean equals(Object o) {
        return o instanceof PlaylistFile p && path.equals(p.path) && title.equals(p.title) && author.equals(p.author)
                && description.equals(p.description) && java.util.Arrays.equals(image, p.image) && songs.equals(p.songs)
                && java.util.Objects.equals(recipe, p.recipe) && modified == p.modified;
    }

    @Override
    public int hashCode() {
        return java.util.Objects.hash(path, title, songs.size(), modified);
    }

    @Override
    public String toString() {
        return "PlaylistFile[" + path + ", " + title + ", " + songs.size() + " songs]";
    }
}
