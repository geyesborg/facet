package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The halflife smoothing the feeder applies to wetness and the smoothed eye
 * brightness (Complementary audit EXE-11): the value approaches its target
 * exponentially on the pack's halflife directives - wetnessHalflife rising,
 * drynessHalflife falling, eyeBrightnessHalflife for the eye pair - where the
 * old feeder decayed wetness by a fixed per-frame factor and copied the raw
 * eye brightness into the "smooth" uniforms unsmoothed.
 */
class ShaderFrameStateFeederSmoothingTest {

    private static final float EPS = 1e-4f;

    @Test
    void oneHalfLifeClosesHalfTheDistance() {
        assertEquals(0.5f, ShaderFrameStateFeeder.smoothHalfLife(0.0f, 1.0f, 10.0f, 10.0f, 10.0f), EPS);
        assertEquals(0.5f, ShaderFrameStateFeeder.smoothHalfLife(1.0f, 0.0f, 10.0f, 10.0f, 10.0f), EPS);
    }

    @Test
    void risingUsesTheUpHalfLifeAndFallingTheDownHalfLife() {
        // Rising with a 10 s up halflife over 10 s closes half the distance
        // even when the down halflife is far longer.
        assertEquals(0.5f, ShaderFrameStateFeeder.smoothHalfLife(0.0f, 1.0f, 10.0f, 10.0f, 10_000.0f), EPS);
        // Falling with a 10 s down halflife over 10 s closes half the
        // distance even when the up halflife is far longer.
        assertEquals(0.5f, ShaderFrameStateFeeder.smoothHalfLife(1.0f, 0.0f, 10.0f, 10_000.0f, 10.0f), EPS);
    }

    @Test
    void zeroHalfLifeSnapsAndZeroFrameTimeFreezes() {
        assertEquals(1.0f, ShaderFrameStateFeeder.smoothHalfLife(0.25f, 1.0f, 0.016f, 0.0f, 0.0f), EPS);
        assertEquals(0.0f, ShaderFrameStateFeeder.smoothHalfLife(0.75f, 0.0f, 0.016f, 0.0f, 0.0f), EPS);
        assertEquals(0.25f, ShaderFrameStateFeeder.smoothHalfLife(0.25f, 1.0f, 0.0f, 600.0f, 200.0f), EPS);
    }

    @Test
    void theApproachNeverOvershootsAndSettlesAtTheTarget() {
        float afterLongFrame = ShaderFrameStateFeeder.smoothHalfLife(0.0f, 1.0f, 100.0f, 10.0f, 10.0f);
        assertTrue(afterLongFrame > 0.99f && afterLongFrame < 1.0f,
                "a long frame approaches but never crosses the target: " + afterLongFrame);
        assertEquals(0.5f, ShaderFrameStateFeeder.smoothHalfLife(0.5f, 0.5f, 1.0f, 10.0f, 10.0f), EPS);
    }

    @Test
    void frameRateDoesNotChangeTheRate() {
        // Sixty 1/60 s steps and one 1 s step over the same second land on
        // the same value: the smoothing runs on frame time, not frame count
        // (the fixed per-frame decay it replaces sped up with the frame rate).
        float stepped = 0.0f;
        for (int i = 0; i < 60; i++) {
            stepped = ShaderFrameStateFeeder.smoothHalfLife(stepped, 1.0f, 1.0f / 60.0f, 10.0f, 10.0f);
        }
        float single = ShaderFrameStateFeeder.smoothHalfLife(0.0f, 1.0f, 1.0f, 10.0f, 10.0f);
        assertEquals(single, stepped, 1e-3f);
    }
}
