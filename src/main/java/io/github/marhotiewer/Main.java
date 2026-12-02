package io.github.marhotiewer;

import io.github.marhotiewer.RankedSongScraper.Platform;
import io.github.marhotiewer.RankedSongScraper.RankedSong;
import io.github.marhotiewer.SongBatchDownloader.SongResult;
import io.github.marhotiewer.SongBatchDownloader.Status;

import java.awt.GraphicsEnvironment;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Entry point. Without arguments the GUI ({@link MainWindow}) opens; with arguments it runs
 * headless as a command line tool that downloads every ranked ScoreSaber/BeatLeader song
 * that is not yet in the given songs folder. Run with --help for usage.
 */
public class Main {

    private static final String USAGE = """
            Usage: java -jar RankedScraper.jar                              (opens the GUI)
                   java -jar RankedScraper.jar -d <songs folder> [options]  (runs headless)

            Downloads every ranked ScoreSaber and BeatLeader map that is not yet
            in the songs folder. Maps already present are detected by their hash.

            Options:
              -d, --dir <folder>   songs folder to check and download into (required)
              -n, --dry-run        only list the missing songs, download nothing
              -h, --help           show this help

            Example:
              java -jar RankedScraper.jar -d "D:/Beat Saber/Beat Saber_Data/CustomLevels"
            """;

    private static final int EXIT_OK = 0;
    private static final int EXIT_ERROR = 1;
    private static final int EXIT_USAGE = 2;

    private record Options(Path songsDir, boolean dryRun) { }

    /** Thrown for invalid command line arguments; the message is shown to the user. */
    private static final class UsageException extends Exception {
        private static final long serialVersionUID = 1L;

        UsageException(String message) {
            super(message);
        }
    }

    public static void main(String[] args) {
        if (args.length == 0 && !GraphicsEnvironment.isHeadless()) {
            MainWindow.open(); // the JVM exits when the window is closed
            return;
        }
        System.exit(run(args));
    }

    /** Runs the tool and returns the process exit code. */
    static int run(String[] args) {
        if (args.length == 0) { // no display available for the GUI
            System.err.print(USAGE);
            return EXIT_USAGE;
        }

        Options options;
        try {
            options = parseArgs(args);
        } catch (UsageException e) {
            System.err.println("Error: " + e.getMessage());
            System.err.println("Run with --help for usage.");
            return EXIT_USAGE;
        }
        if (options == null) { // --help
            System.out.print(USAGE);
            return EXIT_OK;
        }

        try {
            return execute(options);
        } catch (IOException e) {
            System.err.println();
            System.err.println("Error: " + describe(e));
            return EXIT_ERROR;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            System.err.println();
            System.err.println("Cancelled.");
            return EXIT_ERROR;
        }
    }

