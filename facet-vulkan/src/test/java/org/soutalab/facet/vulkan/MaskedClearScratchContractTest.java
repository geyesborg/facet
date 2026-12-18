package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next51 scratch contract for the masked-clear seats in
 * {@link GllessFrameTarget}: the two per-clear arrays (the alpha-forced colour
 * and the single colour view) are refilled instance scratch, not fresh
 * allocations. These tests execute the production fill helpers the seats call
 * and judge by the returned state: the same array instance comes back, every
 * element is overwritten (no stale channel or view survives a refill), and
 * the masked form's alpha is forced to 1 whatever the clear colour carried.
 * They prove nothing about a frame - only that the fill the seats perform is
 * the fill whose values {@code MaskedClearDraw.recordDynamic} reads
 * synchronously before returning.
 */
class MaskedClearScratchContractTest {

    @Test
    void theColourFillReturnsTheScratchWithAlphaForcedToOne() {
        float[] scratch = {9.0f, 9.0f, 9.0f, 9.0f};
        float[] filled = GllessFrameTarget.fillMaskedClearColour(scratch,
                new float[] {0.25f, 0.5f, 0.75f, 0.125f});
        assertSame(scratch, filled);
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f}, filled);
    }

    @Test
    void aSecondColourFillLeavesNothingOfTheFirst() {
        float[] scratch = new float[4];
        GllessFrameTarget.fillMaskedClearColour(scratch, new float[] {1.0f, 0.0f, 0.0f, 0.0f});
        float[] filled = GllessFrameTarget.fillMaskedClearColour(scratch,
                new float[] {0.0f, 0.0f, 1.0f, 0.5f});
        assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 1.0f}, filled);
    }

    @Test
    void theViewFillReturnsTheScratchNamingOnlyTheNewView() {
        long[] scratch = {12345L};
        long[] filled = GllessFrameTarget.fillSingleView(scratch, 6789L);
        assertSame(scratch, filled);
        assertArrayEquals(new long[] {6789L}, filled);
    }
}
