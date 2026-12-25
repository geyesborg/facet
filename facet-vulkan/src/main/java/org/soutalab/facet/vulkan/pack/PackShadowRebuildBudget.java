/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

/**
 * The item 328 rebuild budget, transformed for the current pack shadow stage
 * (harvest B3: the 0.3 commit d34d1433b, {@code -Dceltium.vulkan.packShadowRebuildBudget}).
 *
 * <p>In 0.3 the budget governed the pack route's per-region batch rebuilds: a stored
 * batch whose rebuild the frame's adaptive allowance did not cover was drawn as-is
 * (last-good reuse), first builds always proceeded, and the allowance adapted to the
 * previous window's measured rebuild time (over target: halve, floored; under a
 * quarter of target: grow by a quarter toward the cap). The current engine has no
 * per-region cached batches on the pack route - terrain is GPU-culled per frame and
 * the shadow stage's rebuild unit is the whole stage - so the same discipline is
 * applied at the stage's own granularity:
 *
 * <ul>
 *   <li>The rebuild candidate is one full shadow-stage render forced by a terrain
 *       residency change ({@link ShadowMapReuseController.InvalidationReason#BLOCK_CHANGE}),
 *       the chunk-supply case that made a 0.3 chunk-supply frame rebuild the whole
 *       shadow volume in one frame.</li>
 *   <li>A deferred rebuild reuses the last rendered shadow map for the frame - the
 *       stage-level form of drawing the stored batch as-is. Only the shadow content
 *       can be stale, and only for the deferred frames; the controller's rebased
 *       matrices keep its presentation aligned to the current camera.</li>
 *   <li>The window is {@value #WINDOW_FRAMES} consecutive shadow frames. At most
 *       {@code allowance} budgeted rebuilds may render inside one window; the rest
 *       are deferred to later windows, which is what spreads a chunk-supply burst
 *       across frames instead of concentrating it in the supply frame.</li>
 *   <li>First builds (cold cache) and hard invalidations (pack switch, resize,
 *       dimension, shadow parameters, sun/weather semantics, camera teleports) are
 *       forced: they always proceed, never consume allowance, and their measured
 *       time feeds the adaptation signal, exactly like 0.3's forced first builds.</li>
 *   <li>Adaptation, on window roll: a window whose rebuild time exceeded the target
 *       halves the allowance (floored at {@value #MIN_ALLOWANCE}); a window under a
 *       quarter of the target grows it by a quarter toward the cap; a window with
 *       no rebuilds carries no signal and leaves it unchanged.</li>
 * </ul>
 *
 * <p>The draw caps of 0.3's {@code TerrainFrameBudget} are deliberately not ported,
 * as they were not ported in 0.3's own pack application either (the #422 lesson).
 * This class is pure bookkeeping: it records no commands and reads no clock; the
 * caller supplies measured rebuild times.
 */
final class PackShadowRebuildBudget {

    /** Frames per budget window: the dispersion horizon for a chunk-supply burst. */
    static final int WINDOW_FRAMES = 30;

    /** Default rebuild cap per window, before adaptation. */
    static final int DEFAULT_REBUILD_CAP = 6;

    /** The allowance floor the adaptation never crosses (0.3's MIN_ALLOWANCE shape). */
    static final int MIN_ALLOWANCE = 2;

    /** Default per-window rebuild-time target: 6 ms of shadow-stage record time. */
    static final long DEFAULT_TARGET_NANOS = 6_000_000L;

    private final int rebuildCap;
    private final long rebuildTargetNanos;

    private long windowFrame = Long.MIN_VALUE;
    private int framesInWindow;
    private int rebuildsUsed;
    private long rebuildNanos;
    private int allowance;

    private int deferredRebuilds;
    private int forcedRebuilds;
    private long totalRebuilds;
    private long totalDeferredRebuilds;
    private long totalForcedRebuilds;

    PackShadowRebuildBudget() {
        this(DEFAULT_REBUILD_CAP, DEFAULT_TARGET_NANOS);
    }

    PackShadowRebuildBudget(int rebuildCap, long rebuildTargetNanos) {
        this.rebuildCap = Math.max(MIN_ALLOWANCE, rebuildCap);
        this.rebuildTargetNanos = Math.max(1L, rebuildTargetNanos);
        this.allowance = this.rebuildCap;
    }

