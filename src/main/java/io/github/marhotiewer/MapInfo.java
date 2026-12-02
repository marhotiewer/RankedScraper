package io.github.marhotiewer;

import com.fasterxml.jackson.core.json.JsonReadFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Display details of a downloaded map, read from the {@code Info.dat} in its folder.
 * Supports info v2 and v4. File names are matched case-insensitively, like the game does on Windows.
 *
 * <pre>
 * MapInfo info = MapInfo.read(Path.of("CustomLevels/1a2b (Song - Mapper)"));
 * </pre>
 *
 * <p>Requires Java 17+ and Jackson (com.fasterxml.jackson.core:jackson-databind).
 *
 * @param subTitle     the song's sub name, or "" if none
 * @param bpm          beats per minute, or 0 if unknown
 * @param difficulties distinct difficulty names from easiest to hardest, e.g. ["Hard", "Expert", "Expert+"]
 * @param coverImage   the cover image file, or null if missing
 */
public record MapInfo(String subTitle, double bpm, List<String> difficulties, Path coverImage) {

    /** All difficulties in game order, with the names shown to players. */
    private static final String[][] DIFFICULTIES = {
            {"Easy", "Easy"}, {"Normal", "Normal"}, {"Hard", "Hard"},
            {"Expert", "Expert"}, {"ExpertPlus", "Expert+"},
    };

    private static final JsonMapper JSON = JsonMapper.builder()
            .enable(JsonReadFeature.ALLOW_JAVA_COMMENTS, JsonReadFeature.ALLOW_TRAILING_COMMA) // like the game
            .build();

    /** @throws IOException if the folder has no readable, valid {@code Info.dat} */
    public static MapInfo read(Path songFolder) throws IOException {
        Path infoFile = findFile(songFolder, "Info.dat");
        if (infoFile == null) throw new IOException("No Info.dat found in " + songFolder);

        JsonNode info = JSON.readTree(Files.readAllBytes(infoFile)); // Jackson skips a byte-order mark
        if (info == null || !info.isObject()) throw new IOException("Invalid Info.dat in " + songFolder);

        boolean v4 = info.has("version") && info.path("version").asText().matches("\\s*[4-9].*");
        String subTitle = v4 ? info.path("song").path("subTitle").asText("") : info.path("_songSubName").asText("");
        double bpm = v4 ? info.path("audio").path("bpm").asDouble(0) : info.path("_beatsPerMinute").asDouble(0);
        String cover = v4 ? info.path("coverImageFilename").asText("") : info.path("_coverImageFilename").asText("");

        Set<String> found = new LinkedHashSet<>();
        if (v4) {
            for (JsonNode diff : info.path("difficultyBeatmaps")) found.add(diff.path("difficulty").asText(""));
        } else {
            for (JsonNode set : info.path("_difficultyBeatmapSets")) {
                for (JsonNode diff : set.path("_difficultyBeatmaps")) found.add(diff.path("_difficulty").asText(""));
            }
        }
        List<String> difficulties = new ArrayList<>();
        for (String[] d : DIFFICULTIES) {
            if (found.stream().anyMatch(f -> f.equalsIgnoreCase(d[0]))) difficulties.add(d[1]);
        }

        Path coverImage = cover.isBlank() ? null : findFile(songFolder, cover);
        return new MapInfo(subTitle.trim(), bpm, List.copyOf(difficulties), coverImage);
    }

    /** The file with this name inside the folder (case-insensitive), or null. Never leaves the folder. */
    private static Path findFile(Path folder, String name) throws IOException {
        Path exact;
        try {
            exact = folder.resolve(name).normalize();
        } catch (InvalidPathException e) {
            return null;
        }
        if (!exact.startsWith(folder.normalize())) return null; // e.g. "../something"
        if (Files.isRegularFile(exact)) return exact;

        if (!Files.isDirectory(folder)) return null;
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                if (entry.getFileName().toString().equalsIgnoreCase(name) && Files.isRegularFile(entry)) return entry;
            }
        }
        return null;
    }
}
