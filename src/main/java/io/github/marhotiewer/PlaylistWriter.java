package io.github.marhotiewer;

import com.fasterxml.jackson.databind.json.JsonMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;

import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Writes Beat Saber playlists ({@code .bplist}, the PlaylistManager / BeatSaver format) with a
 * generated cover image. Each song lists its ranked difficulties, so in-game the ranked ones are
 * highlighted. Requires Jackson and java.desktop (for the cover; works headless).
 *
 * <pre>
 * PlaylistWriter.write(Path.of("Playlists/ranked.bplist"), "Ranked", "All ranked maps", songs, Set.of(Platform.values()));
 * </pre>
 */
public final class PlaylistWriter {

    private static final JsonMapper JSON = new JsonMapper();

    private PlaylistWriter() {
    }

    /**
     * @param platforms whose ranked difficulties to list per song (songs themselves are all written)
     */
    public static void write(Path file, String title, String description, Collection<RankedSong> songs,
                             Set<Platform> platforms) throws IOException {
        HashCache.writeAtomically(file, toJson(title, description, songs, platforms));
    }

    static byte[] toJson(String title, String description, Collection<RankedSong> songs, Set<Platform> platforms)
            throws IOException {
        ObjectNode root = JSON.createObjectNode();
        root.put("playlistTitle", title);
        root.put("playlistAuthor", "RankedScraper");
        root.put("playlistDescription", description == null ? "" : description);
        root.put("image", "data:image/png;base64," + Base64.getEncoder().encodeToString(cover(title, songs.size())));
        ArrayNode list = root.putArray("songs");
        for (RankedSong song : songs) {
            ObjectNode o = list.addObject();
            if (!song.key().isEmpty()) o.put("key", song.key());
            o.put("hash", song.hash().toUpperCase(Locale.ROOT));
            o.put("songName", song.name());
            o.put("levelAuthorName", song.mapper());
            Set<String> seen = new LinkedHashSet<>();
            ArrayNode diffs = o.putArray("difficulties");
            for (RankedDifficulty d : song.difficulties()) {
                if (!platforms.contains(d.platform()) || d.difficulty().isEmpty()) continue;
                if (!seen.add(d.characteristic() + "/" + d.difficulty())) continue; // ranked on both: once
                ObjectNode od = diffs.addObject();
                od.put("characteristic", d.characteristic());
                od.put("name", d.playlistName());
            }
        }
        return JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(root);
    }

    /** A 256×256 PNG: a dark gradient tile with a star, the title and the song count. */
    static byte[] cover(String title, int count) throws IOException {
        int size = 256;
        BufferedImage img = new BufferedImage(size, size, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = img.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x2B1E5C), size, size, new Color(0x0E5A6B)));
            g.fillRect(0, 0, size, size);

            g.setColor(new Color(255, 255, 255, 28));
            g.setStroke(new BasicStroke(18));
            g.drawOval(-60, 120, 260, 260);

            g.setColor(new Color(0xF2C14E));
            g.fill(star(size / 2.0, 86, 52, 22));

            g.setColor(Color.WHITE);
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 26));
            String t = title.length() > 18 ? title.substring(0, 17) + "…" : title;
            int w = g.getFontMetrics().stringWidth(t);
            g.drawString(t, (size - w) / 2, 178);

            g.setColor(new Color(255, 255, 255, 170));
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 18));
            String c = count + (count == 1 ? " map" : " maps");
            w = g.getFontMetrics().stringWidth(c);
            g.drawString(c, (size - w) / 2, 208);
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(img, "png", out);
        return out.toByteArray();
    }

    private static Path2D star(double cx, double cy, double outer, double inner) {
        Path2D p = new Path2D.Double();
        for (int i = 0; i < 10; i++) {
            double r = i % 2 == 0 ? outer : inner;
            double a = -Math.PI / 2 + i * Math.PI / 5;
            double x = cx + r * Math.cos(a);
            double y = cy + r * Math.sin(a);
            if (i == 0) p.moveTo(x, y); else p.lineTo(x, y);
        }
        p.closePath();
        return p;
    }
}
