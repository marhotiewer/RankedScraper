package io.github.marhotiewer.gui;

import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerProfile;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.ScoreBook;
import io.github.marhotiewer.ScoreCache;
import io.github.marhotiewer.SongFilter;
import io.github.marhotiewer.SongLibrary;
import io.github.marhotiewer.TransferMonitor;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Everything the pages show: the ranked list, which songs are installed, download progress, the
 * linked players' scores and the running job. Lives on the Swing thread: read and change it only there. Every change
 * notifies the listeners with what changed, so pages refresh only what they need.
 */
final class AppState {

    /** Where a ranked song stands. */
    enum Status {
        INSTALLED("In library"), MISSING("Missing"), QUEUED("Queued"), DOWNLOADING("Downloading"),
        FAILED("Failed"), NOT_FOUND("Not on BeatSaver");

        final String label;

        Status(String label) {
            this.label = label;
        }
    }

    enum Change { SONGS, LIBRARY, STATUS, JOB, DOWNLOADS, SCORES }

    @FunctionalInterface
    interface Listener {
        void changed(Change change);
    }

    /**
     * The running job, for the status bar.
     *
     * @param total 0 while the amount of work is not known yet
     */
    record Job(String title, String detail, int done, int total) {
        boolean indeterminate() {
            return total <= 0;
        }
    }

    /** One finished download, for the Downloads page. */
    record DownloadRecord(RankedSong song, Status outcome, String error, Path folder, Instant at) { }

    /** The batch being downloaded right now. */
    record Batch(int total, long startNanos, TransferMonitor monitor) { }

    private final List<Listener> listeners = new CopyOnWriteArrayList<>();

    private List<RankedSong> songs = List.of();
    private final Map<String, RankedSong> byHash = new HashMap<>();
    private Instant fetchedAt;

    private Path songsDir;
    private boolean libraryScanned;
    private final Map<String, Path> installed = new HashMap<>();
    private List<SongLibrary.UnreadableFolder> unreadable = List.of();
    private List<SongLibrary.DuplicateFolder> duplicates = List.of();

    private final Map<String, Status> transientStatus = new HashMap<>();
    private final List<DownloadRecord> history = new ArrayList<>();
    private Batch batch;
    private int batchDone;

    private Job job;

    private ScoreBook scores = ScoreBook.EMPTY;
    private List<PlayerScore> scoreList = List.of();
    private Set<Platform> linked = Set.of();
    private final Map<Platform, PlayerProfile> profiles = new EnumMap<>(Platform.class);
    private final Map<Platform, Instant> scoresFetchedAt = new EnumMap<>(Platform.class);

    void addListener(Listener l) {
        listeners.add(l);
    }

    private void fire(Change c) {
        for (Listener l : listeners) l.changed(c);
    }

    // ---------------------------------------------------------------- ranked list

    List<RankedSong> songs() {
        return songs;
    }

    RankedSong song(String hash) {
        return byHash.get(hash);
    }

    Instant fetchedAt() {
        return fetchedAt;
    }

    boolean hasSongs() {
        return !songs.isEmpty();
    }

    void setSongs(List<RankedSong> list, Instant fetched) {
        songs = List.copyOf(list);
        fetchedAt = fetched;
        byHash.clear();
        for (RankedSong s : songs) byHash.put(s.hash(), s);
        // per-map score summaries depend on the ranked difficulties, which may have changed
        if (!linked.isEmpty()) scores = new ScoreBook(linked, scoreList);
        fire(Change.SONGS);
    }

    // ---------------------------------------------------------------- library

    Path songsDir() {
        return songsDir;
    }

    /** A new folder: the old scan no longer applies. */
    void setSongsDir(Path dir) {
        songsDir = dir;
        libraryScanned = false;
        installed.clear();
        unreadable = List.of();
        duplicates = List.of();
        transientStatus.clear();
        fire(Change.LIBRARY);
    }

    boolean libraryScanned() {
        return libraryScanned;
    }

    void setLibrary(SongLibrary library) {
        if (songsDir == null || !songsDir.equals(library.root())) return; // a scan of a folder no longer chosen
        installed.clear();
        installed.putAll(library.foldersByHash());
        unreadable = library.unreadable();
        duplicates = library.duplicates();
        libraryScanned = true;
        transientStatus.values().removeIf(s -> s == Status.FAILED || s == Status.NOT_FOUND);
        fire(Change.LIBRARY);
    }

    /** Songs in the folder, ranked or not. */
    int librarySize() {
        return installed.size();
    }

    List<SongLibrary.UnreadableFolder> unreadable() {
        return unreadable;
    }

    List<SongLibrary.DuplicateFolder> duplicates() {
        return duplicates;
    }

    boolean isInstalled(RankedSong s) {
        return installed.containsKey(s.hash());
    }

