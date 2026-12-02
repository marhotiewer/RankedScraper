package io.github.marhotiewer;

import io.github.marhotiewer.SongBatchDownloader.SongResult;
import io.github.marhotiewer.SongBatchDownloader.Status;
import io.github.marhotiewer.gui.App;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Entry point. Without arguments the GUI ({@link App}) opens; with arguments it runs headless as
 * a command line tool. Run with --help for usage.
 */
public class Main {

    static final String USAGE = """
            Usage: java -jar RankedScraper.jar                    (opens the GUI)
                   java -jar RankedScraper.jar [options]          (runs headless)

            Downloads every ranked ScoreSaber and BeatLeader map that is not yet in
            your songs folder. Maps already present are detected by their hash.

            Folder:
              -d, --dir <folder>      songs folder to check and download into
                                      (default: the Beat Saber install found on this PC)
                  --detect            list the Beat Saber songs folders found, then exit

            Which maps:
              -p, --platform <p>      any (default), ss, bl, both, ss-only or bl-only
                                      (ss: ranked on ScoreSaber, also when ranked on BeatLeader too;
                                       ss-only: ranked on ScoreSaber but not on BeatLeader)
                  --min-stars <n>     only maps with a ranked difficulty of at least n stars
                  --max-stars <n>     only maps with a ranked difficulty of at most n stars
              -s, --search <text>     only maps whose name, artist, mapper or key contain the words
                  --unplayed          only maps you have not played (needs --ss-player or --bl-player)

            Your scores:
                  --ss-player <id>    your ScoreSaber player ID or profile link
                  --bl-player <id>    your BeatLeader player ID or profile link

            What to do:
              -n, --dry-run           only list the missing maps, download nothing
              -j, --parallel <1-8>    downloads at the same time (default 4)
                  --playlist <file>   also write a .bplist playlist of every matching ranked map
                  --csv <file>        also write a CSV of every matching ranked map
                  --offline           use the ranked list from the last sync instead of fetching it
                  --no-cache          hash every song folder again instead of using the hash cache

              -v, --version           show the version
              -h, --help              show this help

            Examples:
              java -jar RankedScraper.jar -d "D:/Beat Saber/Beat Saber_Data/CustomLevels"
              java -jar RankedScraper.jar --platform ss --min-stars 8 --dry-run
              java -jar RankedScraper.jar --playlist "D:/Beat Saber/Playlists/ranked.bplist" -n

            Exit code: 0 success, 1 an error occurred or a download failed, 2 invalid arguments.
            """;

    static final int EXIT_OK = 0;
    static final int EXIT_ERROR = 1;
    static final int EXIT_USAGE = 2;

    /** Parsed command line. songsDir is null when it should be auto-detected. */
    record Options(Path songsDir, boolean dryRun, SongFilter filter, int parallel, Path playlist, Path csv,
                   boolean offline, boolean useHashCache, Action action, Map<Platform, String> players, boolean unplayed) {
    }

    enum Action { RUN, HELP, VERSION, DETECT }

