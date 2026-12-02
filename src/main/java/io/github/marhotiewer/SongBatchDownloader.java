package io.github.marhotiewer;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Downloads many songs one after another using {@link SongDownloader}.
 *
 * A failing song never stops the batch: every song ends up as one
 * {@link SongResult}, and the full list is returned in a {@link Summary}.
 *
 * Progress reporting is optional (pass a {@link ProgressListener} or null).
 * Callbacks run on the thread that called downloadAll(). In a GUI, run
 * downloadAll() on a background thread and hop to the UI thread inside the
 * callbacks. To cancel, interrupt that background thread: downloadAll() then
 * throws InterruptedException (already finished downloads stay on disk).
 *
 * Requires Java 16+ (records). No external dependencies.
 */
public class SongBatchDownloader {

    public enum Status {
        DOWNLOADED,
        /** The CDN has no map for this hash (HTTP 404). */
        NOT_FOUND,
        /** Anything else; see {@link SongResult#error()}. */
        FAILED
    }

    /** Outcome for one song. folder is null unless status is DOWNLOADED; error is null if it succeeded. */
    public record SongResult(RankedSongScraper.RankedSong song, Status status, Path folder, String error) { }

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
        default void onSongStarted(RankedSongScraper.RankedSong song, int index, int total) { }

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
     * Downloads every song into songsRoot (created if missing).
     *
     * @param listener optional progress listener, may be null
     * @throws InterruptedException if the calling thread is interrupted (cancel)
     */
    public Summary downloadAll(Collection<RankedSongScraper.RankedSong> songs, Path songsRoot,
                               ProgressListener listener) throws InterruptedException {
        ProgressListener progress = listener != null ? listener : (r, done, total) -> { };

        List<SongResult> results = new ArrayList<>(songs.size());
        int total = songs.size();
        int index = 0;

        for (RankedSongScraper.RankedSong song : songs) {
            index++;
            notifyStarted(progress, song, index, total);

            SongResult result = downloadOne(song, songsRoot);
            results.add(result);
            notifyFinished(progress, result, index, total);

            if (index < total) Thread.sleep(DELAY_BETWEEN_SONGS_MS);
        }
        return new Summary(List.copyOf(results));
    }

    private SongResult downloadOne(RankedSongScraper.RankedSong song, Path songsRoot) throws InterruptedException {
        try {
            Path folder = downloader.download(song.getHash(), songsRoot);
            return new SongResult(song, Status.DOWNLOADED, folder, null);
        } catch (FileNotFoundException e) {
            return new SongResult(song, Status.NOT_FOUND, null, e.getMessage());
        } catch (IOException | RuntimeException e) {
            return new SongResult(song, Status.FAILED, null, e.toString());
        }
        // InterruptedException is deliberately not caught: it cancels the whole batch.
    }

    // A misbehaving listener (e.g. a GUI exception) must never break the batch.

    private static void notifyStarted(ProgressListener l, RankedSongScraper.RankedSong s, int i, int t) {
        try { l.onSongStarted(s, i, t); } catch (RuntimeException ignored) { }
    }

    private static void notifyFinished(ProgressListener l, SongResult r, int done, int t) {
        try { l.onSongFinished(r, done, t); } catch (RuntimeException ignored) { }
    }
}