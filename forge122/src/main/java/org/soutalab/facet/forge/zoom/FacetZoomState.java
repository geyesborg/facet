package org.soutalab.facet.forge.zoom;

/**
 * Pure state machine for Facet's built-in OptiFine-style FOV zoom (R-92).
 *
 * <p>Kept free of Minecraft / LWJGL types so all transition, clamping, smooth-decay,
 * and hand-pass isolation invariants can be verified directly in offline unit tests.
 * Defaults to OFF and inactive; unless explicitly enabled and bound, every query
 * returns neutral identity values ({@code 1.0f}).
 */
public final class FacetZoomState {
    public static final float MIN_ZOOM_FACTOR = 1.0f;
    public static final float MAX_ZOOM_FACTOR = 16.0f;
    public static final float DEFAULT_ZOOM_FACTOR = 4.0f;
    public static final float MAX_DT_SECONDS = 0.1f;
    public static final float SMOOTH_RATE = 18.0f;
    private static final float EPSILON = 1.0e-4f;

    private float currentZoom = 1.0f;
    private boolean activelyZooming = false;

    public float currentZoom() {
        return currentZoom;
    }

    public boolean isActivelyZooming() {
        return activelyZooming;
    }

    public void reset() {
        currentZoom = 1.0f;
        activelyZooming = false;
    }

    /**
     * Advances the zoom factor by one frame.
     *
     * @param enabled      whether the player explicitly enabled zoom in config (default false)
     * @param keyBound     whether the player explicitly bound a non-zero key (default false)
     * @param keyDown      whether the bound zoom key is currently held
     * @param screenOpen   whether a GUI screen is currently open
     * @param windowActive whether the game window currently has focus
     * @param targetFactor configured zoom divisor ({@link #MIN_ZOOM_FACTOR}..{@link #MAX_ZOOM_FACTOR})
     * @param smooth       whether to smoothly interpolate toward the target factor
     * @param dtSeconds    elapsed seconds since last update (clamped to {@code [0, MAX_DT_SECONDS]})
     * @return the updated effective zoom divisor ({@code >= 1.0f})
     */
    public float update(
            boolean enabled,
            boolean keyBound,
            boolean keyDown,
            boolean screenOpen,
            boolean windowActive,
            float targetFactor,
            boolean smooth,
            float dtSeconds) {
        if (!enabled || !keyBound) {
            reset();
            return 1.0f;
        }
        boolean wantZoom = keyDown && !screenOpen && windowActive;
        activelyZooming = wantZoom;
        // clampFactor, not the plain clamp: a non-finite target (a config
        // value that reached here unsanitised) must take the same default
        // clampFactor/scrollZoom/config load already give it. The plain
        // min/max clamp passes NaN straight through, which poisons
        // currentZoom (and with it the FOV and sensitivity answers) and
        // never decays back, because every later clamp of NaN is NaN.
        float clampedTarget = wantZoom ? clampFactor(targetFactor) : 1.0f;
        if (!smooth) {
            currentZoom = clampedTarget;
            return currentZoom;
        }
        float dt = Float.isFinite(dtSeconds) ? clamp(dtSeconds, 0.0f, MAX_DT_SECONDS) : 0.0f;
        float alpha = 1.0f - (float) Math.exp(-SMOOTH_RATE * dt);
        currentZoom = currentZoom + (clampedTarget - currentZoom) * alpha;
        if (Math.abs(currentZoom - clampedTarget) < EPSILON) {
            currentZoom = clampedTarget;
        }
        currentZoom = clamp(currentZoom, MIN_ZOOM_FACTOR, MAX_ZOOM_FACTOR);
        return currentZoom;
    }

    /**
     * Applies the current zoom divisor to a field-of-view angle.
     *
     * <p>Per NEON-FEATURE-TRIO-RULING §3.2, {@code useFovSetting == false} (the first-person
     * hand pass) is never modified.
     */
    public float applyFov(float baseFov, boolean useFovSetting) {
        if (!useFovSetting || currentZoom <= 1.0f + EPSILON) {
            return baseFov;
        }
        return Math.max(1.0f, baseFov / currentZoom);
    }

    /**
     * Mouse sensitivity multiplier corresponding to the current zoom divisor.
     */
    public float sensitivityMultiplier() {
        if (currentZoom <= 1.0f + EPSILON) {
            return 1.0f;
        }
        return 1.0f / currentZoom;
    }

    public static float clampFactor(float factor) {
        if (!Float.isFinite(factor)) {
            return DEFAULT_ZOOM_FACTOR;
        }
        return clamp(factor, MIN_ZOOM_FACTOR, MAX_ZOOM_FACTOR);
    }

    /**
     * Adjusts the configured zoom factor by one scroll wheel step (R-92).
     * Positive wheel delta zooms in; negative zooms out, clamped to [MIN, MAX].
     */
    public static float scrollZoom(float currentTarget, int wheelDelta) {
        float base = clampFactor(currentTarget);
        if (wheelDelta == 0) {
            return base;
        }
        float factor = wheelDelta > 0 ? base * 1.25f : base / 1.25f;
        return clamp(factor, MIN_ZOOM_FACTOR, MAX_ZOOM_FACTOR);
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    /**
     * Pure lifecycle for the zoom mouse-sensitivity override (#2256).
     *
     * <p>The override writes a scaled value into a settings field other code
     * also owns. It therefore records the exact value it last wrote: an
     * intervening change (options slider, another mod, a command) is adopted
     * as the new base instead of being overwritten from the stale saved
     * value, and {@link #release(float)} only restores the base when the
     * field still holds the last-written value. An intervening change that
     * happens to equal the last-written value is indistinguishable from no
     * change and restores the base, as before.
     */
    public static final class SensitivityOverride {
        private boolean active = false;
        private float saved = 0.5f;
        private float lastWritten = 0.5f;

        public boolean isActive() {
            return active;
        }

        /** Value to write into the field for this frame. */
        public float apply(float current, float multiplier) {
            if (!active || current != lastWritten) {
                saved = current;
            }
            active = true;
            lastWritten = saved * multiplier;
            return lastWritten;
        }

        /**
         * Ends the override; returns the value the field should hold: the
         * saved base if the field still holds the last-written scaled
         * value, otherwise the intervening value, untouched.
         */
        public float release(float current) {
            boolean untouched = active && current == lastWritten;
            active = false;
            return untouched ? saved : current;
        }

        /** Ends the override without writing (settings object unavailable). */
        public void clear() {
            active = false;
        }
    }

    /**
     * Pure lifecycle for the zoom smooth-camera (cinematic) override
     * (#2256); same last-written contract as {@link SensitivityOverride}.
     * Toggling smooth camera with its keybind while zoom forces it on is
     * adopted as the new base, so releasing zoom restores the toggled
     * state rather than the pre-zoom one.
     */
    public static final class SmoothCameraOverride {
        private boolean active = false;
        private boolean saved = false;
        private boolean lastWritten = false;

        public boolean isActive() {
            return active;
        }

        /** Value to write into the field for this frame (always on). */
        public boolean apply(boolean current) {
            if (!active || current != lastWritten) {
                saved = current;
            }
            active = true;
            lastWritten = true;
            return lastWritten;
        }

        /** Ends the override; see {@link SensitivityOverride#release(float)}. */
        public boolean release(boolean current) {
            boolean untouched = active && current == lastWritten;
            active = false;
            return untouched ? saved : current;
        }

        /** Ends the override without writing (settings object unavailable). */
        public void clear() {
            active = false;
        }
    }
}
