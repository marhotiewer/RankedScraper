package io.github.marhotiewer;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** SongDownloader helpers, SongBatchDownloader with a fake downloader, and TransferMonitor. */
class DownloadTest {

    @Test
    void folderNamesAreSafe() {
        assertEquals("a_b_c", SongDownloader.sanitizeFolderName("a/b:c"));
        assertEquals("_CON", SongDownloader.sanitizeFolderName("CON"));
        assertEquals("_nul.txt", SongDownloader.sanitizeFolderName("nul.txt"));
        assertEquals("name", SongDownloader.sanitizeFolderName("name. . "));
        assertEquals("", SongDownloader.sanitizeFolderName(".."));
        assertEquals(150, SongDownloader.sanitizeFolderName("x".repeat(400)).length());
        assertEquals("Ünïcödé ★", SongDownloader.sanitizeFolderName("Ünïcödé ★"));
    }

    @Test
    void contentDispositionVariants() {
        assertEquals(Optional.of("ffef (Resonation - abcbadq).zip"),
                SongDownloader.filenameFromContentDisposition("attachment; filename=\"ffef (Resonation - abcbadq).zip\""));
        assertEquals(Optional.of("Darkness Swallows Life.zip"),
                SongDownloader.filenameFromContentDisposition("attachment; filename*=UTF-8''Darkness%20Swallows%20Life.zip"));
        assertEquals(Optional.of("plain.zip"), SongDownloader.filenameFromContentDisposition("attachment; filename=plain.zip"));
        assertEquals(Optional.empty(), SongDownloader.filenameFromContentDisposition("attachment"));
        // raw UTF-8 bytes that Java decoded as Latin-1
        String garbled = new String("é".getBytes(java.nio.charset.StandardCharsets.UTF_8), java.nio.charset.StandardCharsets.ISO_8859_1);
        assertEquals("é", SongDownloader.fixUtf8ReadAsLatin1(garbled));
        assertEquals("ÿ", SongDownloader.fixUtf8ReadAsLatin1("ÿ"), "real Latin-1 stays");
    }

    @Test
    void rejectsInvalidHashes(@TempDir Path tmp) {
        assertThrows(IllegalArgumentException.class, () -> new SongDownloader().download("xyz", tmp));
    }

    /** Fails or succeeds by hash prefix, without any network. */
    static final class FakeDownloader extends SongDownloader {
        final AtomicInteger running = new AtomicInteger();
        final AtomicInteger maxRunning = new AtomicInteger();

        @Override
        public Path download(String hash, Path songsRoot, ByteProgress progress) throws IOException, InterruptedException {
            int now = running.incrementAndGet();
            maxRunning.accumulateAndGet(now, Math::max);
            try {
                Thread.sleep(30);
                if (progress != null) progress.onBytes(100, 100);
                if (hash.startsWith("0")) throw new FileNotFoundException("404");
                if (hash.startsWith("1")) throw new IOException("boom");
                return Files.createDirectories(songsRoot.resolve(hash));
            } finally {
                running.decrementAndGet();
            }
        }
    }

    @Test
    void batchKeepsInputOrderAndReportsEverySong(@TempDir Path tmp) throws Exception {
        List<String> hashes = new ArrayList<>();
        for (int i = 0; i < 12; i++) hashes.add((i % 4 == 0 ? "0" : i % 4 == 1 ? "1" : "a") + String.format("%039d", i));
        FakeDownloader fake = new FakeDownloader();
        TransferMonitor monitor = new TransferMonitor();
        List<Integer> completed = Collections.synchronizedList(new ArrayList<>());

        SongBatchDownloader.Summary summary = new SongBatchDownloader(fake, 3)
                .downloadAll(hashes, tmp, (r, done, total) -> completed.add(done), monitor);

        assertEquals(hashes, summary.results().stream().map(SongBatchDownloader.SongResult::hash).toList());
        assertEquals(3, summary.count(SongBatchDownloader.Status.NOT_FOUND));
        assertEquals(3, summary.count(SongBatchDownloader.Status.FAILED));
        assertEquals(6, summary.count(SongBatchDownloader.Status.DOWNLOADED));
        assertEquals(6, summary.problems().size());
        assertEquals(12, completed.size());
        assertEquals(12, completed.getLast());
        assertTrue(fake.maxRunning.get() <= 3, "never more than the parallel limit");
        assertEquals(1200, monitor.totalBytes());
        assertTrue(monitor.active().isEmpty());
    }

    @Test
    void parallelIsClamped() {
        assertEquals(1, new SongBatchDownloader(0).parallel());
        assertEquals(SongBatchDownloader.MAX_PARALLEL, new SongBatchDownloader(99).parallel());
    }

    @Test
    void monitorCountsRestartsAndIgnoresLateReports() {
        TransferMonitor m = new TransferMonitor();
        m.progress("x", 50, 100); // not started: ignored
        assertEquals(0, m.totalBytes());
        m.started("x");
        m.progress("x", 40, 100);
        m.progress("x", 70, 100);
        assertEquals(70, m.totalBytes());
        assertEquals(0.7, m.active().getFirst().fraction(), 1e-9);
        m.progress("x", 10, 100); // retry from the start
        assertEquals(80, m.totalBytes());
        m.finished("x");
        assertTrue(m.active().isEmpty());
        assertEquals(-1, new TransferMonitor.Transfer("h", 5, -1, 0).fraction());
    }
}
