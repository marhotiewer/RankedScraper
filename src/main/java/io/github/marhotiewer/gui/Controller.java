package io.github.marhotiewer.gui;

import io.github.marhotiewer.AppPaths;
import io.github.marhotiewer.BeatSaberLocator;
import io.github.marhotiewer.HashCache;
import io.github.marhotiewer.Platform;
import io.github.marhotiewer.PlayerApi;
import io.github.marhotiewer.PlayerProfile;
import io.github.marhotiewer.PlayerScore;
import io.github.marhotiewer.PlaylistFile;
import io.github.marhotiewer.PlaylistWriter;
import io.github.marhotiewer.RankedListCache;
import io.github.marhotiewer.RankedSong;
import io.github.marhotiewer.RankedSongScraper;
import io.github.marhotiewer.ScoreCache;
import io.github.marhotiewer.SongBatchDownloader;
import io.github.marhotiewer.SongBatchDownloader.SongResult;
import io.github.marhotiewer.SongLibrary;
import io.github.marhotiewer.TransferMonitor;

import javax.swing.SwingUtilities;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Runs the long work on one background thread, one job at a time: syncing the ranked lists,
 * scanning the songs folder, downloading and reading the linked players' scores. Its methods are
 * called on the Swing thread; all results flow back into {@link AppState} on the Swing thread.
 */
final class Controller {

    /** Shows a short notification. */
    @FunctionalInterface
    interface Notifier {
        void notify(Toast.Kind kind, String title, String message);
    }

    /** Work that runs on the background thread. */
    @FunctionalInterface
    private interface Work {
        void run() throws IOException, InterruptedException;
    }

    private static final Duration STALE_AFTER = Duration.ofHours(12);
    static final String PLAYLIST_FILE = "RankedScraper - All ranked.bplist";

    private final AppState state;
    private final Settings settings;
    private final ActivityLog log;
    private final Notifier notifier;
    private final HashCache hashCache = HashCache.load(AppPaths.hashCacheFile());

    private Thread worker; // only touched on the Swing thread
    private boolean cancelling; // Swing thread only: keeps "Cancelling…" from being overwritten by progress
    /** The linked players' saved scores per platform; Swing thread only. */
    private final Map<Platform, ScoreCache.Entry> scoreEntries = new EnumMap<>(Platform.class);

    Controller(AppState state, Settings settings, ActivityLog log, Notifier notifier) {
        this.state = state;
        this.settings = settings;
        this.log = log;
        this.notifier = notifier;
    }

    // ---------------------------------------------------------------- commands (Swing thread)

    /** On startup: show the saved list, scan the folder, and sync if wanted. */
    void start() {
        Path dir = settings.songsDir();
        if (dir != null && Files.isDirectory(dir)) {
            state.setSongsDir(dir);
        } else if (dir != null) {
            // e.g. an external drive that is not plugged in: don't scan (everything would look missing)
            log.warn("Your songs folder was not found: " + dir);
            notifier.notify(Toast.Kind.WARNING, "Songs folder not found",
                    "Connect the drive or choose the folder again. Missing: " + dir);
        } else {
            List<Path> found = BeatSaberLocator.findSongFolders();
            if (!found.isEmpty()) {
                Path songs = found.getFirst();
                state.setSongsDir(songs);
                settings.setSongsDir(songs);
                if (settings.playlistsDir() == null) settings.setPlaylistsDir(BeatSaberLocator.playlistsDirFor(songs));
                log.info("Found Beat Saber at " + songs);
            }
        }
        run("Loading", () -> {
            Optional<RankedListCache.Snapshot> cached = RankedListCache.load(AppPaths.rankedListFile());
            cached.ifPresent(s -> ui(() -> {
                state.setSongs(s.songs(), s.fetchedAt());
                log.info("Loaded the ranked list from " + Format.ago(s.fetchedAt()) + ": "
                        + Format.plural(s.songs().size(), "map", "maps"));
            }));
            loadScores();
            if (onUi(state::songsDir) != null) scanNow();
            boolean stale = cached.isEmpty() || cached.get().fetchedAt().plus(STALE_AFTER).isBefore(Instant.now());
            if (settings.autoSync() && stale) {
                syncNow(); // includes the scores
            } else {
                // a linked account without saved scores (e.g. the cache was cleared): read them now
                Set<Platform> missing = onUi(() -> {
                    Set<Platform> set = EnumSet.noneOf(Platform.class);
                    for (Platform p : settings.linkedPlatforms()) if (!scoreEntries.containsKey(p)) set.add(p);
                    return set;
                });
                if (!missing.isEmpty()) scoresNow(missing);
            }
        });
    }