    /**
     * Rolls the window when a new shadow frame begins. Windows are counted in
     * shadow frames (one {@code evaluate} of the reuse controller per frame), not
     * wall time, so the dispersion is in the same unit the spike arrives in.
     */
    void beginFrame(long frameId) {
        if (frameId == this.windowFrame) {
            return;
        }
        this.windowFrame = frameId;
        if (++this.framesInWindow < WINDOW_FRAMES) {
            return;
        }
        // Window roll: adapt on the finished window's rebuild time, then reset.
        if (this.rebuildsUsed + this.forcedRebuilds > 0) {
            if (this.rebuildNanos > this.rebuildTargetNanos) {
                this.allowance = Math.max(MIN_ALLOWANCE, this.allowance / 2);
            } else if (this.rebuildNanos < this.rebuildTargetNanos / 4) {
                // Grow by a quarter of the allowance, but never past the cap:
                // adding the quarter first wraps negative when a huge cap
                // (the cap property accepts any positive int) puts the
                // allowance near Integer.MAX_VALUE, and Math.min then kept
                // that negative allowance - budgeted rebuilds deferred for
                // good, since a window with no rebuilds carries no signal
                // to adapt it back. The headroom to the cap cannot overflow:
                // the allowance never exceeds the cap.
                int growth = Math.min(this.rebuildCap - this.allowance,
                        Math.max(1, this.allowance / 4));
                this.allowance += growth;
            }
        }
        this.framesInWindow = 0;
        this.rebuildsUsed = 0;
        this.rebuildNanos = 0L;
        this.deferredRebuilds = 0;
        this.forcedRebuilds = 0;
    }

    /** {@return whether this window still has rebuild allowance}. */
    boolean rebuildAllowed() {
        return this.rebuildsUsed < this.allowance;
    }

    /** Records a budgeted rebuild that rendered, charged against the allowance. */
    void noteRebuild(long nanos) {
        this.rebuildsUsed++;
        this.rebuildNanos += Math.max(0L, nanos);
        this.totalRebuilds++;
    }

    /**
     * Records a forced rebuild - a first build or a hard invalidation. It always
     * proceeds and does not consume allowance, but its time feeds the adaptation
     * signal like any rebuild.
     */
    void noteForcedRebuild(long nanos) {
        this.forcedRebuilds++;
        this.rebuildNanos += Math.max(0L, nanos);
        this.totalForcedRebuilds++;
    }

    /** Records a deferred rebuild: the last rendered shadow map is reused for this frame. */
    void noteDeferredReuse() {
        this.deferredRebuilds++;
        this.totalDeferredRebuilds++;
    }

    int allowance() {
        return this.allowance;
    }

    int rebuildsUsed() {
        return this.rebuildsUsed;
    }

    int deferredRebuilds() {
        return this.deferredRebuilds;
    }

    long totalRebuilds() {
        return this.totalRebuilds;
    }

    long totalDeferredRebuilds() {
        return this.totalDeferredRebuilds;
    }

    long totalForcedRebuilds() {
        return this.totalForcedRebuilds;
    }

    /** A value copy of the mutable window state, for side-effect-free prediction. */
    State snapshot() {
        return new State(this.windowFrame, this.framesInWindow, this.rebuildsUsed, this.rebuildNanos,
                this.allowance, this.deferredRebuilds, this.forcedRebuilds,
                this.totalRebuilds, this.totalDeferredRebuilds, this.totalForcedRebuilds);
    }

    void restore(State state) {
        this.windowFrame = state.windowFrame;
        this.framesInWindow = state.framesInWindow;
        this.rebuildsUsed = state.rebuildsUsed;
        this.rebuildNanos = state.rebuildNanos;
        this.allowance = state.allowance;
        this.deferredRebuilds = state.deferredRebuilds;
        this.forcedRebuilds = state.forcedRebuilds;
        this.totalRebuilds = state.totalRebuilds;
        this.totalDeferredRebuilds = state.totalDeferredRebuilds;
        this.totalForcedRebuilds = state.totalForcedRebuilds;
    }

    record State(long windowFrame, int framesInWindow, int rebuildsUsed, long rebuildNanos,
                 int allowance, int deferredRebuilds, int forcedRebuilds,
                 long totalRebuilds, long totalDeferredRebuilds, long totalForcedRebuilds) {
    }

    String diagnosticsSummary() {
        return "allowance=" + this.allowance
                + " used=" + this.rebuildsUsed
                + " deferred=" + this.deferredRebuilds
                + " totalRebuilds=" + this.totalRebuilds
                + " totalDeferred=" + this.totalDeferredRebuilds
                + " totalForced=" + this.totalForcedRebuilds;
    }
}
