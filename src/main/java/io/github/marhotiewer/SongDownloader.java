package io.github.marhotiewer;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpTimeoutException;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Flow;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Downloads a Beat Saber map zip by hash and extracts it into
 * {@code <songsRoot>/<folder name from the response>/}.
 *
 * The zip is downloaded and fully unpacked in memory, and checked (zip-slip, size
 * limits) before any file is written. No temp files are used. An existing folder is
 * never overwritten: if the name is taken, a short hash suffix is added. If anything
 * fails, the new folder is removed again.
 *
 * One instance can download several maps at the same time from different threads.
 * An optional {@link ByteProgress} receives the bytes received so far, e.g. for a speed display.
 * Requires Java 17+, no external dependencies.
 *
 * <pre>
 * Path folder = new SongDownloader().download("0123...40 hex chars", Path.of("D:/songs"));
 * </pre>
 */
public class SongDownloader {

    /**
     * Receives download progress. Called from an HTTP client thread, often many times a second:
     * keep it cheap and thread-safe (e.g. update an atomic counter that the UI polls).
     */
    @FunctionalInterface
    public interface ByteProgress {
        /**
         * @param received bytes received so far for this attempt (restarts from 0 when a download is retried)
         * @param total    the full size, or -1 if the server did not say
         */
        void onBytes(long received, long total);
    }

    private static final String URL_TEMPLATE = "https://r2cdn.beatsaver.com/%s.zip";
    private static final Pattern HASH_PATTERN = Pattern.compile("[0-9a-f]{40}");

    private static final int MAX_ATTEMPTS = 4;
    private static final long MAX_DOWNLOAD_BYTES = 200L * 1024 * 1024;   // compressed size cap
    private static final long MAX_EXTRACTED_BYTES = 512L * 1024 * 1024;  // zip-bomb guard (held in memory)
    private static final int MAX_FOLDER_NAME_LENGTH = 150;               // keeps Windows paths sane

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

    /** Hard limit for one download, body included (the client's own timeout stops at the headers). */
    private static final Duration DOWNLOAD_DEADLINE = Duration.ofMinutes(3);