    boolean isInstalled(String hash) {
        return installed.containsKey(hash);
    }

    Path folderOf(RankedSong s) {
        return installed.get(s.hash());
    }

    Status status(RankedSong s) {
        if (installed.containsKey(s.hash())) return Status.INSTALLED;
        return transientStatus.getOrDefault(s.hash(), Status.MISSING);
    }

    int installedCount(Collection<RankedSong> list) {
        int n = 0;
        for (RankedSong s : list) if (installed.containsKey(s.hash())) n++;
        return n;
    }

    /** Ranked songs matching the filter that are not installed and not being downloaded. */
    List<RankedSong> missing(SongFilter filter) {
        List<RankedSong> result = new ArrayList<>();
        for (RankedSong s : songs) {
            if (!filter.test(s)) continue;
            Status st = status(s);
            if (st == Status.MISSING || st == Status.FAILED) result.add(s);
        }
        return result;
    }

    // ---------------------------------------------------------------- downloads

    void beginBatch(List<RankedSong> list, TransferMonitor monitor) {
        batch = new Batch(list.size(), System.nanoTime(), monitor);
        batchDone = 0;
        for (RankedSong s : list) transientStatus.put(s.hash(), Status.QUEUED);
        fire(Change.STATUS);
        fire(Change.DOWNLOADS);
    }

    void markDownloading(String hash) {
        if (transientStatus.get(hash) == Status.QUEUED) {
            transientStatus.put(hash, Status.DOWNLOADING);
            fire(Change.STATUS);
        }
    }

    void recordResult(RankedSong song, Status outcome, Path folder, String error) {
        batchDone++;
        if (outcome == Status.INSTALLED) {
            transientStatus.remove(song.hash());
            installed.put(song.hash(), folder);
        } else {
            transientStatus.put(song.hash(), outcome);
        }
        history.add(new DownloadRecord(song, outcome, error, folder, Instant.now()));
        fire(Change.STATUS);
        fire(Change.DOWNLOADS);
    }

    /** The batch is over (finished or cancelled): songs it did not get to are missing again. */
    void endBatch() {
        transientStatus.values().removeIf(s -> s == Status.QUEUED || s == Status.DOWNLOADING);
        batch = null;
        fire(Change.STATUS);
        fire(Change.DOWNLOADS);
    }

    Batch batch() {
        return batch;
    }

    int batchDone() {
        return batchDone;
    }

    List<DownloadRecord> history() {
        return List.copyOf(history);
    }

    void clearHistory() {
        history.clear();
        fire(Change.DOWNLOADS);
    }

    /**
     * Songs whose last download failed (not "not found": retrying those will not help), including
     * maps from playlists that are not ranked.
     */
    List<RankedSong> failed() {
        Map<String, RankedSong> result = new LinkedHashMap<>();
        for (RankedSong s : songs) if (status(s) == Status.FAILED) result.put(s.hash(), s);
        for (DownloadRecord r : history) if (status(r.song()) == Status.FAILED) result.putIfAbsent(r.song().hash(), r.song());
        return new ArrayList<>(result.values());
    }

    // ---------------------------------------------------------------- player scores

    /**
     * The linked players' scores. Only platforms in linked count; entries for other platforms
     * (e.g. an account just unlinked) are ignored.
     */
    void setScores(Map<Platform, ScoreCache.Entry> entries, Set<Platform> linkedPlatforms) {
        profiles.clear();
        scoresFetchedAt.clear();
        List<PlayerScore> all = new ArrayList<>();
        for (Map.Entry<Platform, ScoreCache.Entry> e : entries.entrySet()) {
            if (!linkedPlatforms.contains(e.getKey())) continue;
            profiles.put(e.getKey(), e.getValue().profile());
            scoresFetchedAt.put(e.getKey(), e.getValue().fetchedAt());
            all.addAll(e.getValue().scores());
        }
        linked = Set.copyOf(linkedPlatforms);
        scoreList = List.copyOf(all);
        scores = linked.isEmpty() ? ScoreBook.EMPTY : new ScoreBook(linked, scoreList);
        fire(Change.SCORES);
    }

    ScoreBook scores() {
        return scores;
    }

    /** True when at least one account is linked. */
    boolean hasAccounts() {
        return !scores.isEmpty();
    }

    /** The linked player's profile on this platform, or null (not linked, or not fetched yet). */
    PlayerProfile profile(Platform p) {
        return profiles.get(p);
    }

    Instant scoresFetchedAt(Platform p) {
        return scoresFetchedAt.get(p);
    }

    // ---------------------------------------------------------------- job

    Job job() {
        return job;
    }

    boolean busy() {
        return job != null;
    }

    void setJob(Job j) {
        job = j;
        fire(Change.JOB);
    }
}