    boolean busy() {
        return worker != null;
    }

    void cancel() {
        if (worker != null && !cancelling) {
            progress("Cancelling…", "", 0, 0);
            cancelling = true;
            worker.interrupt();
        }
    }

    /** Waits briefly for the job to stop, so downloads can remove half-written folders. */
    void shutdown() {
        Thread running = worker;
        if (running == null) return;
        running.interrupt();
        try {
            running.join(5000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    void sync() {
        run("Syncing", this::syncNow);
    }

    void scan() {
        if (state.songsDir() == null) return;
        run("Scanning", this::scanNow);
    }

    /** Sync (if the list is stale or missing), scan, then download everything missing. */
    void updateEverything() {
        run("Updating", () -> {
            Instant fetched = onUi(state::fetchedAt);
            boolean stale = fetched == null || fetched.plus(STALE_AFTER).isBefore(Instant.now());
            if (stale) syncNow(); // also when nothing was ever synced; it scans too
            else scanNow();
            List<RankedSong> missing = onUi(() -> state.missing(settings.downloadFilter()));
            if (missing.isEmpty()) {
                ui(() -> notifier.notify(Toast.Kind.SUCCESS, "You're up to date", "Every ranked map you want is installed."));
                return;
            }
            downloadNow(missing);
        });
    }

    void downloadMissing() {
        List<RankedSong> missing = state.missing(settings.downloadFilter());
        if (!missing.isEmpty()) download(missing);
    }

    void download(Collection<RankedSong> songs) {
        List<RankedSong> list = songs.stream().filter(s -> !state.isInstalled(s)).distinct().toList();
        if (list.isEmpty() || state.songsDir() == null) return;
        run("Downloading", () -> downloadNow(list));
    }

    void retryFailed() {
        download(state.failed());
    }

    /** Downloads the playlist's maps that are not installed yet, ranked or not. */
    void downloadPlaylist(PlaylistFile playlist) {
        download(playlist.songs().stream().map(this::songFor).toList());
    }

    /**
     * The ranked map for a playlist entry, or for a map that is not ranked, a stand-in made from
     * what the playlist says about it (BeatSaver serves every map's cover by hash).
     */
    RankedSong songFor(PlaylistFile.Song s) {
        RankedSong ranked = state.song(s.hash());
        if (ranked != null) return ranked;
        return new RankedSong(s.hash(), s.name(), "", "", s.mapper(), s.key(),
                "https://cdn.beatsaver.com/" + s.hash() + ".jpg", 0, 0, 0, Set.of(), List.of());
    }

    // ---------------------------------------------------------------- accounts

    /** Links the player's account on their platform and reads their scores. */
    void linkAccount(PlayerProfile profile) {
        Platform p = profile.platform();
        settings.setPlayer(p, profile.id(), profile.name());
        scoreEntries.remove(p);
        state.setScores(scoreEntries, settings.linkedPlatforms());
        log.info("Linked " + p.displayName() + " account " + profile.name() + " (" + profile.id() + ")");
        if (busy()) {
            notifier.notify(Toast.Kind.INFO, "Account linked", "Your scores are read at the next sync.");
        } else {
            run("Reading scores", () -> scoresNow(EnumSet.of(p)));
        }
    }

    void unlinkAccount(Platform p) {
        settings.setPlayer(p, null, null);
        scoreEntries.remove(p);
        state.setScores(scoreEntries, settings.linkedPlatforms());
        log.info("Removed the " + p.displayName() + " account");
        Map<Platform, ScoreCache.Entry> snapshot = new EnumMap<>(scoreEntries);
        Thread.ofVirtual().start(() -> {
            try {
                ScoreCache.save(AppPaths.scoresFile(), snapshot);
            } catch (IOException e) {
                ui(() -> log.warn("Could not save the scores: " + e.getMessage()));
            }
        });
    }

    /** Reads the linked players' scores again. */
    void refreshScores() {
        Set<Platform> linked = settings.linkedPlatforms();
        if (!linked.isEmpty()) run("Reading scores", () -> scoresNow(linked));
    }

    /** Uses this songs folder from now on and scans it. */
    void setSongsDir(Path dir) {
        if (dir == null || dir.equals(state.songsDir())) return;
        settings.setSongsDir(dir);
        state.setSongsDir(dir);
        log.info("Songs folder: " + dir);
        if (!busy()) scan();
    }

    /** The Playlists folder the user chose (or Find Beat Saber set), or null if there is none yet. */
    Path playlistsDir() {
        return settings.playlistsDir();
    }

    /**
     * Uses a Beat Saber install found by {@link BeatSaberLocator}: its CustomLevels as the songs folder and
     * its Playlists folder as the Playlists folder.
     *
     * @return the Playlists folder now in use, or null if the songs folder is not inside a game install
     */
    Path useInstall(Path songsDir) {
        Path playlists = BeatSaberLocator.playlistsDirFor(songsDir);
        if (playlists != null) {
            settings.setPlaylistsDir(playlists);
            log.info("Playlists folder: " + playlists);
        }
        setSongsDir(songsDir);
        return playlists;
    }

    void forgetHashes() {
        hashCache.clear();
        try {
            hashCache.save();
        } catch (IOException e) {
            log.warn("Could not save the hash cache: " + e.getMessage());
        }
    }

    // ---------------------------------------------------------------- job runner

    private void run(String title, Work work) {
        if (worker != null) return;
        cancelling = false;
        progress(title, "", 0, 0);
        worker = new Thread(() -> {
            try {
                work.run();
            } catch (InterruptedException e) {
                ui(() -> {
                    log.warn(title + " cancelled");
                    notifier.notify(Toast.Kind.INFO, "Cancelled", title + " was cancelled.");
                });
            } catch (IOException | RuntimeException e) {
                String message = describe(e);
                ui(() -> {
                    log.error(title + " failed: " + message);
                    notifier.notify(Toast.Kind.ERROR, title + " failed", message);
                });
            } finally {
                ui(() -> {
                    worker = null;
                    cancelling = false;
                    state.setJob(null);
                });
            }
        }, "ranked-scraper-" + title.toLowerCase(Locale.ROOT).replace(' ', '-'));
        worker.setDaemon(true);
        worker.start();
    }

    // ---------------------------------------------------------------- the work (background thread)

    private void syncNow() throws IOException, InterruptedException {
        post("Syncing ranked lists", "Contacting ScoreSaber and BeatLeader", 0, 0);
        List<RankedSong> songs = new RankedSongScraper().scrape(new RankedSongScraper.ProgressListener() {
            @Override
            public void onProgress(int done, int total) {
                post("Syncing ranked lists", "Page " + done + " of " + total, done, total);
            }

            @Override
            public void onRateLimited(Platform platform, int secondsLeft) {
                post("Syncing ranked lists",
                        platform.displayName() + " asked to slow down · continuing in " + secondsLeft + " s", -1, -1);
            }
        });
        Instant now = Instant.now();
        try {
            RankedListCache.save(AppPaths.rankedListFile(), new RankedListCache.Snapshot(now, songs));
        } catch (IOException e) {
            ui(() -> log.warn("Could not save the ranked list: " + e.getMessage()));
        }
        long both = songs.stream().filter(RankedSong::isRankedOnBoth).count();
        ui(() -> {
            int before = state.songs().size();
            state.setSongs(songs, now);
            log.success("Synced " + Format.plural(songs.size(), "ranked map", "ranked maps") + " (" + Format.count(both)
                    + " on both platforms)" + (before > 0 && songs.size() != before
                    ? ", " + signed(songs.size() - before) + " since the last sync" : ""));
        });
        if (onUi(state::songsDir) != null) scanNow();
        writeAutoPlaylist();
        Set<Platform> linked = onUi(settings::linkedPlatforms);
        if (!linked.isEmpty()) scoresNow(linked);
    }

    /** Shows the saved scores of the linked accounts (those saved for another player are ignored). */
    private void loadScores() throws InterruptedException {
        Map<Platform, ScoreCache.Entry> saved = ScoreCache.load(AppPaths.scoresFile());
        onUi(() -> {
            for (Map.Entry<Platform, ScoreCache.Entry> e : saved.entrySet()) {
                if (e.getValue().profile().id().equals(settings.playerId(e.getKey()))) scoreEntries.put(e.getKey(), e.getValue());
            }
            state.setScores(scoreEntries, settings.linkedPlatforms());
            return null;
        });
    }

    /**
     * Reads the profile and every ranked score of the linked players on these platforms. A platform
     * that fails keeps its previous scores and only gives a warning; cancelling stops everything.
     */
    private void scoresNow(Set<Platform> platforms) throws InterruptedException {
        try (PlayerApi api = new PlayerApi()) {
            for (Platform p : platforms) {
                String id = onUi(() -> settings.playerId(p));
                if (id == null) continue;
                String title = "Reading your " + p.displayName() + " scores";
                post(title, "Profile", 0, 0);
                try {
                    PlayerProfile profile = api.profile(p, id);
                    List<PlayerScore> scores = api.rankedScores(p, id, (read, total) ->
                            post(title, Format.count(read) + (total > read ? " of about " + Format.count(total) : "") + " scores",
                                    read, Math.max(read, total)));
                    ScoreCache.Entry entry = new ScoreCache.Entry(profile, Instant.now(), List.copyOf(scores));
                    ui(() -> {
                        if (!id.equals(settings.playerId(p))) return; // unlinked or changed meanwhile
                        scoreEntries.put(p, entry);
                        state.setScores(scoreEntries, settings.linkedPlatforms());
                        log.success("Read " + Format.plural(scores.size(), "ranked " + p.displayName() + " score",
                                "ranked " + p.displayName() + " scores") + " for " + profile.name());
                    });
                } catch (IOException e) {
                    String message = describe(e);
                    ui(() -> {
                        log.warn("Could not read your " + p.displayName() + " scores: " + message);
                        notifier.notify(Toast.Kind.WARNING, "Could not read your " + p.displayName() + " scores", message);
                    });
                }
            }
        }
        Map<Platform, ScoreCache.Entry> snapshot = onUi(() -> new EnumMap<>(scoreEntries));
        try {
            ScoreCache.save(AppPaths.scoresFile(), snapshot);
        } catch (IOException e) {
            ui(() -> log.warn("Could not save the scores: " + e.getMessage()));
        }
    }

    private void scanNow() throws IOException, InterruptedException {
        Path dir = onUi(state::songsDir);
        if (dir == null) return;
        if (!Files.isDirectory(dir)) {
            ui(() -> log.warn("The songs folder does not exist (yet): " + dir));
        }
        post("Scanning your songs", dir.toString(), 0, 0);
        SongLibrary library = SongLibrary.scan(dir, (folder, done, total) ->
                post("Scanning your songs", Format.count(done) + " of " + Format.count(total) + " folders", done, total),
                hashCache);
        try {
            hashCache.save();
        } catch (IOException e) {
            ui(() -> log.warn("Could not save the hash cache: " + e.getMessage()));
        }
        ui(() -> {
            state.setLibrary(library);
            log.info("Scanned " + Format.plural(library.size(), "song", "songs") + " in " + dir.getFileName());
            if (!library.unreadable().isEmpty()) {
                log.warn(Format.plural(library.unreadable().size(), "folder", "folders") + " could not be read");
                for (SongLibrary.UnreadableFolder f : library.unreadable()) {
                    log.warn("  " + f.folder().getFileName() + ": " + f.reason());
                }
            }
            if (!library.duplicates().isEmpty()) {
                log.warn(Format.plural(library.duplicates().size(), "duplicate folder", "duplicate folders") + " found");
            }
        });
    }

    private void downloadNow(List<RankedSong> songs) throws InterruptedException {
        Path dir = onUi(state::songsDir);
        if (dir == null) return;
        Map<String, RankedSong> byHash = new LinkedHashMap<>();
        for (RankedSong s : songs) byHash.put(s.hash(), s);
        List<String> hashes = new ArrayList<>(byHash.keySet());
        int total = hashes.size();

        TransferMonitor monitor = new TransferMonitor();
        int parallel = onUi(settings::parallel);
        ui(() -> {
            state.beginBatch(List.copyOf(byHash.values()), monitor);
            log.info("Downloading " + Format.plural(total, "map", "maps") + ", " + parallel + " at a time");
        });
        post("Downloading", "0 of " + Format.count(total), 0, total);

        SongBatchDownloader.Summary summary;
        try {
            summary = new SongBatchDownloader(parallel).downloadAll(hashes, dir, new SongBatchDownloader.ProgressListener() {
                @Override
                public void onSongStarted(String hash, int index, int count) {
                    ui(() -> state.markDownloading(hash));
                }

                @Override
                public void onSongFinished(SongResult r, int completed, int count) {
                    RankedSong song = byHash.get(r.hash());
                    post("Downloading", Format.count(completed) + " of " + Format.count(count), completed, count);
                    ui(() -> {
                        switch (r.status()) {
                            case DOWNLOADED -> {
                                state.recordResult(song, AppState.Status.INSTALLED, r.folder(), null);
                                log.success("Downloaded " + song.displayName());
                            }
                            case NOT_FOUND -> {
                                state.recordResult(song, AppState.Status.NOT_FOUND, null, "BeatSaver no longer hosts this map");
                                log.warn("Not on BeatSaver: " + song.displayName() + " (" + song.hash() + ")");
                            }
                            case FAILED -> {
                                state.recordResult(song, AppState.Status.FAILED, null, r.error());
                                log.error("Failed: " + song.displayName() + ": " + r.error());
                            }
                        }
                    });
                }
            }, monitor);
        } finally {
            long bytes = monitor.totalBytes();
            ui(() -> {
                state.endBatch();
                if (bytes > 0) log.info("Transferred " + Format.bytes(bytes));
            });
        }

        long ok = summary.count(SongBatchDownloader.Status.DOWNLOADED);
        long notFound = summary.count(SongBatchDownloader.Status.NOT_FOUND);
        long failed = summary.count(SongBatchDownloader.Status.FAILED);
        ui(() -> {
            String text = Format.plural(ok, "map", "maps") + " downloaded"
                    + (notFound > 0 ? ", " + Format.count(notFound) + " not on BeatSaver" : "")
                    + (failed > 0 ? ", " + Format.count(failed) + " failed" : "");
            if (failed > 0) notifier.notify(Toast.Kind.WARNING, "Downloads finished with problems", text);
            else notifier.notify(Toast.Kind.SUCCESS, "Downloads finished", text);
        });
        writeAutoPlaylist();
    }

    /** Keeps "All ranked" in the Playlists folder up to date, if the user wants that. */
    private void writeAutoPlaylist() throws InterruptedException {
        if (!onUi(settings::autoPlaylist)) return;
        Path dir = onUi(this::playlistsDir);
        List<RankedSong> songs = onUi(state::songs);
        if (dir == null || songs.isEmpty()) return;
        try {
            Files.createDirectories(dir);
            PlaylistWriter.write(dir.resolve(PLAYLIST_FILE), "All ranked", "Every ranked ScoreSaber and BeatLeader map. "
                    + "Kept up to date by RankedScraper.", songs, EnumSet.allOf(Platform.class));
            ui(() -> log.info("Updated the playlist " + dir.resolve(PLAYLIST_FILE)));
        } catch (IOException e) {
            ui(() -> log.warn("Could not write the playlist: " + e.getMessage()));
        }
    }

    // ---------------------------------------------------------------- helpers

    private static String signed(int n) {
        return (n > 0 ? "+" : "") + n;
    }

    static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String message = e.getMessage() != null ? e.getMessage() : e.toString();
        return root == e ? message : message + " (" + root.getClass().getSimpleName()
                + (root.getMessage() != null ? ": " + root.getMessage() : "") + ")";
    }

    private static void ui(Runnable r) {
        SwingUtilities.invokeLater(r);
    }

    /** Reads a value on the Swing thread from the background thread. */
    private static <T> T onUi(java.util.function.Supplier<T> supplier) throws InterruptedException {
        if (SwingUtilities.isEventDispatchThread()) return supplier.get();
        Object[] box = new Object[1];
        try {
            SwingUtilities.invokeAndWait(() -> box[0] = supplier.get());
        } catch (java.lang.reflect.InvocationTargetException e) {
            throw new IllegalStateException(e.getCause());
        }
        @SuppressWarnings("unchecked") T value = (T) box[0];
        return value;
    }

    /** Posts a progress update from the background thread. */
    private void post(String title, String detail, int done, int total) {
        ui(() -> progress(title, detail, done, total));
    }

    /**
     * Shows the running job's progress (Swing thread). A detail-only update (done = -1) keeps the
     * current numbers. Progress still arriving after Cancel is ignored, so "Cancelling…" stays
     * until the job has stopped.
     */
    private void progress(String title, String detail, int done, int total) {
        if (cancelling) return;
        AppState.Job current = state.job();
        if (done < 0 && current != null) {
            state.setJob(new AppState.Job(title, detail, current.done(), current.total()));
        } else {
            state.setJob(new AppState.Job(title, detail, Math.max(0, done), Math.max(0, total)));
        }
    }
}
