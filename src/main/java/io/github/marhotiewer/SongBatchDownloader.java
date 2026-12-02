package io.github.marhotiewer;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Downloads many songs (by hash) using {@link SongDownloader}, several at a time
 * ({@value #DEFAULT_PARALLEL} by default, up to {@value #MAX_PARALLEL}).
 *
 * A failing song never stops the batch: every hash ends up as one
 * {@link SongResult}, and the full list is returned in a {@link Summary}.
 * Filtering out songs that are already installed is up to the caller
 * (see {@link SongLibrary}).
 *
 * Progress reporting is optional (pass a {@link ProgressListener} or null).
 * Callbacks run on the thread that called downloadAll(), one at a time. In a GUI,
 * run downloadAll() on a background thread and hop to the UI thread inside the
 * callbacks. To cancel, interrupt that background thread: downloadAll() then
 * throws InterruptedException (already finished downloads stay on disk).
 *
 * For a live byte count and speed, pass a {@link TransferMonitor} and read it from any thread.
 *
 * Requires Java 21+. Depends on {@link SongDownloader} and {@link TransferMonitor}.
 */
public class SongBatchDownloader {

    public enum Status {
        DOWNLOADED,
        /** The CDN has no map for this hash (HTTP 404). */
        NOT_FOUND,
        /** Anything else; see {@link SongResult#error()}. */
        FAILED
    }

    /** Outcome for one hash. folder is null unless status is DOWNLOADED; error is null if it succeeded. */
    public record SongResult(String hash, Status status, Path folder, String error) { }

    /** All results of a finished batch, in input order. */
    public record Summary(List<SongResult> results) {
        public long count(Status status) {
            return results.stream().filter(r -> r.status() == status).count();
        }

        public List<SongResult> problems() {
            return results.stream().filter(r -> r.status() != Status.DOWNLOADED).toList();
        }
    }

    @FunctionalInterface
    public interface ProgressListener {

        /** A song started downloading. index is its 1-based position in the input. */
        default void onSongStarted(String hash, int index, int total) { }

        /** A song finished (successfully or not). completed counts finished songs so far. */
        void onSongFinished(SongResult result, int completed, int total);
    }

    /** Maps come from a CDN, which handles a few parallel downloads easily. */
    public static final int DEFAULT_PARALLEL = 4;
    /** More would not be polite to BeatSaver, and rarely helps. */
    public static final int MAX_PARALLEL = 8;

    private final SongDownloader downloader;
    private final int parallel;

    public SongBatchDownloader() {
        this(new SongDownloader(), DEFAULT_PARALLEL);
    }

    /** @param parallel downloads at the same time, clamped to 1..{@value #MAX_PARALLEL} */
    public SongBatchDownloader(int parallel) {
        this(new SongDownloader(), parallel);
    }

    public SongBatchDownloader(SongDownloader downloader, int parallel) {
        this.downloader = downloader;
        this.parallel = Math.clamp(parallel, 1, MAX_PARALLEL);
    }

    /** Downloads at the same time. */
    public int parallel() {
        return parallel;
    }

    /**
     * Downloads every hash into songsRoot (created if missing).
     *
     * @param listener optional progress listener, may be null
     * @return the results in input order
     * @throws InterruptedException if the calling thread is interrupted (cancel)
     */
    public Summary downloadAll(Collection<String> hashes, Path songsRoot,
                               ProgressListener listener) throws InterruptedException {
        return downloadAll(hashes, songsRoot, listener, null);
    }

    /**
     * Downloads every hash into songsRoot (created if missing), reporting bytes to the monitor.
     *
     * @param listener optional progress listener, may be null
     * @param monitor  optional live byte counter, may be null
     * @return the results in input order
     * @throws InterruptedException if the calling thread is interrupted (cancel)
     */
    public Summary downloadAll(Collection<String> hashes, Path songsRoot, ProgressListener listener,
                               TransferMonitor monitor) throws InterruptedException {
        ProgressListener progress = listener != null ? listener : (r, done, total) -> { };
        List<String> input = List.copyOf(hashes);
        int total = input.size();
        SongResult[] results = new SongResult[total];

        // Workers only download and post events; the events (and so the listener callbacks)
        // run here on the calling thread, one at a time.
        BlockingQueue<Runnable> events = new LinkedBlockingQueue<>();
        int[] completed = {0};

        ExecutorService pool = Executors.newFixedThreadPool(parallel, Thread.ofVirtual().factory());
        try {
            for (int i = 0; i < total; i++) {
                int index = i;
                String hash = input.get(i);
                pool.execute(() -> {
                    events.add(() -> notifyStarted(progress, hash, index + 1, total));
                    if (monitor != null) monitor.started(hash);
                    SongResult result;
                    try {
                        result = downloadOne(hash, songsRoot, monitor);
                    } finally {
                        if (monitor != null) monitor.finished(hash);
                    }
                    events.add(() -> {
                        results[index] = result;
                        notifyFinished(progress, result, ++completed[0], total);
                    });
                });
            }
            while (completed[0] < total) {
                events.take().run();
            }
        } finally {
            // On cancel: interrupt the downloads still running and give them a moment to stop.
            // A download interrupted while writing removes its half-written folder, so waiting
            // here means no half-written folder is left behind when the program exits next.
            pool.shutdownNow();
            awaitQuietly(pool);
        }
        return new Summary(List.copyOf(Arrays.asList(results)));
    }

    /** Never throws: every outcome, even an unexpected error, becomes a result. */
    private SongResult downloadOne(String hash, Path songsRoot, TransferMonitor monitor) {
        try {
            SongDownloader.ByteProgress bytes = monitor == null ? null
                    : (received, total) -> monitor.progress(hash, received, total);
            Path folder = downloader.download(hash, songsRoot, bytes);
            return new SongResult(hash, Status.DOWNLOADED, folder, null);
        } catch (FileNotFoundException e) {
            return new SongResult(hash, Status.NOT_FOUND, null, e.getMessage());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // the batch is being cancelled
            return new SongResult(hash, Status.FAILED, null, "Cancelled");
        } catch (IOException | RuntimeException | Error e) {
            return new SongResult(hash, Status.FAILED, null, e.toString());
        }
    }

    private static void awaitQuietly(ExecutorService pool) {
        try {
            pool.awaitTermination(10, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt(); // keep the cancel signal for the caller
        }
    }

    // A misbehaving listener (e.g. a GUI exception) must never break the batch.

    private static void notifyStarted(ProgressListener l, String hash, int i, int t) {
        try { l.onSongStarted(hash, i, t); } catch (RuntimeException ignored) { }
    }

    private static void notifyFinished(ProgressListener l, SongResult r, int done, int t) {
        try { l.onSongFinished(r, done, t); } catch (RuntimeException ignored) { }
    }
}
