package io.github.marhotiewer.gui;

import io.github.marhotiewer.PlaylistFile;

import javax.imageio.ImageIO;
import javax.swing.SwingUtilities;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Supplier;

/**
 * The playlists in the Playlists folder, read in the background, with their covers. Shared by the
 * Playlists page and Browse's "Add to playlist" menu. Swing thread only, apart from the reading.
 */
final class PlaylistLibrary {

    private final Supplier<Path> folder;
    private final List<Runnable> listeners = new CopyOnWriteArrayList<>();

    private Path dir;
    private List<PlaylistFile> playlists = List.of();
    private List<PlaylistFile.Unreadable> unreadable = List.of();
    private Map<Path, BufferedImage> covers = Map.of();
    private boolean loaded;
    private boolean loading;
    private boolean again; // asked to refresh while reading: read once more afterwards
    private String error;

    /** @param folder the current Playlists folder (asked on the Swing thread), or null if there is none */
    PlaylistLibrary(Supplier<Path> folder) {
        this.folder = folder;
    }

    void addListener(Runnable r) {
        listeners.add(r);
    }

    /** The folder read last, or null if there is no Playlists folder. */
    Path dir() {
        return dir;
    }

    List<PlaylistFile> playlists() {
        return playlists;
    }

    List<PlaylistFile.Unreadable> unreadable() {
        return unreadable;
    }

    /** The cover as a square thumbnail, or null if the playlist has none. */
    BufferedImage cover(PlaylistFile p) {
        return covers.get(p.path());
    }

    /** True once the folder was read at least once. */
    boolean loaded() {
        return loaded;
    }

    boolean loading() {
        return loading;
    }

    /** Why the folder could not be read, or null. */
    String error() {
        return error;
    }

    /** The playlist read from this file, or null. */
    PlaylistFile find(Path file) {
        for (PlaylistFile p : playlists) if (p.path().equals(file)) return p;
        return null;
    }

    /** Reads the folder again in the background; listeners hear when done. */
    void refresh() {
        if (loading) {
            again = true;
            return;
        }
        loading = true;
        Path target = folder.get();
        Thread.ofVirtual().name("playlists").start(() -> {
            PlaylistFile.Scan scan;
            String failure = null;
            Map<Path, BufferedImage> images = new HashMap<>();
            try {
                scan = PlaylistFile.readAll(target);
                for (PlaylistFile p : scan.playlists()) {
                    BufferedImage img = decode(p.image());
                    if (img != null) images.put(p.path(), img);
                }
            } catch (IOException | RuntimeException e) {
                scan = new PlaylistFile.Scan(List.of(), List.of());
                failure = Controller.describe(e);
            }
            PlaylistFile.Scan result = scan;
            String message = failure;
            SwingUtilities.invokeLater(() -> {
                dir = target;
                playlists = result.playlists();
                unreadable = result.unreadable();
                covers = images;
                error = message;
                loaded = true;
                loading = false;
                listeners.forEach(Runnable::run);
                if (again) {
                    again = false;
                    refresh();
                }
            });
        });
    }

    private static BufferedImage decode(byte[] bytes) {
        if (bytes == null) return null;
        try {
            BufferedImage img = ImageIO.read(new ByteArrayInputStream(bytes));
            return img == null ? null : CoverCache.scale(img, CoverCache.THUMB);
        } catch (IOException | RuntimeException e) {
            return null; // a broken image: the placeholder shows instead
        }
    }
}
