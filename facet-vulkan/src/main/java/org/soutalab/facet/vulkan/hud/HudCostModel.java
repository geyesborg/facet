package org.soutalab.facet.vulkan.hud;

/**
 * The measured-cost memory the HUD cache's pass split runs on: an exponentially weighted mean of the
 * wall time each pass took, and of the time one group of it costs.
 * <p>
 * The scheduler needs two numbers it cannot get from the design's static estimates: how long one group
 * costs (to place a pass boundary) and how long a pass it has already seen costs (to know whether the
 * configured budget still describes the machine the run is on). A single sample is useless here - the
 * HUD's per-frame cost moves with the mod's own work and with the frame it lands in - so the model keeps
 * an EWMA per pass (bounded, {@link #MAX_PASSES}) and one for the per-group cost derived from the same
 * samples.
 * <p>
 * The smoothing is deliberately slow enough that one outlier frame does not redraw the pass boundaries -
 * the item-312 measurement found the HUD's cost stable in the median and spiky at the tail, and a model
 * that followed the tail would re-partition every frame, spending the very frames the split exists to
 * save. {@code alpha = 0.25} is four frames of memory, which is short enough to follow a scene change
 * (opening a minimap-heavy world) within a cycle.
 * <p>
 * The model is pure arithmetic and has no clock of its own: the caller passes the measured nanoseconds.
 * That is what lets the scheduling contract test run without a GPU and without sleep-based timing.
 */
public final class HudCostModel {

    /** Upper bound on the passes the model can remember; the scheduler never plans more than this. */
    public static final int MAX_PASSES = 16;

    private static final double ALPHA = 0.25;
    private static final double MAX_PLAUSIBLE_NANOS = 2.0e9;

    private final double[] passNanos = new double[MAX_PASSES];
    private final int[] passGroups = new int[MAX_PASSES];
    private final boolean[] passSeen = new boolean[MAX_PASSES];
    private double groupNanos;
    private long observedSamples;

    /**
     * Files one completed pass.
     *
     * @param passIndex the pass the sample belongs to; out-of-range indices are ignored
     * @param groups    how many groups that pass held; &lt; 1 contributes to the pass mean only
     * @param nanos     the pass' measured wall time; non-positive samples are ignored (an unavailable
     *                  clock must not drag the mean towards zero)
     */
    public void observe(int passIndex, int groups, long nanos) {
        if (passIndex < 0 || passIndex >= MAX_PASSES || nanos <= 0L || nanos > (long) MAX_PLAUSIBLE_NANOS) {
            return;
        }
        if (!this.passSeen[passIndex]) {
            this.passNanos[passIndex] = nanos;
            this.passGroups[passIndex] = Math.max(0, groups);
            this.passSeen[passIndex] = true;
        } else {
            this.passNanos[passIndex] = (1.0 - ALPHA) * this.passNanos[passIndex] + ALPHA * nanos;
            int previous = this.passGroups[passIndex];
            this.passGroups[passIndex] = groups > 0
                    ? (previous > 0 ? (int) Math.round((1.0 - ALPHA) * previous + ALPHA * groups) : groups)
                    : previous;
        }
        if (groups > 0) {
            double perGroup = (double) nanos / groups;
            this.groupNanos = this.observedSamples == 0L
                    ? perGroup
                    : (1.0 - ALPHA) * this.groupNanos + ALPHA * perGroup;
            this.observedSamples++;
        }
    }

    /** {@return the smoothed wall time of one pass, or 0 when it was never measured}. */
    public long passNanos(int passIndex) {
        return passIndex >= 0 && passIndex < MAX_PASSES && this.passSeen[passIndex]
                ? Math.round(this.passNanos[passIndex])
                : 0L;
    }

    /** {@return how many groups that pass held the last time it was measured, or 0 when unmeasured}. */
    public int passGroups(int passIndex) {
        return passIndex >= 0 && passIndex < MAX_PASSES && this.passSeen[passIndex]
                ? this.passGroups[passIndex]
                : 0;
    }

    /** {@return the smoothed cost of one group, or 0 while nothing has been measured}. */
    public long groupNanos() {
        return this.observedSamples == 0L ? 0L : Math.round(this.groupNanos);
    }

    /** {@return how many pass samples the model holds}; the census prints it as the model's warmness. */
    public int passesSeen() {
        int seen = 0;
        for (int i = 0; i < MAX_PASSES; i++) {
            if (this.passSeen[i]) {
                seen++;
            }
        }
        return seen;
    }

    /** {@return how many group samples the group mean rests on}. */
    public long groupSamples() {
        return this.observedSamples;
    }

    /**
     * Forgets one pass' history, used when a cycle's partition shrank and the old pass indices no longer
     * name the same work. The group mean is left alone: it describes the mod's drawing, not the split.
     */
    public void forgetPass(int passIndex) {
        if (passIndex >= 0 && passIndex < MAX_PASSES) {
            this.passSeen[passIndex] = false;
            this.passNanos[passIndex] = 0.0;
            this.passGroups[passIndex] = 0;
        }
    }

    /** Clears every measurement: a gui-scale or resource change makes the old costs name different work. */
    public void reset() {
        for (int i = 0; i < MAX_PASSES; i++) {
            forgetPass(i);
        }
        this.groupNanos = 0.0;
        this.observedSamples = 0L;
    }
}
