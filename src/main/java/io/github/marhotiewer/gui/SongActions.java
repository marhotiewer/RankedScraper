package io.github.marhotiewer.gui;

import io.github.marhotiewer.FolderOpener;
import io.github.marhotiewer.Platform;
import io.github.marhotiewer.RankedDifficulty;
import io.github.marhotiewer.RankedSong;

import java.awt.Desktop;
import java.awt.Toolkit;
import java.awt.datatransfer.StringSelection;
import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Things you can do with a song from anywhere: copy, open its folder, open it on the web. */
final class SongActions {

    /** A web page about the song. */
    record Link(String site, String url) { }

    private SongActions() {
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac");
    }

    static void copy(Ctx ctx, String text, String what) {
        try {
            Toolkit.getDefaultToolkit().getSystemClipboard().setContents(new StringSelection(text), null);
            ctx.frame().toast(Toast.Kind.INFO, "Copied", what + " copied to the clipboard.");
        } catch (IllegalStateException e) { // clipboard busy
            ctx.frame().toast(Toast.Kind.ERROR, "Could not copy", "The clipboard is in use by another app.");
        }
    }

    /** The song's pages on BeatSaver, ScoreSaber and BeatLeader (where known). */
    static List<Link> links(RankedSong song) {
        List<Link> links = new ArrayList<>();
        if (!song.key().isEmpty()) links.add(new Link("BeatSaver", "https://beatsaver.com/maps/" + song.key()));
        for (Platform p : Platform.values()) {
            // the hardest ranked Standard difficulty is the most visited leaderboard
            RankedDifficulty best = null;
            for (RankedDifficulty d : song.difficulties()) {
                if (d.platform() != p || d.leaderboardId().isEmpty()) continue;
                if (best == null || score(d) > score(best)) best = d;
            }
            if (best == null) continue;
            String id = URLEncoder.encode(best.leaderboardId(), StandardCharsets.UTF_8);
            links.add(p == Platform.SCORESABER
                    ? new Link("ScoreSaber", "https://scoresaber.com/leaderboard/" + id)
                    : new Link("BeatLeader", "https://beatleader.xyz/leaderboard/global/" + id));
        }
        return links;
    }

    private static int score(RankedDifficulty d) {
        return ("Standard".equals(d.characteristic()) ? 10 : 0) + RankedDifficulty.rank(d.difficulty());
    }

    /** The leaderboard page of one difficulty. */
    static String leaderboardUrl(RankedDifficulty d) {
        String id = URLEncoder.encode(d.leaderboardId(), StandardCharsets.UTF_8);
        return d.platform() == Platform.SCORESABER
                ? "https://scoresaber.com/leaderboard/" + id
                : "https://beatleader.xyz/leaderboard/global/" + id;
    }

    /** Opens the URL in the default browser, off the Swing thread. */
    static void browse(Ctx ctx, String url) {
        Thread.ofVirtual().start(() -> {
            try {
                if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
                    Desktop.getDesktop().browse(URI.create(url));
                    return;
                }
                String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
                ProcessBuilder pb = os.contains("win") ? new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url)
                        : os.contains("mac") ? new ProcessBuilder("open", url) : new ProcessBuilder("xdg-open", url);
                pb.redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            } catch (IOException | RuntimeException e) {
                javax.swing.SwingUtilities.invokeLater(() ->
                        ctx.frame().toast(Toast.Kind.ERROR, "Could not open the browser", url));
            }
        });
    }

    /** Opens the folder in the file manager, off the Swing thread. */
    static void openFolder(Ctx ctx, Path folder) {
        Thread.ofVirtual().start(() -> { // Desktop.open can block for a while on some systems
            try {
                FolderOpener.open(folder);
            } catch (IOException e) {
                javax.swing.SwingUtilities.invokeLater(() ->
                        ctx.frame().toast(Toast.Kind.ERROR, "Could not open the folder", e.getMessage()));
            }
        });
    }
}
