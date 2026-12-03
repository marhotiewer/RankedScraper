package io.github.marhotiewer.gui;

import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** A session log of what the app did, shown on the Activity page. Use from the Swing thread only. */
final class ActivityLog {

    enum Level { INFO, SUCCESS, WARNING, ERROR }

    record Entry(LocalTime time, Level level, String text) {
        private static final java.time.format.DateTimeFormatter CLOCK = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss");

        /** Always with seconds, e.g. 14:05:00 (LocalTime.toString() drops zero seconds). */
        String clock() {
            return CLOCK.format(time);
        }
    }

    private static final int MAX_ENTRIES = 5000;

    private final List<Entry> entries = new ArrayList<>();
    private final List<Consumer<Entry>> listeners = new CopyOnWriteArrayList<>();
    private final List<Runnable> clearListeners = new CopyOnWriteArrayList<>();

    void info(String text) {
        add(Level.INFO, text);
    }

    void success(String text) {
        add(Level.SUCCESS, text);
    }

    void warn(String text) {
        add(Level.WARNING, text);
    }

    void error(String text) {
        add(Level.ERROR, text);
    }

    void add(Level level, String text) {
        Entry e = new Entry(LocalTime.now().withNano(0), level, text);
        entries.add(e);
        if (entries.size() > MAX_ENTRIES) entries.removeFirst();
        for (Consumer<Entry> l : listeners) l.accept(e);
    }

    List<Entry> entries() {
        return List.copyOf(entries);
    }

    void clear() {
        entries.clear();
        clearListeners.forEach(Runnable::run);
    }

    void onEntry(Consumer<Entry> listener) {
        listeners.add(listener);
    }

    void onClear(Runnable listener) {
        clearListeners.add(listener);
    }

    /** The whole log as text, e.g. for the clipboard. */
    String asText() {
        StringBuilder sb = new StringBuilder();
        for (Entry e : entries) sb.append(e.clock()).append("  ").append(e.level()).append("  ").append(e.text()).append('\n');
        return sb.toString();
    }
}