    /** The error message plus its root cause, e.g. "Giving up after 5 attempts: ... (ConnectException: ...)". */
    private static String describe(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) root = root.getCause();
        String message = e.getMessage() != null ? e.getMessage() : e.toString();
        return root == e ? message : message + " (" + root + ")";
    }

    // ---------------------------------------------------------------- arguments

    /** Returns the parsed options, or null if help was requested. */
    private static Options parseArgs(String[] args) throws UsageException {
        Path songsDir = null;
        boolean dryRun = false;

        for (int i = 0; i < args.length; i++) {
            String arg = args[i];
            switch (arg) {
                case "-h", "--help", "/?" -> {
                    return null;
                }
                case "-n", "--dry-run" -> dryRun = true;
                case "-d", "--dir" -> {
                    if (i + 1 >= args.length) throw new UsageException(arg + " needs a folder");
                    if (songsDir != null) throw new UsageException("Songs folder given more than once");
                    songsDir = toPath(args[++i]);
                }
                default -> throw new UsageException("Unknown option: " + arg);
            }
        }

        if (songsDir == null) throw new UsageException("No songs folder given (use -d <folder>)");
        if (!Files.isDirectory(songsDir)) throw new UsageException("Not an existing folder: " + songsDir);
        return new Options(songsDir, dryRun);
    }

    private static Path toPath(String value) throws UsageException {
        if (value.isBlank()) throw new UsageException("Songs folder is empty");
        try {
            return Path.of(value).toAbsolutePath().normalize();
        } catch (InvalidPathException e) {
            throw new UsageException("Invalid folder: " + value);
        }
    }

    // ---------------------------------------------------------------- the actual work

    private static int execute(Options options) throws IOException, InterruptedException {
        List<RankedSong> songs = scrape();
        List<RankedSong> missing = findMissing(songs, options.songsDir());

        if (missing.isEmpty()) {
            System.out.println("Everything is up to date.");
            return EXIT_OK;
        }
        if (options.dryRun()) {
            System.out.println("Missing songs:");
            for (RankedSong song : missing) {
                System.out.printf("  %s  %s - %s (%s)%n", song.hash(), song.artist(), song.name(), song.mapper());
            }
            return EXIT_OK;
        }
        return download(missing, options.songsDir());
    }

    private static List<RankedSong> scrape() throws IOException, InterruptedException {
        System.out.print("Fetching the ScoreSaber and BeatLeader ranked lists…");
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
                print(platform.getDisplayName() + " asked to slow down, continuing in " + secondsLeft + " s");
            }

            private void print(String status) {
                // pad so a shorter line fully overwrites a longer one
                System.out.printf("\rRanked lists %s %-60s", bar(done, total), status);
            }
        });
        System.out.println();

        long both = songs.stream().filter(RankedSong::isRankedOnBoth).count();
        long ssOnly = songs.stream().filter(s -> s.isRankedOn(Platform.SCORESABER) && !s.isRankedOnBoth()).count();
        long blOnly = songs.stream().filter(s -> s.isRankedOn(Platform.BEATLEADER) && !s.isRankedOnBoth()).count();
        System.out.printf("%nRanked: %d songs (both: %d, ScoreSaber only: %d, BeatLeader only: %d)%n%n",
                songs.size(), both, ssOnly, blOnly);
        return songs;
    }

    private static List<RankedSong> findMissing(List<RankedSong> songs, Path songsDir)
            throws IOException, InterruptedException {
        System.out.println("Scanning " + songsDir);
        SongLibrary library = SongLibrary.scan(songsDir,
                (folder, done, total) -> System.out.printf("\rHashing      %s %d/%d", bar(done, total), done, total));

        List<RankedSong> missing = songs.stream().filter(s -> !library.contains(s.hash())).toList();

        System.out.printf("%nInstalled: %d songs, %d ranked songs already present, %d missing%n",
                library.size(), songs.size() - missing.size(), missing.size());
        if (!library.unreadable().isEmpty()) {
            System.out.printf("Skipped %d folder(s) that could not be hashed:%n", library.unreadable().size());
            for (SongLibrary.UnreadableFolder f : library.unreadable()) {
                System.out.printf("  %s: %s%n", f.folder().getFileName(), f.reason());
            }
        }
        System.out.println();
        return missing;
    }

    private static int download(List<RankedSong> missing, Path songsDir) throws InterruptedException {
        System.out.println("Downloading to " + songsDir);

        SongBatchDownloader.ProgressListener progress = new SongBatchDownloader.ProgressListener() {
            @Override
            public void onSongStarted(String hash, int index, int total) {
                print(index - 1, total, hash);
            }

            @Override
            public void onSongFinished(SongResult result, int completed, int total) {
                print(completed, total, result.hash());
            }

            private void print(int done, int total, String hash) {
                System.out.printf("\r%s %d/%d  %s", bar(done, total), done, total, hash);
            }
        };

        List<String> hashes = missing.stream().map(RankedSong::hash).toList();
        SongBatchDownloader.Summary summary = new SongBatchDownloader().downloadAll(hashes, songsDir, progress);

        System.out.printf("%n%nDone: %d downloaded, %d not found, %d failed%n",
                summary.count(Status.DOWNLOADED), summary.count(Status.NOT_FOUND), summary.count(Status.FAILED));

        Map<String, RankedSong> byHash = missing.stream()
                .collect(Collectors.toMap(RankedSong::hash, Function.identity(), (a, b) -> a));
        for (SongResult problem : summary.problems()) {
            RankedSong song = byHash.get(problem.hash());
            System.out.printf("  [%s] %s (%s): %s%n",
                    problem.status(), song != null ? song.name() : "?", problem.hash(), problem.error());
        }

        // Maps that BeatSaver no longer hosts are not the tool's fault; real failures are.
        return summary.count(Status.FAILED) > 0 ? EXIT_ERROR : EXIT_OK;
    }

    private static String bar(int done, int total) {
        int width = 30;
        int filled = total <= 0 ? 0 : Math.min(width, (int) ((long) done * width / total));
        return "[" + "#".repeat(filled) + "-".repeat(width - filled) + "]";
    }
}
