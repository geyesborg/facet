package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract tests for Lane 2 wave-2 overhead reductions: 4-slot immutable ring caches for
 * group state and replay projection snapshots, plus the exact full-area unclipped viewport
 * tracker fast path.
 */
class Lane2OverheadWave2ContractTest {

    @Test
    void sharedStateReusesUpToFourDistinctStatesWithoutAliasingCallerScratch() {
        assertNull(ImmediateGroup.sharedState(null));

        int[] s0 = {0, 1, 0, 0};
        int[] s1 = {1, 1, 0, 0};
        int[] s2 = {2, 1, 0, 0};
        int[] s3 = {3, 1, 0, 0};

        int[] c0 = ImmediateGroup.sharedState(s0);
        assertNotSame(s0, c0);
        assertArrayEquals(s0, c0);

        int[] c1 = ImmediateGroup.sharedState(s1);
        int[] c2 = ImmediateGroup.sharedState(s2);
        int[] c3 = ImmediateGroup.sharedState(s3);

        // Mutating a caller scratch array must not corrupt any cached snapshot.
        int[] probe = {0, 1, 0, 0};
        assertSame(c0, ImmediateGroup.sharedState(probe));
        assertSame(c1, ImmediateGroup.sharedState(new int[]{1, 1, 0, 0}));
        assertSame(c2, ImmediateGroup.sharedState(new int[]{2, 1, 0, 0}));
        assertSame(c3, ImmediateGroup.sharedState(new int[]{3, 1, 0, 0}));

        probe[0] = 99;
        assertEquals(0, c0[0]);
    }

    @Test
    void replayProjectionRingFindsMostRecentFourAndRejectsUnknown() {
        float[][] ring = new float[Lane2ImmediateRecorder.REPLAY_PROJECTION_SLOTS][];
        float[] p0 = {1f, 0f, 0f, 0f};
        float[] p1 = {2f, 0f, 0f, 0f};
        float[] p2 = {3f, 0f, 0f, 0f};
        float[] p3 = {4f, 0f, 0f, 0f};
        ring[0] = p0;
        ring[1] = p1;
        ring[2] = p2;
        ring[3] = p3;

        assertEquals(3, Lane2ImmediateRecorder.facet$findProjectionSlot(ring, 0, p3));
        assertEquals(0, Lane2ImmediateRecorder.facet$findProjectionSlot(ring, 0, p0));
        assertEquals(2, Lane2ImmediateRecorder.facet$findProjectionSlot(ring, 0, p2));
        assertEquals(-1, Lane2ImmediateRecorder.facet$findProjectionSlot(ring, 0, new float[]{5f, 0f, 0f, 0f}));
        assertEquals(-1, Lane2ImmediateRecorder.facet$findProjectionSlot(ring, 0, new float[]{1f, 0f}));
    }

    @Test
    void fullAreaViewportFastPathMatchesOwnedAndFlippedTrackersStrictly() {
        // Owned (unflipped) full area match.
        assertTrue(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                false, 1280, 720, 0f, 1f,
                0, 0, 1280, 720, 0f, 1f,
                0, 0, 1280, 720));

        // Flipped target full area match.
        int flippedVpY = PresentFlip.flipViewportY(720, 0);
        int flippedScY = PresentFlip.flipY(720, 0, 720);
        assertTrue(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                true, 1280, 720, 0f, 1f,
                0, flippedVpY, 1280, -720, 0f, 1f,
                0, flippedScY, 1280, 720));

        // Mismatches must fall through to the full issuer.
        assertFalse(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                false, 1280, 720, 0f, 0.5f,
                0, 0, 1280, 720, 0f, 1f,
                0, 0, 1280, 720));
        assertFalse(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                false, 1280, 720, 0f, 1f,
                0, 0, 640, 720, 0f, 1f,
                0, 0, 1280, 720));
        assertFalse(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                false, 1280, 720, 0f, 1f,
                0, 0, 1280, 720, 0f, 1f,
                1, 0, 1279, 720));
        assertFalse(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                true, 1280, 720, 0f, 1f,
                0, 0, 1280, 720, 0f, 1f,
                0, 0, 1280, 720));
        assertFalse(Lane2ImmediateRecorder.facet$matchesFullAreaViewportTrackers(
                false, 0, 720, 0f, 1f,
                0, 0, 0, 720, 0f, 1f,
                0, 0, 0, 720));
    }
}
