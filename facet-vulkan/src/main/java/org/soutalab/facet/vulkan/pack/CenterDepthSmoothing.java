/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

/**
 * The centre-depth smoothing series (ledger R-171): folds one raw centre-depth
 * sample per frame into the time-smoothed value the packs read as
 * {@code centerDepthSmooth}.
 *
 * <p>The meaning is the Iris one - an exponential approach toward the latest
 * sample, {@code factor = 1 - exp(-ln2 * dt / halfLife)}, over the raw
 * (non-linear) depth at the centre of {@code depthtex0} - but the form is
 * Facet's: a plain CPU recurrence fed by the executor's asynchronous readback,
 * with the frame time handed in explicitly instead of a global timer, and a
 * single half-life for both directions (the Iris original decays through one
 * factor; the up/down split of {@code SmoothFloat} belongs to the packs'
 * {@code smooth()} property variables, not to this uniform).
 *
 * <p>The first finite sample snaps: there is no earlier value to approach
 * from, and approaching from the frame state's placeholder (0.5) would sweep
 * the depth of field across the scene on the first frames. A NaN sample never
 * enters the series - a cleared D32 depth target cannot produce one, so a NaN
 * here means the readback itself is broken, and poisoning the accumulator
 * would hide that behind a permanently wrong focus.
 */
final class CenterDepthSmoothing {

    private static final double LN_OF_2 = Math.log(2.0);

    private boolean initialized;
    private float value;

    /** Whether at least one finite sample has entered the series. */
    boolean initialized() {
        return initialized;
    }

    /** The current smoothed value; meaningful only once {@link #initialized()}. */
    float value() {
        return value;
    }

    /**
     * Folds one raw sample into the series and returns the smoothed value.
     *
     * @param sample          the raw centre depth of the frame just sampled
     * @param dtSeconds       the frame time the sample's frame ran with
     * @param halfLifeSeconds the smoothing half-life; {@code <= 0} disables
     *                        smoothing (the value tracks the sample exactly)
     */
    float update(float sample, float dtSeconds, float halfLifeSeconds) {
        if (!Float.isFinite(sample)) {
            return value;
        }
        if (!initialized) {
            value = sample;
            initialized = true;
            return value;
        }
        if (!(halfLifeSeconds > 0.0f) || !Float.isFinite(halfLifeSeconds)) {
            value = sample;
            return value;
        }
        if (!(dtSeconds > 0.0f) || !Float.isFinite(dtSeconds)) {
            return value;
        }
        double factor = 1.0 - Math.exp(-LN_OF_2 * dtSeconds / halfLifeSeconds);
        value = (float) (value + (sample - value) * factor);
        return value;
    }
}
