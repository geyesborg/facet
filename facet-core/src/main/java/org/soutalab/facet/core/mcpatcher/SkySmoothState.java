package org.soutalab.facet.core.mcpatcher;

/**
 * Per-layer {@code SmoothFloat} state for OptiFine G5 position brightness
 * transitions (issue #429 §7 / D5).
 *
 * <p>Time is passed explicitly as {@code nowSeconds} rather than reading
 * {@link System#currentTimeMillis()}, so contract tests can drive transitions
 * deterministically with an injected clock. Each active layer owns one
 * instance and must be updated at most once per rendered frame; callers must
 * {@link #reset()} when the active world changes.</p>
 */
public final class SkySmoothState {

    private static final float SNAP_EPSILON = 1e-6f;

    private float value;
    private double lastTimeSeconds;
    private boolean initialized;

    public SkySmoothState() {
    }

    public boolean isInitialized() {
        return initialized;
    }

    public float currentValue() {
        return value;
    }

    public double lastTimeSeconds() {
        return lastTimeSeconds;
    }

    public void reset() {
        this.value = 0.0f;
        this.lastTimeSeconds = 0.0;
        this.initialized = false;
    }

    /**
     * Advances the smoothed value toward {@code target} over
     * {@code transitionSeconds} at wall-clock timestamp {@code nowSeconds}.
     */
    public float update(float target, float transitionSeconds, double nowSeconds) {
        if (!Float.isFinite(target) || !Double.isFinite(nowSeconds)) {
            return value;
        }
        if (!initialized) {
            value = target;
            lastTimeSeconds = nowSeconds;
            initialized = true;
            return value;
        }

        double dt = nowSeconds - lastTimeSeconds;
        lastTimeSeconds = nowSeconds;

        if (!(dt > 0.0) || !Double.isFinite(dt)) {
            return value;
        }
        float diff = target - value;
        if (Math.abs(diff) <= SNAP_EPSILON || !(transitionSeconds > 0.0f) || !Float.isFinite(transitionSeconds)
                || dt >= transitionSeconds) {
            value = target;
            return value;
        }

        // The weight moves at 1 / transition per second (the transition is the time to cross the
        // whole 0..1 range), clamped to the remaining distance. Moving by a fraction of the
        // remaining distance instead was exponential and frame-rate dependent: one 1 s step
        // snapped to the target while sixty 1/60 s steps reached only about 0.63 of it.
        float step = (float) (dt / transitionSeconds);
        value = Math.abs(diff) <= step ? target : value + Math.copySign(step, diff);
        return value;
    }
}
