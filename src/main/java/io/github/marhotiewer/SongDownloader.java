package io.github.marhotiewer;

import java.io.ByteArrayInputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Downloads a Beat Saber map zip by hash and extracts it into
 * {@code <songsRoot>/<folder name from the response>/}.
 *
 * The zip is downloaded and unpacked entirely in memory; only the extracted
 * files are written to disk. Extraction happens in a hidden temp folder that is
 * moved into place when complete, and an existing folder is never overwritten:
 * if the name is taken, a short hash suffix is added. Requires Java 11+, no
 * external dependencies.
 *
 * <pre>
 * Path folder = new SongDownloader().download("0123...40 hex chars", Path.of("D:/songs"));
 * </pre>
 */
public class SongDownloader {

    private static final String URL_TEMPLATE = "https://r2cdn.beatsaver.com/%s.zip";
    private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{40}");

    private static final int MAX_ATTEMPTS = 4;
    private static final long MAX_DOWNLOAD_BYTES = 200L * 1024 * 1024;   // compressed size cap
    private static final long MAX_EXTRACTED_BYTES = 1024L * 1024 * 1024; // zip-bomb guard
    private static final int MAX_FOLDER_NAME_LENGTH = 150;               // keeps Windows paths sane
    /** Temp folders start with a dot so {@link SongLibrary} and most tools ignore them. */
    private static final String TEMP_PREFIX = ".download-";

    private static final Set<String> WINDOWS_RESERVED = Set.of(
            "CON", "PRN", "AUX", "NUL",
            "COM1", "COM2", "COM3", "COM4", "COM5", "COM6", "COM7", "COM8", "COM9",
            "LPT1", "LPT2", "LPT3", "LPT4", "LPT5", "LPT6", "LPT7", "LPT8", "LPT9");

    // filename*=UTF-8''percent%20encoded   (RFC 5987/6266)
    private static final Pattern FILENAME_STAR = Pattern.compile(
            "filename\\*\\s*=\\s*([^']*)'[^']*'([^;]+)", Pattern.CASE_INSENSITIVE);
    // filename="quoted name.zip"
    private static final Pattern FILENAME_QUOTED = Pattern.compile(
            "filename\\s*=\\s*\"((?:[^\"\\\\]|\\\\.)*)\"", Pattern.CASE_INSENSITIVE);
    // filename=unquoted.zip
    private static final Pattern FILENAME_PLAIN = Pattern.compile(
            "filename\\s*=\\s*([^;\"]+)", Pattern.CASE_INSENSITIVE);

    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /**
     * Downloads and extracts the map.
     *
     * @param hash      the map hash (case-insensitive, 40 hex characters)
     * @param songsRoot directory that will contain the map folder, created if missing
     * @return the folder the map was extracted to
     * @throws FileNotFoundException if the CDN has no map for this hash (HTTP 404)
     * @throws IOException           on any other download or extraction failure
     */
    public Path download(String hash, Path songsRoot) throws IOException, InterruptedException {
        String normalizedHash = hash == null ? "" : hash.trim().toLowerCase(Locale.ROOT);
        if (!HASH_PATTERN.matcher(normalizedHash).matches()) {
            throw new IllegalArgumentException("Not a valid 40-character hex hash: " + hash);
        }

        HttpResponse<byte[]> response = fetch(String.format(URL_TEMPLATE, normalizedHash));

        String folderName = response.headers().firstValue("Content-Disposition")
                .flatMap(SongDownloader::filenameFromContentDisposition)
                .map(SongDownloader::stripZipExtension)
                .map(SongDownloader::sanitizeFolderName)
                .filter(name -> !name.isEmpty())
                .orElse(normalizedHash); // header missing or unusable: fall back to the hash

        Path root = songsRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);