    /** Thrown for invalid command line arguments; the message is shown to the user. */
    static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }

    private final PrintStream out;
    private final PrintStream err;

    Main(PrintStream out, PrintStream err) {
        this.out = out;
        this.err = err;
    }

    public static void main(String[] args) {
        if (args.length == 0 && !GraphicsEnvironment.isHeadless()) {
            App.open(); // the JVM exits when the window is closed
            return;
        }
        System.exit(new Main(System.out, System.err).run(args));
    }

    /** Runs the tool and returns the process exit code. */
    int run(String[] args) {
        if (args.length == 0) { // no display available for the GUI
            err.print(USAGE);
            return EXIT_USAGE;
        }

        Options options;
        try {
            options = parseArgs(args);
        } catch (UsageException e) {
            err.println("Error: " + e.getMessage());
            err.println("Run with --help for usage.");
            return EXIT_USAGE;
        }

        switch (options.action()) {
            case HELP -> {
                out.print(USAGE);
                return EXIT_OK;
            }
            case VERSION -> {
                out.println("RankedScraper " + AppPaths.version());
                return EXIT_OK;
            }
            case DETECT -> {
                List<Path> found = BeatSaberLocator.findSongFolders();
                if (found.isEmpty()) {
                    out.println("No Beat Saber install found. Pass the songs folder with -d.");
                    return EXIT_ERROR;
                }
                found.forEach(out::println);
                return EXIT_OK;
            }
            default -> { }
        }

        try {
            Path songsDir = options.songsDir() != null ? options.songsDir() : detectSongsDir();
            return execute(options, songsDir);
        } catch (UsageException e) {
            err.println("Error: " + e.getMessage());
            return EXIT_USAGE;
        } catch (IOException e) {
            err.println();
            err.println("Error: " + describe(e));
            return EXIT_ERROR;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println();
            err.println("Cancelled.");
            return EXIT_ERROR;
        }
    }

    /** The error message plus its root cause, e.g. "Giving up after 5 attempts: ... (ConnectException: ...)". */
    static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String message = e.getMessage() != null ? e.getMessage() : e.toString();
        return root == e ? message : message + " (" + root + ")";
    }

    private Path detectSongsDir() throws UsageException {
        List<Path> found = BeatSaberLocator.findSongFolders();
        if (found.isEmpty()) throw new UsageException("No songs folder given and no Beat Saber install found (use -d <folder>)");
        if (found.size() > 1) {
            throw new UsageException("Several Beat Saber installs found, choose one with -d:\n  "
                    + found.stream().map(Path::toString).collect(Collectors.joining("\n  ")));
        }
        out.println("Using the Beat Saber install found at " + found.getFirst());
        return found.getFirst();
    }

    // ---------------------------------------------------------------- arguments

    static Options parseArgs(String[] args) throws UsageException {
        Path songsDir = null;
        boolean dryRun = false;
        boolean offline = false;
        boolean useHashCache = true;
        SongFilter.Scope scope = SongFilter.Scope.ANY;
        double minStars = 0;
        double maxStars = Double.POSITIVE_INFINITY;
        String search = "";
        int parallel = SongBatchDownloader.DEFAULT_PARALLEL;
        Path playlist = null;
        Path csv = null;
        Action action = Action.RUN;
        Map<Platform, String> players = new java.util.EnumMap<>(Platform.class);
        boolean unplayed = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h", "--help", "/?" -> action = Action.HELP;
                case "-v", "--version" -> {
                    if (action == Action.RUN) action = Action.VERSION;
                }
                case "--detect" -> {
                    if (action == Action.RUN) action = Action.DETECT;
                }
                case "-n", "--dry-run" -> dryRun = true;
                case "--offline" -> offline = true;
                case "--no-cache" -> useHashCache = false;
                case "--unplayed" -> unplayed = true;
                case "--ss-player", "--bl-player" -> {
                    Platform platform = arg.startsWith("--ss") ? Platform.SCORESABER : Platform.BEATLEADER;
                    String v = value(args, i++);
                    String id = PlayerApi.extractId(v).orElseThrow(() ->
                            new UsageException(arg + " needs a player ID or profile link, not: " + v));
                    if (players.put(platform, id) != null) throw new UsageException(arg + " given more than once");
                }
                case "-d", "--dir" -> {
                    if (songsDir != null) throw new UsageException("Songs folder given more than once");
                    songsDir = toPath(value(args, i++), "Songs folder");
                }
                case "-p", "--platform" -> scope = parseScope(value(args, i++));
                case "--min-stars" -> minStars = parseStars(arg, value(args, i++));
                case "--max-stars" -> maxStars = parseStars(arg, value(args, i++));
                case "-s", "--search" -> search = value(args, i++);
                case "-j", "--parallel" -> {
                    String v = value(args, i++);
                    try {
                        parallel = Integer.parseInt(v.trim());
                    } catch (NumberFormatException e) {
                        throw new UsageException(arg + " needs a number, not: " + v);
                    }
                    if (parallel < 1 || parallel > SongBatchDownloader.MAX_PARALLEL) {
                        throw new UsageException(arg + " must be 1 to " + SongBatchDownloader.MAX_PARALLEL);
                    }
                }
                case "--playlist" -> playlist = toPath(value(args, i++), "Playlist file");
                case "--csv" -> csv = toPath(value(args, i++), "CSV file");
                default -> throw new UsageException("Unknown option: " + arg);
            }
        }

        if (minStars > maxStars) throw new UsageException("--min-stars is higher than --max-stars");
        if (unplayed && players.isEmpty()) throw new UsageException("--unplayed needs --ss-player or --bl-player");
        if (action == Action.RUN && songsDir != null && !Files.isDirectory(songsDir)) {
            throw new UsageException("Not an existing folder: " + songsDir);
        }
        SongFilter filter = new SongFilter(search, scope, minStars, maxStars);
        return new Options(songsDir, dryRun, filter, parallel, playlist, csv, offline, useHashCache, action,
                Map.copyOf(players), unplayed);
    }

    /** The value after an option, e.g. the folder after -d. */
    private static String value(String[] args, int optionIndex) throws UsageException {
        if (optionIndex + 1 >= args.length) throw new UsageException(args[optionIndex] + " needs a value");
        return args[optionIndex + 1];
    }

    static SongFilter.Scope parseScope(String text) throws UsageException {
        return switch (text.trim().toLowerCase(Locale.ROOT)) {
            case "any", "all" -> SongFilter.Scope.ANY;
            case "ss", "scoresaber" -> SongFilter.Scope.SCORESABER;
            case "bl", "beatleader" -> SongFilter.Scope.BEATLEADER;
            case "both" -> SongFilter.Scope.BOTH;
            case "ss-only", "scoresaber-only" -> SongFilter.Scope.SCORESABER_ONLY;
            case "bl-only", "beatleader-only" -> SongFilter.Scope.BEATLEADER_ONLY;
            default -> throw new UsageException("Unknown platform: " + text + " (use any, ss, bl, both, ss-only or bl-only)");
        };
    }

    private static double parseStars(String option, String text) throws UsageException {
        try {
            double v = Double.parseDouble(text.trim().replace(',', '.'));
            if (v < 0 || Double.isNaN(v) || Double.isInfinite(v)) throw new NumberFormatException();
            return v;
        } catch (NumberFormatException e) {
            throw new UsageException(option + " needs a number of stars (0 or more), not: " + text);
        }
    }

    private static Path toPath(String value, String what) throws UsageException {
        if (value.isBlank()) throw new UsageException(what + " is empty");
        try {
            return Path.of(value.trim()).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new UsageException("Invalid path: " + value);
        }
    }

    // ---------------------------------------------------------------- the actual work

    private int execute(Options options, Path songsDir) throws IOException, InterruptedException {
        List<RankedSong> ranked = options.offline() ? loadCached() : scrape();
        List<RankedSong> matching = ranked.stream().filter(options.filter()).toList();
        if (matching.size() != ranked.size()) {
            out.printf("Your filter matches %d of the %d ranked maps.%n%n", matching.size(), ranked.size());
        }
        if (!options.players().isEmpty()) {
            ScoreBook book = readScores(options.players());
            if (options.unplayed()) {
                matching = matching.stream().filter(s -> !book.stats(s).isPlayed()).toList();
                out.printf("Of those, you have not played %d.%n%n", matching.size());
            }
        }

        SongLibrary library = scan(songsDir, options.useHashCache());
        List<RankedSong> missing = matching.stream().filter(s -> !library.contains(s.hash())).toList();
        out.printf("Installed: %d songs, %d matching ranked maps already present, %d missing%n%n",
                library.size(), matching.size() - missing.size(), missing.size());

        writeExports(options, matching, library);

        if (missing.isEmpty()) {
            out.println("Everything is up to date.");
            return EXIT_OK;
        }
        if (options.dryRun()) {
            out.println("Missing maps:");
            for (RankedSong song : missing) {
                out.printf("  %s  %-6s %s - %s (%s)  %s%n", song.hash(), song.key(), song.artist(), song.displayName(),
                        song.mapper(), starsSummary(song));
            }
            return EXIT_OK;
        }
        return download(missing, songsDir, options.parallel());
    }

    /** Reads the players' ranked scores and prints a short summary of each. */
    private ScoreBook readScores(Map<Platform, String> players) throws IOException, InterruptedException {
        List<PlayerScore> all = new java.util.ArrayList<>();
        try (PlayerApi api = new PlayerApi()) {
            for (Platform p : Platform.values()) {
                String id = players.get(p);
                if (id == null) continue;
                PlayerProfile profile;
                try {
                    profile = api.profile(p, id);
                } catch (java.io.FileNotFoundException e) {
                    throw new IOException("No " + p.displayName() + " player with ID " + id);
                }
                out.print("Reading " + profile.name() + "'s " + p.displayName() + " scores...");
                List<PlayerScore> scores = api.rankedScores(p, profile.id(),
                        (read, total) -> out.printf("\rReading %s's %s scores... %d", profile.name(), p.displayName(), read));
                all.addAll(scores);
                out.printf("%n%s: rank #%d, %.0f pp, %d ranked scores, %.2f%% average accuracy%n",
                        p.displayName(), profile.rank(), profile.pp(), scores.size(), profile.averageRankedAccuracy() * 100);
            }
        }
        out.println();
        return new ScoreBook(players.keySet(), all);
    }

    private List<RankedSong> loadCached() throws IOException {
        Optional<RankedListCache.Snapshot> cached = RankedListCache.load(AppPaths.rankedListFile());
        if (cached.isEmpty()) throw new IOException("No saved ranked list yet; run once without --offline");
        RankedListCache.Snapshot snapshot = cached.get();
        out.printf("Using the ranked list from %s ago: %d maps%n%n",
                humanDuration(Duration.between(snapshot.fetchedAt(), Instant.now())), snapshot.songs().size());
        return snapshot.songs();
    }

    private List<RankedSong> scrape() throws IOException, InterruptedException {
        out.print("Fetching the ScoreSaber and BeatLeader ranked lists...");
        List<RankedSong> songs = new RankedSongScraper().scrape(new RankedSongScraper.ProgressListener() {
            private int done;
            private int total = 1;

            @Override
            public void onProgress(int pagesDone, int totalPages) {
                done = pagesDone;
                total = totalPages;
                print("page " + done + "/" + total);
            }

            @Override
            public void onRateLimited(Platform platform, int secondsLeft) {
                print(platform.displayName() + " asked to slow down, continuing in " + secondsLeft + " s");
            }

            private void print(String status) {
                // pad so a shorter line fully overwrites a longer one
                out.printf("\rRanked lists %s %-60s", bar(done, total), status);
            }
        });
        out.println();

        try {
            RankedListCache.save(AppPaths.rankedListFile(), new RankedListCache.Snapshot(Instant.now(), songs));
        } catch (IOException e) {
            err.println("Note: could not save the ranked list for --offline use: " + e.getMessage());
        }

        long both = songs.stream().filter(RankedSong::isRankedOnBoth).count();
        long ssOnly = songs.stream().filter(s -> s.isRankedOn(Platform.SCORESABER) && !s.isRankedOnBoth()).count();
        long blOnly = songs.stream().filter(s -> s.isRankedOn(Platform.BEATLEADER) && !s.isRankedOnBoth()).count();
        out.printf("%nRanked: %d maps (both: %d, ScoreSaber only: %d, BeatLeader only: %d)%n%n",
                songs.size(), both, ssOnly, blOnly);
        return songs;
    }

    private SongLibrary scan(Path songsDir, boolean useHashCache) throws IOException, InterruptedException {
        out.println("Scanning " + songsDir);
        HashCache cache = useHashCache ? HashCache.load(AppPaths.hashCacheFile()) : null;
        SongLibrary library = SongLibrary.scan(songsDir,
                (folder, done, total) -> out.printf("\rHashing      %s %d/%d", bar(done, total), done, total), cache);
        if (cache != null) {
            try {
                cache.save();
            } catch (IOException e) {
                err.println("Note: could not save the hash cache: " + e.getMessage());
            }
        }
        out.println();
        if (!library.unreadable().isEmpty()) {
            out.printf("Skipped %d folder(s) that could not be hashed:%n", library.unreadable().size());
            for (SongLibrary.UnreadableFolder f : library.unreadable()) {
                out.printf("  %s: %s%n", f.folder().getFileName(), f.reason());
            }
        }
        if (!library.duplicates().isEmpty()) {
            out.printf("Found %d duplicate song folder(s):%n", library.duplicates().size());
            for (SongLibrary.DuplicateFolder d : library.duplicates()) {
                out.printf("  %s  (same song as %s)%n", d.folder().getFileName(), d.original().getFileName());
            }
        }
        return library;
    }

    private void writeExports(Options options, List<RankedSong> matching, SongLibrary library) throws IOException {
        if (options.playlist() != null) {
            Set<Platform> platforms = platformsOf(options.filter().scope());
            PlaylistWriter.write(options.playlist(), "Ranked maps", playlistDescription(options.filter()),
                    matching, platforms);
            out.printf("Wrote a playlist of %d maps to %s%n", matching.size(), options.playlist());
        }
        if (options.csv() != null) {
            CsvExporter.write(options.csv(), matching, s -> library.contains(s.hash()));
            out.printf("Wrote %d maps to %s%n", matching.size(), options.csv());
        }
        if (options.playlist() != null || options.csv() != null) out.println();
    }

    /** The platforms whose difficulties a playlist lists for this scope. */
    static Set<Platform> platformsOf(SongFilter.Scope scope) {
        return switch (scope) {
            case SCORESABER, SCORESABER_ONLY -> EnumSet.of(Platform.SCORESABER);
            case BEATLEADER, BEATLEADER_ONLY -> EnumSet.of(Platform.BEATLEADER);
            default -> EnumSet.allOf(Platform.class);
        };
    }

    static String playlistDescription(SongFilter filter) {
        StringBuilder sb = new StringBuilder(filter.scope().toString());
        if (filter.hasStarRange()) {
            sb.append(", ").append(formatStars(filter.minStars())).append("–")
              .append(filter.maxStars() == Double.POSITIVE_INFINITY ? "∞" : formatStars(filter.maxStars())).append(" ★");
        }
        if (!filter.query().isEmpty()) sb.append(", matching \"").append(filter.query()).append('"');
        return sb.append(". Made by RankedScraper.").toString();
    }

    private int download(List<RankedSong> missing, Path songsDir, int parallel) throws InterruptedException {
        out.println("Downloading to " + songsDir);
        TransferMonitor monitor = new TransferMonitor();
        long start = System.nanoTime();

        // several songs download at once, so the bar follows finished songs only
        SongBatchDownloader.ProgressListener progress = (result, done, total) -> {
            double seconds = Math.max(0.001, (System.nanoTime() - start) / 1e9);
            out.printf("\rDownloading  %s %d/%d  %s/s   ", bar(done, total), done, total,
                    formatBytes((long) (monitor.totalBytes() / seconds)));
        };

        List<String> hashes = missing.stream().map(RankedSong::hash).toList();
        SongBatchDownloader.Summary summary = new SongBatchDownloader(parallel)
                .downloadAll(hashes, songsDir, progress, monitor);

        out.printf("%n%nDone: %d downloaded (%s), %d not found, %d failed%n",
                summary.count(Status.DOWNLOADED), formatBytes(monitor.totalBytes()),
                summary.count(Status.NOT_FOUND), summary.count(Status.FAILED));

        Map<String, RankedSong> byHash = missing.stream()
                .collect(Collectors.toMap(RankedSong::hash, Function.identity(), (a, b) -> a));
        for (SongResult problem : summary.problems()) {
            RankedSong song = byHash.get(problem.hash());
            out.printf("  [%s] %s (%s): %s%n",
                    problem.status(), song != null ? song.displayName() : "?", problem.hash(), problem.error());
        }

        // Maps that BeatSaver no longer hosts are not the tool's fault; real failures are.
        return summary.count(Status.FAILED) > 0 ? EXIT_ERROR : EXIT_OK;
    }

    // ---------------------------------------------------------------- formatting

    private static String starsSummary(RankedSong song) {
        StringBuilder sb = new StringBuilder();
        for (Platform p : Platform.values()) {
            double stars = song.maxStars(p);
            if (stars > 0) sb.append(sb.isEmpty() ? "" : " ").append(p.shortName()).append(' ').append(formatStars(stars)).append('*');
        }
        return sb.toString();
    }

    static String formatStars(double stars) {
        return String.format(Locale.ROOT, "%.2f", stars);
    }

    static String formatBytes(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.ROOT, "%.0f KB", kb);
        double mb = kb / 1024;
        if (mb < 1024) return String.format(Locale.ROOT, "%.1f MB", mb);
        return String.format(Locale.ROOT, "%.2f GB", mb / 1024);
    }

    static String humanDuration(Duration d) {
        long s = Math.max(0, d.toSeconds());
        if (s < 90) return s + " seconds";
        long m = s / 60;
        if (m < 90) return m + " minutes";
        long h = m / 60;
        if (h < 48) return h + " hours";
        return h / 24 + " days";
    }

    private static String bar(int done, int total) {
        int width = 30;
        int filled = total <= 0 ? 0 : Math.min(width, (int) ((long) done * width / total));
        return "[" + "#".repeat(filled) + "-".repeat(width - filled) + "]";
    }
}
