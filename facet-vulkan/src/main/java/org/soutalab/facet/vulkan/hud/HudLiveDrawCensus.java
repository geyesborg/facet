package org.soutalab.facet.vulkan.hud;

/**
 * Per-element live redraw census (#3410 slice 1): how often each overlay element class
 * redraws live on the main target, in redraws per second, so a later slice can price
 * which live class (if any) is worth a retained face capped at the display refresh.
 * <p>
 * The population is exactly the runtime's {@code liveElementDraws} feed: one note per
 * live element decision, attributed to the element slot whose window was open. The
 * window opens at the first noted draw and the rate is the average since then, read at
 * census-line time; a zero-length or regressed window reports an unknown rate rather
 * than a guessed number. Counting only: nothing here caps, skips, or composites.
 * <p>
 * Primitive array, no allocation on the note path: the feed runs a handful of times
 * per frame and must not box.
 */
final class HudLiveDrawCensus {

    /** Slot count, matching the runtime's element-slot space. */
    static final int SLOTS = 32;
    /** Slot collecting draws noted outside any element window. */
    static final int NO_ELEMENT = SLOTS - 1;

    private final long[] drawsBySlot = new long[SLOTS];
    private long windowStartNanos;
    private boolean windowOpen;

    /** One live element draw in {@code slot} at {@code nowNanos}; out-of-range slots land in {@link #NO_ELEMENT}. */
    void noteDraw(int slot, long nowNanos) {
        if (!windowOpen) {
            windowOpen = true;
            windowStartNanos = nowNanos;
        }
        drawsBySlot[slot >= 0 && slot < SLOTS ? slot : NO_ELEMENT]++;
    }

    /** {@return live draws noted for {@code slot}; 0 for an out-of-range slot}. */
    long drawsForSlot(int slot) {
        return slot < 0 || slot >= SLOTS ? 0L : drawsBySlot[slot];
    }

    /** {@return every live draw noted, all slots}. */
    long totalDraws() {
        long total = 0L;
        for (long draws : drawsBySlot) {
            total += draws;
        }
        return total;
    }

    /**
     * {@return average redraws per second for {@code slot} over the census window ending
     * at {@code nowNanos}, or -1 when the rate is unknown: no draw noted yet, or the
     * window has zero or negative length at read time}
     */
    double redrawsPerSecond(int slot, long nowNanos) {
        if (!windowOpen || slot < 0 || slot >= SLOTS) {
            return -1.0;
        }
        long elapsed = nowNanos - windowStartNanos;
        if (elapsed <= 0L) {
            return -1.0;
        }
        return drawsBySlot[slot] * 1_000_000_000.0 / elapsed;
    }

    /**
     * {@return the census rendering, nonzero slots only: {@code NAME:count@rate/s} with
     * the rate to one decimal, or {@code NAME:count@?/s} while the rate is unknown}
     */
    String line(String[] names, long nowNanos) {
        StringBuilder out = new StringBuilder();
        for (int slot = 0; slot < SLOTS; slot++) {
            if (drawsBySlot[slot] == 0L) {
                continue;
            }
            if (out.length() > 0) {
                out.append(',');
            }
            String name = names != null && slot < names.length ? names[slot] : null;
            out.append(name == null ? "slot" + slot : name)
                    .append(':').append(drawsBySlot[slot]).append('@');
            double rate = redrawsPerSecond(slot, nowNanos);
            if (rate < 0.0) {
                out.append("?/s");
            } else {
                long tenths = Math.round(rate * 10.0);
                out.append(tenths / 10L).append('.').append(tenths % 10L).append("/s");
            }
        }
        return out.toString();
    }

    /** Clears every count and closes the window (test/reset seat). */
    void reset() {
        java.util.Arrays.fill(drawsBySlot, 0L);
        windowStartNanos = 0L;
        windowOpen = false;
    }
}