        // Extract into a hidden temp folder first and move it into place only once complete,
        // so a crash or cancel never leaves a half-extracted song that looks installed.
        Path temp = root.resolve(TEMP_PREFIX + normalizedHash);
        deleteRecursivelyQuietly(temp); // leftover from an earlier, aborted run
        try {
            Files.createDirectories(temp);
            int files = extract(response.body(), temp);
            if (files == 0) {
                throw new IOException("Downloaded zip contained no files: " + normalizedHash);
            }
            Path target = freeFolder(root, folderName, normalizedHash);
            move(temp, target);
            return target;
        } finally {
            deleteRecursivelyQuietly(temp); // no-op after a successful move
        }
    }

    /**
     * Picks a folder name that does not exist yet. An existing folder with the same name holds
     * a different map or map version, so it is never merged into or overwritten.
     */
    private static Path freeFolder(Path root, String folderName, String hash) throws IOException {
        Path candidate = root.resolve(folderName);
        if (!Files.exists(candidate)) return candidate;

        String withHash = folderName + " (" + hash.substring(0, 8) + ")";
        for (int i = 1; i <= 100; i++) {
            candidate = root.resolve(i == 1 ? withHash : withHash + " " + i);
            if (!Files.exists(candidate)) return candidate;
        }
        throw new IOException("No free folder name for " + folderName + " in " + root);
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(from, to);
        }
    }

    // ---------------------------------------------------------------- download

    private HttpResponse<byte[]> fetch(String url) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "SongDownloader/1.0")
                .GET()
                .build();

        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long backoffMs = 1000L * (1L << (attempt - 1)); // 1s, 2s, 4s

            HttpResponse<byte[]> response = null;
            try {
                response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            } catch (IOException e) {
                lastError = e; // timeouts, resets, TLS hiccups: all worth retrying
            }

            if (response != null) {
                int status = response.statusCode();

                if (status == 200) {
                    if (response.body().length > MAX_DOWNLOAD_BYTES) {
                        throw new IOException("Download too large: " + response.body().length + " bytes");
                    }
                    return response;
                }
                if (status == 404) {
                    throw new FileNotFoundException("No map found at " + url);
                }
                if (status == 429 || status >= 500) {
                    lastError = new IOException("HTTP " + status + " from " + url);
                    backoffMs = response.headers().firstValue("Retry-After")
                            .map(SongDownloader::parseRetryAfterMs)
                            .orElse(backoffMs);
                } else {
                    throw new IOException("HTTP " + status + " from " + url); // other 4xx: no point retrying
                }
            }
            if (attempt < MAX_ATTEMPTS) Thread.sleep(backoffMs);
        }
        throw new IOException("Giving up after " + MAX_ATTEMPTS + " attempts: " + url, lastError);
    }

    private static long parseRetryAfterMs(String value) {
        try {
            return Math.max(1, Long.parseLong(value.trim())) * 1000L;
        } catch (NumberFormatException e) {
            return 5000L;
        }
    }

    // ---------------------------------------------------------------- extraction

    /** Unpacks the zip bytes into targetDir. Returns the number of files written. */
    private static int extract(byte[] zipBytes, Path targetDir) throws IOException {
        int fileCount = 0;
        long totalBytes = 0;
        byte[] buffer = new byte[16 * 1024];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                String entryName = entry.getName().replace('\\', '/');

                Path out;
                try {
                    out = targetDir.resolve(entryName).normalize();
                } catch (InvalidPathException e) {
                    throw new IOException("Zip entry has an invalid name for this file system: " + entryName, e);
                }
                // zip-slip protection: nothing may land outside the target folder
                if (!out.startsWith(targetDir)) {
                    throw new IOException("Blocked zip entry outside target folder: " + entryName);
                }

                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                    continue;
                }

                Files.createDirectories(out.getParent());
                try (OutputStream os = Files.newOutputStream(out)) {
                    int read;
                    while ((read = zis.read(buffer)) != -1) {
                        totalBytes += read;
                        if (totalBytes > MAX_EXTRACTED_BYTES) {
                            throw new IOException("Extracted size exceeds limit, aborting");
                        }
                        os.write(buffer, 0, read);
                    }
                }
                fileCount++;
            }
        }
        return fileCount;
    }

    // ---------------------------------------------------------------- folder name

    /** Extracts the file name from a Content-Disposition header, handling UTF-8 variants. */
    static Optional<String> filenameFromContentDisposition(String header) {
        String value = fixUtf8ReadAsLatin1(header);

        // 1) RFC 5987 form wins when present: filename*=UTF-8''Darkness%20Swallows%20Life.zip
        Matcher m = FILENAME_STAR.matcher(value);
        if (m.find()) {
            String charsetName = m.group(1).trim();
            String encoded = m.group(2).trim().replace("+", "%2B"); // '+' is literal here, not a space
            try {
                return Optional.of(URLDecoder.decode(encoded,
                        charsetName.isEmpty() ? "UTF-8" : charsetName));
            } catch (IllegalArgumentException | java.io.UnsupportedEncodingException ignored) {
                // fall through to the plain filename forms
            }
        }

        // 2) filename="..."
        m = FILENAME_QUOTED.matcher(value);
        if (m.find()) {
            return Optional.of(m.group(1).replaceAll("\\\\(.)", "$1"));
        }

        // 3) filename=...
        m = FILENAME_PLAIN.matcher(value);
        if (m.find()) {
            return Optional.of(m.group(1).trim());
        }
        return Optional.empty();
    }

    /**
     * Java's HTTP client decodes header bytes as ISO-8859-1. If the server sent raw UTF-8
     * bytes in the header, special characters arrive garbled (e.g. "Ã©" instead of "é").
     * This reverses that, but only when the bytes really form valid UTF-8.
     */
    static String fixUtf8ReadAsLatin1(String s) {
        boolean hasHighChar = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c > 0xFF) return s;          // already real Unicode, leave it alone
            if (c > 0x7F) hasHighChar = true;
        }
        if (!hasHighChar) return s;
        try {
            return StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(s.getBytes(StandardCharsets.ISO_8859_1)))
                    .toString();
        } catch (CharacterCodingException e) {
            return s;                        // genuinely Latin-1, keep as is
        }
    }

    private static String stripZipExtension(String name) {
        return name.toLowerCase(Locale.ROOT).endsWith(".zip")
                ? name.substring(0, name.length() - 4)
                : name;
    }

    /** Makes a string safe as a single folder name on Windows, macOS and Linux. Unicode is preserved. */
    static String sanitizeFolderName(String name) {
        // replace characters Windows forbids in file names, plus control characters
        String clean = name.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]", "_").trim();

        if (clean.length() > MAX_FOLDER_NAME_LENGTH) {
            int cut = MAX_FOLDER_NAME_LENGTH;
            if (Character.isHighSurrogate(clean.charAt(cut - 1))) cut--; // don't split an emoji
            clean = clean.substring(0, cut);
        }

        // Windows silently strips trailing dots/spaces, which breaks later lookups
        clean = clean.replaceAll("[. ]+$", "");

        if (clean.isEmpty() || clean.equals(".") || clean.equals("..")) return "";

        // reserved device names (CON, NUL, COM1, ...), with or without an extension
        int dot = clean.indexOf('.');
        String baseName = (dot >= 0 ? clean.substring(0, dot) : clean).toUpperCase(Locale.ROOT);
        if (WINDOWS_RESERVED.contains(baseName)) clean = "_" + clean;

        return clean;
    }

    private static void deleteRecursivelyQuietly(Path dir) {
        try (Stream<Path> walk = Files.walk(dir)) {
            walk.sorted(Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (IOException ignored) { }
            });
        } catch (IOException ignored) { }
    }
}