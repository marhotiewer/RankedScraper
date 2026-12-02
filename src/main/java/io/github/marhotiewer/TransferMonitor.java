package io.github.marhotiewer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Live view of the downloads in progress: bytes received per song and in total. Updated by the
 * download threads and safe to read from any thread, e.g. by a UI timer a few times a second.
 *
 * <p>{@link #totalBytes()} only ever grows (retried downloads count again), which makes it the
 * right input for a speed display. Depends on nothing.
 */
public final class TransferMonitor {

    /**
     * A download in progress.
     *
     * @param total size in bytes, or -1 while unknown
     */
    public record Transfer(String hash, long received, long total, long startedNanos) {
        /** 0..1, or -1 if the size is unknown. */
        public double fraction() {
            return total > 0 ? Math.min(1.0, (double) received / total) : -1;
        }
    }

    private static final class State {
        final long startedNanos = System.nanoTime();
        volatile long received;
        volatile long total = -1;
    }

    private final Map<String, State> active = new ConcurrentHashMap<>();
    private final AtomicLong totalBytes = new AtomicLong();

    /** A download started (or restarted). */
    public void started(String hash) {
        active.put(hash, new State());
    }

    /** Bytes received so far for this song; a value lower than before means the download restarted. */
    public void progress(String hash, long received, long total) {
        State state = active.get(hash);
        if (state == null) return; // finished or never started: ignore late reports
        synchronized (state) {
            long delta = received >= state.received ? received - state.received : received;
            state.received = received;
            state.total = total;
            totalBytes.addAndGet(delta);
        }
    }

    /** The download is over, successfully or not. */
    public void finished(String hash) {
        active.remove(hash);
    }

    /** The downloads in progress, oldest first. */
    public List<Transfer> active() {
        List<Transfer> list = new ArrayList<>();
        for (Map.Entry<String, State> e : active.entrySet()) {
            State s = e.getValue();
            list.add(new Transfer(e.getKey(), s.received, s.total, s.startedNanos));
        }
        list.sort(Comparator.comparingLong(Transfer::startedNanos));
        return list;
    }

    /** All bytes received since this monitor was created. */
    public long totalBytes() {
        return totalBytes.get();
    }
}
