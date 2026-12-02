package io.github.marhotiewer;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes the SHA-1 level hash of a custom Beat Saber map folder, exactly as SongCore does
 * (see SongCore {@code Utilities/Hashing.cs}). The result is the 40-character lowercase hex
 * string used in level IDs ({@code custom_level_<HASH>}, where the game uses uppercase) and by BeatSaver.
 *
 * <p>The hash is SHA-1 over, in order:
 * <ol>
 *   <li>the UTF-8 bytes of the {@code Info.dat} text (a leading byte-order mark is not included);</li>
 *   <li>for info v2/v3: every {@code _difficultyBeatmapSets[]._difficultyBeatmaps[]._beatmapFilename};</li>
 *   <li>for info v4: {@code audio.audioDataFilename}, then for every {@code difficultyBeatmaps[]}
 *       its {@code beatmapDataFilename} followed by its {@code lightshowDataFilename}.</li>
 * </ol>
 * Referenced files that do not exist are skipped; files referenced more than once are hashed
 * each time they are referenced (e.g. a lightshow file shared by several difficulties).
 *
 * <p>Usage: {@code String hash = BeatmapHasher.hash(Path.of("CustomLevels/1a2b (Song - Mapper)"));}
 *
 * <p>This class has no dependencies and is thread-safe.
 */
public final class BeatmapHasher {

    private static final String INFO_FILENAME = "Info.dat";
    private static final int BUFFER_SIZE = 64 * 1024; // v4 maps hash the audio file too
    private static final char[] HEX = "0123456789abcdef".toCharArray();

    private BeatmapHasher() {
    }

    /**
     * Computes the level hash of the given custom song folder.
     *
     * @param songFolder the folder containing {@code Info.dat}
     * @return the 40-character lowercase hexadecimal SHA-1 hash
     * @throws IOException if the folder or {@code Info.dat} cannot be read, or {@code Info.dat}
     *                     is not a valid map info file
     */
    public static String hash(Path songFolder) throws IOException {
        if (songFolder == null) {
            throw new IllegalArgumentException("songFolder must not be null");
        }
        if (!Files.isDirectory(songFolder)) {
            throw new IOException("Not a directory: " + songFolder);
        }

        Path infoFile = resolveFile(songFolder, INFO_FILENAME);
        if (infoFile == null) {
            throw new IOException("No " + INFO_FILENAME + " found in " + songFolder);
        }

        String infoText = readText(infoFile);
        Map<String, Object> info;
        try {
            info = asObject(new JsonParser(infoText).parseDocument(), INFO_FILENAME);
        } catch (IllegalArgumentException e) {
            throw new IOException("Invalid " + INFO_FILENAME + " in " + songFolder + ": " + e.getMessage(), e);
        }

        List<String> referencedFiles = majorVersion(info) >= 4
                ? referencedFilesV4(info)
                : referencedFilesV2(info);

        MessageDigest sha1 = newSha1();
        sha1.update(infoText.getBytes(StandardCharsets.UTF_8));

        byte[] buffer = new byte[BUFFER_SIZE];
        for (String fileName : referencedFiles) {
            Path file = resolveFile(songFolder, fileName);
            if (file == null) {
                continue; // SongCore silently skips files that do not exist
            }
            try (InputStream in = Files.newInputStream(file)) {
                int read;
                while ((read = in.read(buffer)) > 0) {
                    sha1.update(buffer, 0, read);
                }
            }
        }

        return toHex(sha1.digest());
    }

    // ---------------------------------------------------------------- info.dat structure

    /** Info v2 / v2.1: _difficultyBeatmapSets[]._difficultyBeatmaps[]._beatmapFilename */
    private static List<String> referencedFilesV2(Map<String, Object> info) {
        List<String> files = new ArrayList<>();
        for (Object set : asArray(info.get("_difficultyBeatmapSets"))) {
            if (!(set instanceof Map)) {
                continue;
            }
            for (Object diff : asArray(((Map<?, ?>) set).get("_difficultyBeatmaps"))) {
                if (diff instanceof Map) {
                    addIfString(files, ((Map<?, ?>) diff).get("_beatmapFilename"));
                }
            }
        }
        return files;
    }

    /** Info v4: audio.audioDataFilename, then per difficulty beatmapDataFilename + lightshowDataFilename */
    private static List<String> referencedFilesV4(Map<String, Object> info) {
        List<String> files = new ArrayList<>();
        Object audio = info.get("audio");
        if (audio instanceof Map) {
            addIfString(files, ((Map<?, ?>) audio).get("audioDataFilename"));
        }
        for (Object diff : asArray(info.get("difficultyBeatmaps"))) {
            if (diff instanceof Map) {
                Map<?, ?> d = (Map<?, ?>) diff;
                addIfString(files, d.get("beatmapDataFilename"));
                addIfString(files, d.get("lightshowDataFilename"));
            }
        }
        return files;
    }

