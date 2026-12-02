package io.github.marhotiewer.gui;

import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

class FormatTest {

    @Test
    void percentNeverRoundsToTheEnds() {
        assertEquals("0%", Format.percent(0));
        assertEquals("0.5%", Format.percent(13 / 2848.0));
        assertEquals("0.1%", Format.percent(0.0001));
        assertEquals("42%", Format.percent(0.42));
        assertEquals("99.9%", Format.percent(0.9999));
        assertEquals("100%", Format.percent(1));
        assertEquals("100%", Format.percent(3));
    }

    @Test
    void numbers() {
        assertEquals("–", Format.stars(0));
        assertEquals("12.03", Format.stars(12.034));
        assertEquals("170", Format.bpm(170));
        assertEquals("172.5", Format.bpm(172.5));
        assertEquals("4:17", Format.length(257));
        assertEquals("–", Format.length(0));
        assertEquals("1.5 MB", Format.bytes(1024 * 1536));
        assertEquals("1 h 5 min", Format.eta(3900));
        assertEquals("–", Format.date(0));
    }

    @Test
    void ago() {
        assertEquals("never", Format.ago(null));
        assertEquals("just now", Format.ago(Instant.now()));
        assertEquals("5 minutes ago", Format.ago(Instant.now().minusSeconds(5 * 60 + 5)));
        assertEquals("1 hour ago", Format.ago(Instant.now().minusSeconds(3700)));
        assertEquals("3 days ago", Format.ago(Instant.now().minusSeconds(3 * 86400 + 10)));
    }
}
