package org.soutalab.facet.core.cem;

import java.util.HashMap;
import java.util.Map;

/**
 * Bounded, CEM-dedicated state table for the G5 {@code smooth(id, value[, upSec[, downSec]])}
 * function. Isolated from any shader smoother namespace and driven by an injected clock
 * ({@code nowSeconds}) rather than wall-clock global state.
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
    private final Map<Integer, Entry> entries = new HashMap<>();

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
        Entry entry = entries.get(id);
        if (!Float.isFinite(target) || !Double.isFinite(nowSeconds)) {
            return entry != null ? entry.valueLast : 0.0f;
        }
        if (entry == null) {
            if (entries.size() >= maxEntries) {
                throw new IllegalStateException(
                        "CEM smoother entry count exceeded max " + maxEntries);
            }
            entries.put(id, new Entry(target, nowSeconds));
            return target;
        }
        double dt = nowSeconds - entry.timeLastSec;
        entry.timeLastSec = nowSeconds;
        if (!(dt > 0.0) || !Double.isFinite(dt)) {
            return entry.valueLast;
        }
        dt = Math.min(dt, MAX_DT_SECONDS);
        float delta = target - entry.valueLast;
        float fadeSec = delta >= 0.0f ? upSec : downSec;
        if (!(fadeSec > 0.0f) || !Float.isFinite(fadeSec)) {
            entry.valueLast = target;
            return target;
        }
        float alpha = (float) (dt / (dt + fadeSec));
        entry.valueLast = entry.valueLast + delta * alpha;
        return entry.valueLast;
    }

    public int size() {
        return entries.size();
    }

    public void reset() {
        entries.clear();
    }
}
