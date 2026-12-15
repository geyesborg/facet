package org.soutalab.facet.vulkan.terrain.lane1;

/**
 * Adaptive yield gate for vanilla (non-pack) Hi-Z pyramid construction.
 *
 * <p>On discrete GPUs, building the full-resolution Hi-Z pyramid costs ~250-300 us on the
 * graphics queue plus async compute reduction. In shaderpack mode, heavy gbuffers fragment
 * shaders easily pay that back; in open vanilla scenes (such as aerial flyover), terrain
 * draw cost is small and Hi-Z often occludes few or zero sections.
 *
 * <p>This gate monitors the actual GPU-occluded section count drained from completed vanilla
 * cull dispatches. When consecutive drains fall below {@link #MIN_OCCLUDED_SECTIONS}, it
 * backs off for {@link #BACKOFF_FRAMES} frames (skipping pyramid construction and leaving
 * {@code hiZValid=false}, so culling falls back to strictly conservative frustum culling),
 * then issues a single probe build to re-evaluate the scene. If occlusion rises above the
 * threshold (for example, entering a cave or facing a mountain wall), it immediately returns
 * to active every-frame builds.
 */
final class VanillaHiZAdaptiveGate {

    /** Minimum GPU-occluded sections per frame required to justify vanilla Hi-Z build cost. */
    static final int MIN_OCCLUDED_SECTIONS = 96;

    /** Consecutive low-yield vanilla Hi-Z drains before entering backoff. */
    static final int LOW_YIELD_STREAK_TO_BACKOFF = 4;

    /** Frames to skip vanilla Hi-Z pyramid construction between single-frame probes. */
    static final int BACKOFF_FRAMES = 240;

    /** Upper bound on frames to wait for a probe's cull slot to drain before returning to backoff. */
    static final int PROBE_WAIT_LIMIT = 8;

    private static final int STATE_ACTIVE = 0;
    private static final int STATE_BACKOFF = 1;
    private static final int STATE_PROBE_WAIT = 2;

    private int state = STATE_ACTIVE;
    private int lowYieldStreak;
    private int backoffRemaining;
    private int probeWaitRemaining;
    private long buildsAllowed;
    private long buildsSkipped;

    boolean shouldBuild() {
        switch (state) {
            case STATE_ACTIVE -> {
                buildsAllowed++;
                return true;
            }
            case STATE_BACKOFF -> {
                if (backoffRemaining > 0) {
                    backoffRemaining--;
                    buildsSkipped++;
                    return false;
                }
                state = STATE_PROBE_WAIT;
                probeWaitRemaining = PROBE_WAIT_LIMIT;
                buildsAllowed++;
                return true;
            }
            case STATE_PROBE_WAIT -> {
                if (probeWaitRemaining > 0) {
                    probeWaitRemaining--;
                }
                if (probeWaitRemaining <= 0) {
                    state = STATE_BACKOFF;
                    backoffRemaining = BACKOFF_FRAMES;
                }
                buildsSkipped++;
                return false;
            }
            default -> {
                buildsAllowed++;
                return true;
            }
        }
    }

    void onVanillaHiZDrain(int occludedSections) {
        if (occludedSections >= MIN_OCCLUDED_SECTIONS) {
            state = STATE_ACTIVE;
            lowYieldStreak = 0;
            backoffRemaining = 0;
            probeWaitRemaining = 0;
            return;
        }
        if (state == STATE_PROBE_WAIT) {
            state = STATE_BACKOFF;
            backoffRemaining = BACKOFF_FRAMES;
            probeWaitRemaining = 0;
            return;
        }
        if (state == STATE_ACTIVE) {
            lowYieldStreak++;
            if (lowYieldStreak >= LOW_YIELD_STREAK_TO_BACKOFF) {
                state = STATE_BACKOFF;
                backoffRemaining = BACKOFF_FRAMES;
                lowYieldStreak = 0;
            }
        }
    }

    void reset() {
        state = STATE_ACTIVE;
        lowYieldStreak = 0;
        backoffRemaining = 0;
        probeWaitRemaining = 0;
    }

    boolean isBackedOff() {
        return state == STATE_BACKOFF;
    }

    boolean isActive() {
        return state == STATE_ACTIVE;
    }

    long buildsAllowed() {
        return buildsAllowed;
    }

    long buildsSkipped() {
        return buildsSkipped;
    }

    /** Current gate state as the token the census prints ({@code ACTIVE} / {@code BACKOFF} / {@code PROBE_WAIT}). */
    String stateName() {
        return switch (state) {
            case STATE_ACTIVE -> "ACTIVE";
            case STATE_BACKOFF -> "BACKOFF";
            case STATE_PROBE_WAIT -> "PROBE_WAIT";
            default -> "UNKNOWN";
        };
    }

    /**
     * The gate's FACET_OCCLUSION_CENSUS fragment (q-facet-v040-1695): cumulative
     * builds allowed / skipped since construction plus the instantaneous state, so a
     * leg can read "how many frames actually built the vanilla Hi-Z pyramid, and was
     * the gate backed off" from the log instead of inferring it. Counters are
     * cumulative for the gate's lifetime ({@link #reset()} restarts the state machine
     * on world change but deliberately keeps the totals, matching the census's own
     * cumulative counters).
     */
    String censusFragment() {
        return String.format(java.util.Locale.ROOT,
                "hiZGateState=%s hiZGateBuildsAllowed=%d hiZGateBuildsSkipped=%d"
                        + " hiZGateLowYieldStreak=%d",
                stateName(), buildsAllowed, buildsSkipped, lowYieldStreak);
    }
}
