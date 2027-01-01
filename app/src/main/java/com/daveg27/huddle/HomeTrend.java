package com.daveg27.huddle;

import java.util.ArrayDeque;
import java.util.HashMap;
import java.util.Map;

/**
 * Works out whether someone is on their way home without a Zipvia trip, from how their distance to
 * home changes: steadily closing in means heading back, and how fast they close in gives the minutes left.
 * Plain Java with no Android in it, so it can be tested on its own.
 */
public final class HomeTrend {
    private static final long KEEP_MS = 10 * 60_000L;
    private static final long MIN_SPAN_MS = 150_000L;
    private static final double MIN_CLOSED_M = 1200;
    private static final double MAX_SPEED = 22;   // m/s: town roads at the end are slower than the motorway

    private static final class P { final long t; final double d; P(long t, double d) { this.t = t; this.d = d; } }

    private final Map<String, ArrayDeque<P>> seen = new HashMap<>();

    /** Call with every new position: when it was taken and how far from home it is. */
    public synchronized void note(String uid, long tMs, double distM) {
        ArrayDeque<P> q = seen.get(uid);
        if (q == null) { q = new ArrayDeque<>(); seen.put(uid, q); }
        if (!q.isEmpty() && tMs <= q.peekLast().t) return;
        q.addLast(new P(tMs, distM));
        while (q.size() > 200 || q.peekFirst().t < tMs - KEEP_MS) q.removeFirst();
    }

    public synchronized void forget(String uid) { seen.remove(uid); }

    /** Minutes until home at the rate they're closing in, or -1 if they aren't clearly heading back. */
    public synchronized int minutesAway(String uid, long nowMs) {
        ArrayDeque<P> q = seen.get(uid);
        if (q == null || q.size() < 3) return -1;
        P last = q.peekLast();
        if (nowMs - last.t > 3 * 60_000L) return -1;
        P far = null;                                  // the turning point: furthest from home recently
        for (P p : q) if (far == null || p.d > far.d) far = p;
        double closed = far.d - last.d;
        long span = last.t - far.t;
        if (span < MIN_SPAN_MS || closed < MIN_CLOSED_M) return -1;
        double back = 0; P prev = null;                // how much of that was spent going the other way
        for (P p : q) {
            if (p.t < far.t) continue;
            if (prev != null && p.d > prev.d) back += p.d - prev.d;
            prev = p;
        }
        if (back > closed * 0.25) return -1;
        double speed = Math.min(MAX_SPEED, closed / (span / 1000.0));
        if (speed < 3) return -1;
        return (int) Math.ceil(last.d / speed / 60.0);
    }

    /** True if they're clearly further from home than a minute or so ago (driving off, not arriving). */
    public synchronized boolean movingAway(String uid) {
        ArrayDeque<P> q = seen.get(uid);
        if (q == null || q.size() < 2) return false;
        P last = q.peekLast(), old = null;
        for (P p : q) if (last.t - p.t <= 90_000L) { old = p; break; }
        return old != null && old != last && last.d > old.d + 60;
    }
}
