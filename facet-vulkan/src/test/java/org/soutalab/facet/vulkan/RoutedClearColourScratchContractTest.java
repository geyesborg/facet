package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The #1822 next54 scratch contract for
 * {@link Lane2ImmediateRecorder#facet$consumeRoutedTargetClear}: the clear colour the
 * consume hands to {@code applyGameClearToChainPair} is the recorder's reused scratch
 * refilled in place, not a fresh {@code float[4]} on every consumed routed clear. These
 * tests execute the production fill helper the latched arm calls and judge by the
 * returned state: the same array instance comes back, its length stays exactly four,
 * and every component is overwritten, so no component of an earlier clear survives a
 * refill. The ordinary arm writes the same scratch through
 * {@code FramebufferClearState.clearColor(float[])}, which fills all four components by
 * the same contract. They prove nothing about a frame - only that the fill the seat
 * performs produces exactly the array the pair's clear reads synchronously inside the
 * consume.
 */
class RoutedClearColourScratchContractTest {

    @Test
    void theFillReturnsTheScratchCarryingOnlyTheNewColour() {
        float[] scratch = {9.0f, 8.0f, 7.0f, 6.0f};
        float[] filled = Lane2ImmediateRecorder.fillRoutedClearColour(scratch, 0.25f, 0.5f, 0.75f, 1.0f);
        assertSame(scratch, filled);
        assertEquals(4, filled.length);
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f}, filled);
    }

    @Test
    void aSecondFillLeavesNothingOfTheFirstColour() {
        float[] scratch = new float[4];
        Lane2ImmediateRecorder.fillRoutedClearColour(scratch, 1.0f, 0.0f, 0.0f, 1.0f);
        float[] filled = Lane2ImmediateRecorder.fillRoutedClearColour(scratch, 0.0f, 0.0f, 0.0f, 0.0f);
        assertArrayEquals(new float[] {0.0f, 0.0f, 0.0f, 0.0f}, filled);
    }
}
