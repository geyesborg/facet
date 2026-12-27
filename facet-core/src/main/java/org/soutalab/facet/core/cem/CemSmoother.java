package org.soutalab.facet.core.cem;

import java.util.Arrays;

/**
 * Bounded, CEM-dedicated state table for the G5 {@code smooth(id, value[, upSec[, downSec]])}
 * function. Isolated from any shader smoother namespace and driven by an injected clock
 * ({@code nowSeconds}) rather than wall-clock global state.
 * <p>
 * The entries live in a primitive open-addressing table (#1822 seat 98): every
 * {@code smooth()} evaluation looked its pack-chosen id up in a boxed
 * {@code HashMap<Integer, Entry>}, allocating an {@code Integer} per evaluation for ids
 * outside the cache. facet-core carries no fastutil dependency, so the table is
 * hand-rolled like {@code MapAtlas}'s: parallel {@code int[]} keys and {@code Entry[]}
 * values (a null value marks an empty cell, so any int id works), linear probing, and
 * geometric growth keeping the load at or below one half. Entries are never removed
 * individually - {@link #reset()} clears the whole table - so no tombstones are needed
 * and probe paths never lengthen across resets.
 */
public final class CemSmoother {

    /**
     * The largest clock gap one smoothing step may consume, in seconds: the
     * same ceiling the frame-state feeder applies to its pack-facing smoothing
     * dt, so a pause or lag spike eases the value by a bounded step instead of
     * snapping it to the target.
     */
    private static final double MAX_DT_SECONDS = 0.5;

    private static final class Entry {
        float valueLast;
        double timeLastSec;

        Entry(float valueLast, double timeLastSec) {
            this.valueLast = valueLast;
            this.timeLastSec = timeLastSec;
        }
    }

    private final int maxEntries;
    private int[] keys = new int[16];
    private Entry[] entries = new Entry[16];
    private int size;

    public CemSmoother() {
        this(CemLimits.MAX_SMOOTH_ENTRIES);
    }

    public CemSmoother(int maxEntries) {
        if (maxEntries <= 0) {
            throw new IllegalArgumentException("maxEntries must be positive");
        }
        this.maxEntries = maxEntries;
    }

    public float smooth(int id, float target, float upSec, float downSec, double nowSeconds) {
        int slot = slotFor(id);
        Entry entry = entries[slot];
        if (!Float.isFinite(target) || !Double.isFinite(nowSeconds)) {
            return entry != null ? entry.valueLast : 0.0f;
        }
        if (entry == null) {
            if (size >= maxEntries) {
                throw new IllegalStateException(
                        "CEM smoother entry count exceeded max " + maxEntries);
            }
            if ((size + 1) * 2 > keys.length) {
                grow();
                slot = slotFor(id);
            }
            keys[slot] = id;
            entries[slot] = new Entry(target, nowSeconds);
            size++;
            return target;
        }
        double dt = nowSeconds - entry.timeLastSec;
        entry.timeLastSec = nowSeconds;
        if (!(dt > 0.0) || !Double.isFinite(dt)) {
            return entry.valueLast;
        }
        dt = Math.min(dt, MAX_DT_SECONDS);
        // Widen before subtracting: both ends are finite (a non-finite
        // target answered above, and only finite values are stored), but
        // their float difference can still overflow - a swing from
        // -3e38 to 3e38 is a 6e38 gap - and the entry then stored
        // Infinity and answered NaN on every later step, because
        // target - Infinity is -Infinity and Infinity + -Infinity is
        // NaN. In double the gap and the eased step are exact enough
        // that the result stays between the stored value and the
        // target, so the cast back to float is always finite.
        double delta = (double) target - entry.valueLast;
        float fadeSec = delta >= 0.0 ? upSec : downSec;
        if (!(fadeSec > 0.0f) || !Float.isFinite(fadeSec)) {
            entry.valueLast = target;
            return target;
        }
        double alpha = dt / (dt + fadeSec);
        entry.valueLast = (float) (entry.valueLast + delta * alpha);
        return entry.valueLast;
    }

    public int size() {
        return size;
    }

    public void reset() {
        Arrays.fill(entries, null);
        size = 0;
    }

    /** The cell holding {@code id}, or the first empty cell on its probe path. */
    private int slotFor(int id) {
        int mask = keys.length - 1;
        int hash = id * 0x9E3779B1;
        hash ^= hash >>> 16;
        int slot = hash & mask;
        while (entries[slot] != null && keys[slot] != id) {
            slot = (slot + 1) & mask;
        }
        return slot;
    }

    private void grow() {
        int[] oldKeys = keys;
        Entry[] oldEntries = entries;
        keys = new int[oldKeys.length * 2];
        entries = new Entry[oldEntries.length * 2];
        for (int i = 0; i < oldEntries.length; i++) {
            if (oldEntries[i] != null) {
                int slot = slotFor(oldKeys[i]);
                keys[slot] = oldKeys[i];
                entries[slot] = oldEntries[i];
            }
        }
    }
}