    /**
     * One client for all instances: HttpClient is thread-safe and meant to be shared, and a
     * client per instance would leave its connections and threads behind after every batch.
     */
    private static final HttpClient CLIENT = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1) // parallel downloads on separate connections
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
        return download(hash, songsRoot, null);
    }

    /**
     * Downloads and extracts the map, reporting the bytes received.
     *
     * @param progress optional, may be null; see {@link ByteProgress} for its thread
     * @see #download(String, Path)
     */
    public Path download(String hash, Path songsRoot, ByteProgress progress) throws IOException, InterruptedException {
        String normalizedHash = hash == null ? "" : hash.trim().toLowerCase(Locale.ROOT);
        if (!HASH_PATTERN.matcher(normalizedHash).matches()) {
            throw new IllegalArgumentException("Not a valid 40-character hex hash: " + hash);
        }

        HttpResponse<byte[]> response = fetch(String.format(URL_TEMPLATE, normalizedHash), progress);

        String folderName = response.headers().firstValue("Content-Disposition")
                .flatMap(SongDownloader::filenameFromContentDisposition)
                .map(SongDownloader::stripZipExtension)
                .map(SongDownloader::sanitizeFolderName)
                .filter(name -> !name.isEmpty())
                .orElse(normalizedHash); // header missing or unusable: fall back to the hash

        Path root = songsRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);

        Path target = claimFolder(root, storableName(root, folderName, normalizedHash), normalizedHash);
        try {
            // Unpack fully in memory first, so a corrupt or malicious zip never writes a file.
            Map<Path, byte[]> files = unzip(response.body(), target);
            if (files.isEmpty()) {
                throw new IOException("Downloaded zip contained no files: " + normalizedHash);
            }
            for (Map.Entry<Path, byte[]> file : files.entrySet()) {
                Files.createDirectories(file.getKey().getParent());
                Files.write(file.getKey(), file.getValue());
            }
        } catch (IOException | RuntimeException e) {
            deleteRecursivelyQuietly(target); // we created target ourselves, so this is safe
            throw e;
        }
        return target;
    }

    /**
     * The folder name, adjusted if this system cannot store it. Windows stores any Unicode name,
     * but e.g. Linux with a plain ASCII locale cannot: then unstorable characters become '_',
     * and if even that fails, the hash is used. A song is never lost over its folder name.
     */
    private static String storableName(Path root, String name, String hash) {
        if (canStore(root, name)) return name;
        String ascii = sanitizeFolderName(name.replaceAll("[^\\x20-\\x7E]", "_"));
        return !ascii.isEmpty() && canStore(root, ascii) ? ascii : hash;
    }

    private static boolean canStore(Path root, String name) {
        try {
            root.resolve(name + " (00000000) 100"); // the longest name claimFolder may try
            return true;
        } catch (InvalidPathException e) {
            return false;
        }
    }

    /**
     * Creates a new, empty folder for the map and returns it. An existing folder with the same
     * name holds a different map or map version, so it is never merged into or overwritten: a
     * short hash suffix is added instead. Creating the folder is atomic, so two downloads running
     * at the same time can never end up in the same folder.
     */
    private static Path claimFolder(Path root, String folderName, String hash) throws IOException {
        String withHash = folderName + " (" + hash.substring(0, 8) + ")";
        for (int i = 0; i <= 100; i++) {
            Path candidate = root.resolve(i == 0 ? folderName : i == 1 ? withHash : withHash + " " + i);
            try {
                return Files.createDirectory(candidate);
            } catch (FileAlreadyExistsException e) {
                // taken: try the next name
            }
        }
        throw new IOException("No free folder name for " + folderName + " in " + root);
    }


    // ---------------------------------------------------------------- download

    private HttpResponse<byte[]> fetch(String url, ByteProgress progress) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(60))
                .header("User-Agent", "RankedScraper/2.0")
                .GET()
                .build();

        IOException lastError = null;
        for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
            long backoffMs = 1000L * (1L << (attempt - 1)); // 1s, 2s, 4s

            HttpResponse<byte[]> response = null;
            try {
                response = send(request, progress);
            } catch (IOException e) {
                TooLargeException tooLarge = tooLarge(e);
                if (tooLarge != null) throw tooLarge; // retrying would download it all again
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

    /** Sends with a deadline for the whole download, so a connection that stalls mid-body cannot hang forever. */
    private static HttpResponse<byte[]> send(HttpRequest request, ByteProgress progress)
            throws IOException, InterruptedException {
        HttpResponse.BodyHandler<byte[]> handler = info -> info.statusCode() == 200
                ? new CountingSubscriber(info.headers().firstValueAsLong("Content-Length").orElse(-1), progress)
                : HttpResponse.BodySubscribers.ofByteArray();
        CompletableFuture<HttpResponse<byte[]>> future = CLIENT.sendAsync(request, handler);
        try {
            return future.get(DOWNLOAD_DEADLINE.toMillis(), TimeUnit.MILLISECONDS);
        } catch (TimeoutException e) {
            future.cancel(true);
            throw new HttpTimeoutException("Download not complete within " + DOWNLOAD_DEADLINE.toMinutes() + " minutes");
        } catch (InterruptedException e) {
            future.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            if (e.getCause() instanceof IOException io) throw io;
            throw new IOException(e.getCause());
        }
    }

    /**
     * Collects the body like {@code BodySubscribers.ofByteArray()}, while counting the bytes for the
     * progress listener and stopping as soon as the download exceeds the size cap, instead of
     * holding hundreds of megabytes in memory first. Reactive-streams calls are serialized, so the
     * counter needs no locking.
     */
    private static final class CountingSubscriber implements HttpResponse.BodySubscriber<byte[]> {
        private final HttpResponse.BodySubscriber<byte[]> delegate = HttpResponse.BodySubscribers.ofByteArray();
        private final long total;
        private final ByteProgress progress;
        private Flow.Subscription subscription;
        private long received;
        private boolean failed;

        CountingSubscriber(long total, ByteProgress progress) {
            this.total = total;
            this.progress = progress;
        }

        @Override
        public CompletionStage<byte[]> getBody() {
            return delegate.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription s) {
            subscription = s;
            delegate.onSubscribe(s);
            report();
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            if (failed) return;
            for (ByteBuffer b : buffers) received += b.remaining();
            if (received > MAX_DOWNLOAD_BYTES) {
                failed = true;
                subscription.cancel();
                delegate.onError(new TooLargeException(received));
                return;
            }
            delegate.onNext(buffers);
            report();
        }

        @Override
        public void onError(Throwable t) {
            if (!failed) delegate.onError(t);
        }

        @Override
        public void onComplete() {
            if (!failed) delegate.onComplete();
        }

        private void report() {
            if (progress == null) return;
            try {
                progress.onBytes(received, total);
            } catch (RuntimeException ignored) {
                // a misbehaving listener must never break the download
            }
        }
    }

    /** The download exceeded {@link #MAX_DOWNLOAD_BYTES}; retrying would not help. */
    private static final class TooLargeException extends IOException {
        private static final long serialVersionUID = 1L;

        TooLargeException(long bytes) {
            super("Download too large: more than " + bytes + " bytes (limit " + MAX_DOWNLOAD_BYTES + ")");
        }
    }

    /** The TooLargeException somewhere in the cause chain, or null. */
    private static TooLargeException tooLarge(Throwable t) {
        for (Throwable c = t; c != null; c = c.getCause() == c ? null : c.getCause()) {
            if (c instanceof TooLargeException e) return e;
        }
        return null;
    }

    private static long parseRetryAfterMs(String value) {
        try {
            return Math.max(1, Long.parseLong(value.trim())) * 1000L;
        } catch (NumberFormatException e) {
            return 5000L;
        }
    }

    // ---------------------------------------------------------------- extraction

    /**
     * Unpacks the zip bytes in memory. Returns the absolute output path of every file
     * (inside targetDir) mapped to its contents, in zip order. Nothing is written to disk.
     */
    private static Map<Path, byte[]> unzip(byte[] zipBytes, Path targetDir) throws IOException {
        Map<Path, byte[]> files = new LinkedHashMap<>();
        long totalBytes = 0;
        byte[] buffer = new byte[16 * 1024];

        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(zipBytes), StandardCharsets.UTF_8)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue; // folders are created as needed when writing

                String entryName = entry.getName().replace('\\', '/');
                Path out;
                try {
                    out = targetDir.resolve(entryName).normalize();
                } catch (InvalidPathException e) {
                    throw new IOException("Zip entry has an invalid name for this file system: " + entryName, e);
                }
                // zip-slip protection: nothing may land outside the target folder
                if (!out.startsWith(targetDir) || out.equals(targetDir)) {
                    throw new IOException("Blocked zip entry outside target folder: " + entryName);
                }

                ByteArrayOutputStream content = new ByteArrayOutputStream();
                int read;
                while ((read = zis.read(buffer)) != -1) {
                    totalBytes += read;
                    if (totalBytes > MAX_EXTRACTED_BYTES) {
                        throw new IOException("Extracted size exceeds limit, aborting");
                    }
                    content.write(buffer, 0, read);
                }
                files.put(out, content.toByteArray());
            }
        }
        return files;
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