    /** Reads the major version from "version" (v4+) or "_version" (v2); defaults to 2 like the game. */
    private static int majorVersion(Map<String, Object> info) {
        Object version = info.containsKey("version") ? info.get("version") : info.get("_version");
        if (version instanceof String) {
            String s = ((String) version).trim();
            int end = 0;
            while (end < s.length() && Character.isDigit(s.charAt(end))) {
                end++;
            }
            if (end > 0 && end < 10) {
                return Integer.parseInt(s.substring(0, end));
            }
        }
        return 2;
    }

    private static void addIfString(List<String> files, Object value) {
        if (value instanceof String && !((String) value).isEmpty()) {
            files.add((String) value);
        }
    }

    private static List<?> asArray(Object value) {
        return value instanceof List ? (List<?>) value : Collections.emptyList();
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object value, String what) {
        if (!(value instanceof Map)) {
            throw new IllegalArgumentException(what + " must be a JSON object");
        }
        return (Map<String, Object>) value;
    }

    // ---------------------------------------------------------------- file helpers

    /**
     * Resolves a file name inside the folder, returning null if it is not an existing regular file.
     * Beat Saber runs on Windows where names are case-insensitive, so if the exact name does not
     * exist a case-insensitive match is used (this matters on Linux/macOS).
     */
    private static Path resolveFile(Path folder, String fileName) throws IOException {
        Path exact;
        try {
            exact = folder.resolve(fileName).normalize();
        } catch (RuntimeException e) { // InvalidPathException: characters illegal on this platform
            return null;
        }
        if (!exact.startsWith(folder.normalize())) {
            return null; // e.g. "../something": a map never references files outside its own folder
        }
        if (Files.isRegularFile(exact)) {
            return exact;
        }
        // Only attempt a case-insensitive match for plain names (no sub-directories).
        if (fileName.indexOf('/') >= 0 || fileName.indexOf('\\') >= 0) {
            return null;
        }
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(folder)) {
            for (Path entry : entries) {
                if (entry.getFileName().toString().equalsIgnoreCase(fileName) && Files.isRegularFile(entry)) {
                    return entry;
                }
            }
        }
        return null;
    }

    /**
     * Reads text the way .NET's File.ReadAllText does: honours and strips a UTF-8/16/32 byte-order
     * mark, otherwise decodes as UTF-8 (malformed bytes become U+FFFD).
     */
    private static String readText(Path file) throws IOException {
        byte[] b = Files.readAllBytes(file);
        int offset = 0;
        Charset charset = StandardCharsets.UTF_8;
        if (startsWith(b, 0xEF, 0xBB, 0xBF)) {
            offset = 3;
        } else if (startsWith(b, 0xFF, 0xFE, 0x00, 0x00)) {
            charset = Charset.forName("UTF-32LE");
            offset = 4;
        } else if (startsWith(b, 0x00, 0x00, 0xFE, 0xFF)) {
            charset = Charset.forName("UTF-32BE");
            offset = 4;
        } else if (startsWith(b, 0xFF, 0xFE)) {
            charset = StandardCharsets.UTF_16LE;
            offset = 2;
        } else if (startsWith(b, 0xFE, 0xFF)) {
            charset = StandardCharsets.UTF_16BE;
            offset = 2;
        }
        return new String(b, offset, b.length - offset, charset);
    }

    private static boolean startsWith(byte[] data, int... prefix) {
        if (data.length < prefix.length) {
            return false;
        }
        for (int i = 0; i < prefix.length; i++) {
            if ((data[i] & 0xFF) != prefix[i]) {
                return false;
            }
        }
        return true;
    }

    private static MessageDigest newSha1() {
        try {
            return MessageDigest.getInstance("SHA-1");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-1 is required by every Java platform", e);
        }
    }

    private static String toHex(byte[] bytes) {
        char[] out = new char[bytes.length * 2];
        for (int i = 0; i < bytes.length; i++) {
            out[i * 2] = HEX[(bytes[i] >> 4) & 0xF];
            out[i * 2 + 1] = HEX[bytes[i] & 0xF];
        }
        return new String(out);
    }

    // ---------------------------------------------------------------- minimal JSON parser

    /**
     * A small JSON parser producing Map / List / String / Double / Boolean / null.
     * Like Newtonsoft.Json (used by the game), it tolerates comments and trailing commas.
     */
    private static final class JsonParser {
        /** Real Info.dat files nest a few levels deep; a limit keeps corrupt files from overflowing the stack. */
        private static final int MAX_DEPTH = 512;

        private final String s;
        private int pos;
        private int depth;

        JsonParser(String s) {
            this.s = s;
        }

        Object parseDocument() {
            Object value = parseValue();
            skipWhitespace();
            if (pos < s.length()) {
                throw error("Unexpected trailing content");
            }
            return value;
        }

        private Object parseValue() {
            skipWhitespace();
            if (pos >= s.length()) {
                throw error("Unexpected end of input");
            }
            char c = s.charAt(pos);
            switch (c) {
                case '{': return nested(this::parseObject);
                case '[': return nested(this::parseArray);
                case '"': return parseString();
                case 't': expectWord("true"); return Boolean.TRUE;
                case 'f': expectWord("false"); return Boolean.FALSE;
                case 'n': expectWord("null"); return null;
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) {
                        return parseNumber();
                    }
                    throw error("Unexpected character '" + c + "'");
            }
        }

        private Object nested(java.util.function.Supplier<Object> parse) {
            if (++depth > MAX_DEPTH) {
                throw error("Nested more than " + MAX_DEPTH + " levels deep");
            }
            try {
                return parse.get();
            } finally {
                depth--;
            }
        }

        private Map<String, Object> parseObject() {
            Map<String, Object> map = new LinkedHashMap<>();
            pos++; // '{'
            while (true) {
                skipWhitespace();
                if (peek() == '}') {
                    pos++;
                    return map;
                }
                if (peek() != '"') {
                    throw error("Expected property name");
                }
                String key = parseString();
                skipWhitespace();
                expect(':');
                map.put(key, parseValue());
                skipWhitespace();
                if (peek() == ',') {
                    pos++;
                } else if (peek() != '}') {
                    throw error("Expected ',' or '}'");
                }
            }
        }

        private List<Object> parseArray() {
            List<Object> list = new ArrayList<>();
            pos++; // '['
            while (true) {
                skipWhitespace();
                if (peek() == ']') {
                    pos++;
                    return list;
                }
                list.add(parseValue());
                skipWhitespace();
                if (peek() == ',') {
                    pos++;
                } else if (peek() != ']') {
                    throw error("Expected ',' or ']'");
                }
            }
        }

        private String parseString() {
            pos++; // opening quote
            StringBuilder sb = new StringBuilder();
            while (true) {
                if (pos >= s.length()) {
                    throw error("Unterminated string");
                }
                char c = s.charAt(pos++);
                if (c == '"') {
                    return sb.toString();
                }
                if (c != '\\') {
                    sb.append(c);
                    continue;
                }
                if (pos >= s.length()) {
                    throw error("Unterminated escape sequence");
                }
                char e = s.charAt(pos++);
                switch (e) {
                    case '"': sb.append('"'); break;
                    case '\\': sb.append('\\'); break;
                    case '/': sb.append('/'); break;
                    case 'b': sb.append('\b'); break;
                    case 'f': sb.append('\f'); break;
                    case 'n': sb.append('\n'); break;
                    case 'r': sb.append('\r'); break;
                    case 't': sb.append('\t'); break;
                    case 'u':
                        if (pos + 4 > s.length()) {
                            throw error("Invalid unicode escape");
                        }
                        try {
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                        } catch (NumberFormatException ex) {
                            throw error("Invalid unicode escape");
                        }
                        pos += 4;
                        break;
                    default:
                        throw error("Invalid escape '\\" + e + "'");
                }
            }
        }

        private Double parseNumber() {
            int start = pos;
            while (pos < s.length() && "+-0123456789.eE".indexOf(s.charAt(pos)) >= 0) {
                pos++;
            }
            try {
                return Double.valueOf(s.substring(start, pos));
            } catch (NumberFormatException e) {
                throw error("Invalid number");
            }
        }

        private void expectWord(String word) {
            if (!s.startsWith(word, pos)) {
                throw error("Expected '" + word + "'");
            }
            pos += word.length();
        }

        private void expect(char c) {
            if (peek() != c) {
                throw error("Expected '" + c + "'");
            }
            pos++;
        }

        private char peek() {
            return pos < s.length() ? s.charAt(pos) : '\0';
        }

        private void skipWhitespace() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (Character.isWhitespace(c) || c == '﻿') {
                    pos++;
                } else if (c == '/' && s.startsWith("//", pos)) {
                    int end = s.indexOf('\n', pos);
                    pos = end < 0 ? s.length() : end + 1;
                } else if (c == '/' && s.startsWith("/*", pos)) {
                    int end = s.indexOf("*/", pos + 2);
                    if (end < 0) {
                        throw error("Unterminated comment");
                    }
                    pos = end + 2;
                } else {
                    return;
                }
            }
        }

        private IllegalArgumentException error(String message) {
            int line = 1;
            for (int i = 0; i < Math.min(pos, s.length()); i++) {
                if (s.charAt(i) == '\n') {
                    line++;
                }
            }
            return new IllegalArgumentException(message + " at line " + line);
        }
    }
}
