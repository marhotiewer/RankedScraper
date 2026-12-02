package io.github.marhotiewer;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Downloads many songs (by hash) one after another using {@link SongDownloader}.
 *
 * A failing song never stops the batch: every hash ends up as one
 * {@link SongResult}, and the full list is returned in a {@link Summary}.
 * Filtering out songs that are already installed is up to the caller
 * (see {@link SongLibrary}).
 *
 * Progress reporting is optional (pass a {@link ProgressListener} or null).
 * Callbacks run on the thread that called downloadAll(). In a GUI, run
 * downloadAll() on a background thread and hop to the UI thread inside the
 * callbacks. To cancel, interrupt that background thread: downloadAll() then
 * throws InterruptedException (already finished downloads stay on disk).
 *
 * Requires Java 16+ (records). Depends only on {@link SongDownloader}.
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

        /** A song is about to be downloaded. index is 1-based. */
        default void onSongStarted(String hash, int index, int total) { }

        /** A song finished (successfully or not). completed counts finished songs so far. */
        void onSongFinished(SongResult result, int completed, int total);
    }

    private static final long DELAY_BETWEEN_SONGS_MS = 200; // be polite to the CDN

    private final SongDownloader downloader;

    public SongBatchDownloader() {
        this(new SongDownloader());
    }

    public SongBatchDownloader(SongDownloader downloader) {
        this.downloader = downloader;
    }

    /**
     * Downloads every hash into songsRoot (created if missing).
     *
     * @param listener optional progress listener, may be null
     * @throws InterruptedException if the calling thread is interrupted (cancel)
     */
    public Summary downloadAll(Collection<String> hashes, Path songsRoot,
                               ProgressListener listener) throws InterruptedException {
        ProgressListener progress = listener != null ? listener : (r, done, total) -> { };

        List<SongResult> results = new ArrayList<>(hashes.size());
        int total = hashes.size();
        int index = 0;

        for (String hash : hashes) {
            index++;
            notifyStarted(progress, hash, index, total);

            SongResult result = downloadOne(hash, songsRoot);
            results.add(result);
            notifyFinished(progress, result, index, total);

            if (index < total) Thread.sleep(DELAY_BETWEEN_SONGS_MS);
        }
        return new Summary(List.copyOf(results));
    }

    private SongResult downloadOne(String hash, Path songsRoot) throws InterruptedException {
        try {
            Path folder = downloader.download(hash, songsRoot);
            return new SongResult(hash, Status.DOWNLOADED, folder, null);
        } catch (FileNotFoundException e) {
            return new SongResult(hash, Status.NOT_FOUND, null, e.getMessage());
        } catch (IOException | RuntimeException e) {
            return new SongResult(hash, Status.FAILED, null, e.toString());
        }
        // InterruptedException is deliberately not caught: it cancels the whole batch.
    }

    // A misbehaving listener (e.g. a GUI exception) must never break the batch.

    private static void notifyStarted(ProgressListener l, String hash, int i, int t) {
        try { l.onSongStarted(hash, i, t); } catch (RuntimeException ignored) { }
    }

    private static void notifyFinished(ProgressListener l, SongResult r, int done, int t) {
        try { l.onSongFinished(r, done, t); } catch (RuntimeException ignored) { }
    }
}
