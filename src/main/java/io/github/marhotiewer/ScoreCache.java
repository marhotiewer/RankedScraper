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
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Saves the linked players' profiles and ranked scores to a JSON file and reads them back, so
 * scores show instantly on the next start. A file from another version, or a damaged one, reads as empty.
 */
public final class ScoreCache {

    /** One platform's saved player and scores. */
    public record Entry(PlayerProfile profile, Instant fetchedAt, List<PlayerScore> scores) { }

    static final int VERSION = 1;
    private static final JsonMapper JSON = new JsonMapper();

    private ScoreCache() {
    }

    public static void save(Path file, Map<Platform, Entry> entries) throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("version", VERSION);
        ObjectNode players = root.putObject("players");
        for (Map.Entry<Platform, Entry> e : entries.entrySet()) {
            Entry entry = e.getValue();
            PlayerProfile p = entry.profile();
            ObjectNode o = players.putObject(e.getKey().name());
            o.put("fetchedAt", entry.fetchedAt().toString());
            ObjectNode po = o.putObject("profile");
            po.put("id", p.id());
            po.put("name", p.name());
            po.put("avatarUrl", p.avatarUrl());
            po.put("country", p.country());
            po.put("pp", p.pp());
            po.put("rank", p.rank());
            po.put("countryRank", p.countryRank());
            po.put("averageRankedAccuracy", p.averageRankedAccuracy());
            po.put("rankedPlayCount", p.rankedPlayCount());
            ArrayNode scores = o.putArray("scores");
            for (PlayerScore s : entry.scores()) {
                ObjectNode so = scores.addObject();
                so.put("leaderboardId", s.leaderboardId());
                so.put("hash", s.hash());
                so.put("characteristic", s.characteristic());
                so.put("difficulty", s.difficulty());
                so.put("accuracy", s.accuracy());
                so.put("pp", s.pp());
                so.put("rank", s.rank());
                so.put("missedNotes", s.missedNotes());
                so.put("badCuts", s.badCuts());
                so.put("fullCombo", s.fullCombo());
                so.put("modifiers", s.modifiers());
                so.put("timeSet", s.timeSet());
            }
        }
        HashCache.writeAtomically(file, JSON.writeValueAsBytes(root));
    }

    /** The saved entries; empty if there are none or the file cannot be used. */
    public static Map<Platform, Entry> load(Path file) {
        Map<Platform, Entry> result = new EnumMap<>(Platform.class);
        if (file == null || !Files.isRegularFile(file)) return result;
        try {
            JsonNode root = JSON.readTree(file.toFile());
            if (root == null || root.path("version").asInt() != VERSION) return result;
            for (Platform platform : Platform.values()) {
                JsonNode o = root.path("players").path(platform.name());
                if (o.isMissingNode()) continue;
                JsonNode p = o.path("profile");
                PlayerProfile profile = new PlayerProfile(platform, p.path("id").asText(), p.path("name").asText(),
                        p.path("avatarUrl").asText(), p.path("country").asText(), p.path("pp").asDouble(),
                        p.path("rank").asInt(), p.path("countryRank").asInt(), p.path("averageRankedAccuracy").asDouble(),
                        p.path("rankedPlayCount").asInt());
                List<PlayerScore> scores = new ArrayList<>();
                for (JsonNode s : o.path("scores")) {
                    scores.add(new PlayerScore(platform, s.path("leaderboardId").asText(), s.path("hash").asText(),
                            s.path("characteristic").asText(), s.path("difficulty").asText(), s.path("accuracy").asDouble(-1),
                            s.path("pp").asDouble(), s.path("rank").asInt(), s.path("missedNotes").asInt(),
                            s.path("badCuts").asInt(), s.path("fullCombo").asBoolean(), s.path("modifiers").asText(),
                            s.path("timeSet").asLong()));
                }
                result.put(platform, new Entry(profile, Instant.parse(o.path("fetchedAt").asText()), List.copyOf(scores)));
            }
            return result;
        } catch (IOException | RuntimeException e) {
            return new EnumMap<>(Platform.class); // damaged: as if never fetched
        }
    }
}
