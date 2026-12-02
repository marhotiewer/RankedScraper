package io.github.marhotiewer;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Saves the merged ranked list to a JSON file and reads it back, so the app can show the last
 * synced list instantly (and offline) instead of fetching it on every start.
 *
 * <p>The format is versioned; a file from another version, or a damaged one, reads as empty.
 * Requires Jackson.
 */
public final class RankedListCache {

    /** A saved ranked list and when it was fetched. */
    public record Snapshot(Instant fetchedAt, List<RankedSong> songs) { }

    static final int VERSION = 2;
    private static final JsonMapper JSON = new JsonMapper();

    private RankedListCache() {
    }

    public static void save(Path file, Snapshot snapshot) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        root.put("fetchedAt", snapshot.fetchedAt().toString());
        ArrayNode songs = root.putArray("songs");
        for (RankedSong s : snapshot.songs()) {
            ObjectNode o = songs.addObject();
            o.put("hash", s.hash());
            o.put("name", s.name());
            o.put("subName", s.subName());
            o.put("artist", s.artist());
            o.put("mapper", s.mapper());
            o.put("key", s.key());
            o.put("coverUrl", s.coverUrl());
            o.put("bpm", s.bpm());
            o.put("duration", s.duration());
            o.put("rankedAt", s.rankedAt());
            ArrayNode platforms = o.putArray("rankedOn");
            for (Platform p : s.rankedOn()) platforms.add(p.name());
            ArrayNode diffs = o.putArray("difficulties");
            for (RankedDifficulty d : s.difficulties()) {
                ObjectNode od = diffs.addObject();
                od.put("platform", d.platform().name());
                od.put("characteristic", d.characteristic());
                od.put("difficulty", d.difficulty());
                od.put("stars", d.stars());
                od.put("leaderboardId", d.leaderboardId());
                od.put("rankedAt", d.rankedAt());
            }
        }
        HashCache.writeAtomically(file, JSON.writeValueAsBytes(root));
    }

    /** The saved list, or empty if there is none or it cannot be used. */
    public static Optional<Snapshot> load(Path file) {
        if (file == null || !Files.isRegularFile(file)) return Optional.empty();
        try {
            JsonNode root = JSON.readTree(file.toFile());
            if (root == null || root.path("version").asInt() != VERSION) return Optional.empty();
            Instant fetchedAt = Instant.parse(root.path("fetchedAt").asText());
            List<RankedSong> songs = new ArrayList<>();
            for (JsonNode o : root.path("songs")) {
                Set<Platform> platforms = EnumSet.noneOf(Platform.class);
                for (JsonNode p : o.path("rankedOn")) platforms.add(Platform.valueOf(p.asText()));
                List<RankedDifficulty> diffs = new ArrayList<>();
                for (JsonNode d : o.path("difficulties")) {
                    diffs.add(new RankedDifficulty(Platform.valueOf(d.path("platform").asText()),
                            d.path("characteristic").asText(), d.path("difficulty").asText(),
                            d.path("stars").asDouble(), d.path("leaderboardId").asText(), d.path("rankedAt").asLong()));
                }
                String hash = o.path("hash").asText("");
                if (!hash.matches("[0-9a-fA-F]{40}")) continue;
                songs.add(new RankedSong(hash, o.path("name").asText(), o.path("subName").asText(),
                        o.path("artist").asText(), o.path("mapper").asText(), o.path("key").asText(),
                        o.path("coverUrl").asText(), o.path("bpm").asDouble(), o.path("duration").asInt(),
                        o.path("rankedAt").asLong(), platforms, diffs));
            }
            return Optional.of(new Snapshot(fetchedAt, List.copyOf(songs)));
        } catch (IOException | RuntimeException e) {
            return Optional.empty(); // damaged: behave as if never synced
        }
    }
}
