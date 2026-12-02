package io.github.marhotiewer;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

public class Main {

    private static final Path DEFAULT_SONGS_DIR = Path.of("C:\\Users\\marhotiewer\\Desktop\\songs");

    /** Usage: java Main [songs folder] */
    public static void main(String[] args) throws Exception {
        Path songsDir = (args.length > 0 ? Path.of(args[0]) : DEFAULT_SONGS_DIR).toAbsolutePath().normalize();

        // ---- 1. scrape the ranked lists

        RankedSongScraper.ProgressListener scrapeProgress = new RankedSongScraper.ProgressListener() {
            @Override
            public void onPlatformStart(RankedSongScraper.Platform platform) {
                printBar(platform, 0, 1);
            }

            @Override
            public void onPageCompleted(RankedSongScraper.Platform platform, int done, int total) {
                printBar(platform, done, total);
            }

            @Override
            public void onPlatformFinished(RankedSongScraper.Platform platform) {
                System.out.println();
            }

            private void printBar(RankedSongScraper.Platform platform, int done, int total) {
                System.out.printf("\r%-11s %s page %d/%d", platform.getDisplayName(), bar(done, total), done, total);
            }
        };

        List<RankedSongScraper.RankedSong> songs = new RankedSongScraper().scrape(scrapeProgress);

        long both = songs.stream().filter(RankedSongScraper.RankedSong::isRankedOnBoth).count();
        long ssOnly = songs.stream().filter(s -> s.isRankedOn(RankedSongScraper.Platform.SCORESABER) && !s.isRankedOnBoth()).count();
        long blOnly = songs.stream().filter(s -> s.isRankedOn(RankedSongScraper.Platform.BEATLEADER) && !s.isRankedOnBoth()).count();
        System.out.printf("%nTotal: %d songs (both: %d, ScoreSaber only: %d, BeatLeader only: %d)%n%n",
                songs.size(), both, ssOnly, blOnly);

        // ---- 2. find out what is already downloaded

        System.out.println("Scanning " + songsDir);
        SongLibrary library = SongLibrary.scan(songsDir,
                (folder, done, total) -> System.out.printf("\rHashing     %s %d/%d", bar(done, total), done, total));

        List<RankedSongScraper.RankedSong> missing = songs.stream()
                .filter(song -> !library.contains(song.getHash()))
                .toList();

        System.out.printf("%nInstalled: %d songs, %d ranked songs already present, %d to download%n",
                library.size(), songs.size() - missing.size(), missing.size());
        if (!library.unreadable().isEmpty()) {
            System.out.printf("Skipped %d folder(s) that could not be hashed:%n", library.unreadable().size());
            for (SongLibrary.UnreadableFolder f : library.unreadable()) {
                System.out.printf("  %s: %s%n", f.folder().getFileName(), f.reason());
            }
        }
        System.out.println();

        if (missing.isEmpty()) {
            System.out.println("Everything is up to date.");
            return;
        }

        // ---- 3. download the missing ones

        System.out.println("Downloading to " + songsDir);

        SongBatchDownloader.ProgressListener downloadProgress = new SongBatchDownloader.ProgressListener() {
            @Override
            public void onSongStarted(String hash, int index, int total) {
                print(index - 1, total, hash);
            }

            @Override
            public void onSongFinished(SongBatchDownloader.SongResult result, int completed, int total) {
                print(completed, total, result.hash());
            }

            private void print(int done, int total, String hash) {
                System.out.printf("\r%s %d/%d  %s", bar(done, total), done, total, hash);
            }
        };

        List<String> missingHashes = missing.stream().map(RankedSongScraper.RankedSong::getHash).toList();
        SongBatchDownloader.Summary summary = new SongBatchDownloader()
                .downloadAll(missingHashes, songsDir, downloadProgress);

        // ---- 4. report

        System.out.printf("%n%nDone: %d downloaded, %d not found, %d failed%n",
                summary.count(SongBatchDownloader.Status.DOWNLOADED),
                summary.count(SongBatchDownloader.Status.NOT_FOUND),
                summary.count(SongBatchDownloader.Status.FAILED));

        Map<String, RankedSongScraper.RankedSong> byHash = missing.stream()
                .collect(Collectors.toMap(RankedSongScraper.RankedSong::getHash, Function.identity(), (a, b) -> a));
        for (SongBatchDownloader.SongResult problem : summary.problems()) {
            RankedSongScraper.RankedSong song = byHash.get(problem.hash());
            System.out.printf("  [%s] %s (%s): %s%n",
                    problem.status(), song != null ? song.getName() : "?", problem.hash(), problem.error());
        }
    }

    private static String bar(int done, int total) {
        int width = 30;
        int filled = total <= 0 ? 0 : Math.min(width, (int) ((long) done * width / total));
        return "[" + "#".repeat(filled) + "-".repeat(width - filled) + "]";
    }
}
