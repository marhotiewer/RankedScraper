package io.github.marhotiewer;

import java.nio.file.Path;
import java.util.List;

public class Main {

    private static final Path DEFAULT_SONGS_DIR = Path.of("C:\\Users\\marhotiewer\\Desktop\\songs");

    /** Usage: java Main [songs folder] */
    public static void main(String[] args) throws Exception {
        Path songsDir = args.length > 0 ? Path.of(args[0]) : DEFAULT_SONGS_DIR;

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

        // ---- 2. download them all

        System.out.println("Downloading to " + songsDir.toAbsolutePath());

        SongBatchDownloader.ProgressListener downloadProgress = new SongBatchDownloader.ProgressListener() {
            @Override
            public void onSongStarted(RankedSongScraper.RankedSong song, int index, int total) {
                print(index - 1, total, song.getHash());
            }

            @Override
            public void onSongFinished(SongBatchDownloader.SongResult result, int completed, int total) {
                print(completed, total, result.song().getHash());
            }

            private void print(int done, int total, String hash) {
                System.out.printf("\r%s %d/%d  %s", bar(done, total), done, total, hash);
            }
        };

        SongBatchDownloader.Summary summary = new SongBatchDownloader()
                .downloadAll(songs, songsDir, downloadProgress);

        // ---- 3. report

        System.out.printf("%n%nDone: %d downloaded, %d not found, %d failed%n",
                summary.count(SongBatchDownloader.Status.DOWNLOADED),
                summary.count(SongBatchDownloader.Status.NOT_FOUND),
                summary.count(SongBatchDownloader.Status.FAILED));

        for (SongBatchDownloader.SongResult problem : summary.problems()) {
            System.out.printf("  [%s] %s (%s): %s%n",
                    problem.status(), problem.song().getName(), problem.song().getHash(), problem.error());
        }
    }

    private static String bar(int done, int total) {
        int width = 30;
        int filled = total <= 0 ? 0 : Math.min(width, (int) ((long) done * width / total));
        return "[" + "#".repeat(filled) + "-".repeat(width - filled) + "]";
    }
}