package org.soutalab.facet.impl;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class FacetFrameReleaseTest {
    @Test
    void incompleteAnimationIsExcludedInsteadOfReleasingAPartialCount() {
        assertEquals(-1L, FacetFrameRelease.frameBytes(20, index -> {
            if (index == 19) throw new IllegalArgumentException("invalid frameindex 19");
            return new int[][] {new int[8]};
        }));
    }

    @Test
    void lazySpriteFrameCountFailureIsAbsorbedPerSprite() {
        // #1122: VintageFix/LoliASM throw RuntimeException("broken aspect ratio and not an
        // animation") from getFrameCount() on the broken Chisel strobe.png sprite.
        assertEquals(-1, FacetFrameRelease.frameCountOrUnreadable(() -> {
            throw new RuntimeException("broken aspect ratio and not an animation");
        }));
        assertEquals(3, FacetFrameRelease.frameCountOrUnreadable(() -> 3));
        assertThrows(AssertionError.class, () -> FacetFrameRelease.frameCountOrUnreadable(() -> {
            throw new AssertionError("unexpected failure");
        }));
    }

    @Test
    void lazySpriteMetadataAndClearFailuresAreAbsorbedPerSprite() {
        assertNull(FacetFrameRelease.animationMetadataOrNull(() -> {
            throw new RuntimeException("broken aspect ratio and not an animation");
        }));
        assertEquals(Boolean.TRUE, FacetFrameRelease.animationMetadataOrNull(() -> true));
        assertEquals("<unknown>", FacetFrameRelease.iconNameOrUnknown(() -> {
            throw new RuntimeException("unreadable");
        }));
        assertEquals("chisel:strobe", FacetFrameRelease.iconNameOrUnknown(() -> "chisel:strobe"));
        assertFalse(FacetFrameRelease.clearFramesOrSkip(() -> {
            throw new RuntimeException("unreadable");
        }));
        assertTrue(FacetFrameRelease.clearFramesOrSkip(() -> { }));
        assertThrows(AssertionError.class, () -> FacetFrameRelease.clearFramesOrSkip(() -> {
            throw new AssertionError("unexpected failure");
        }));
    }

    @Test
    void sparseSpritesCountAllPresentMipLevels() {
        assertEquals(20L, FacetFrameRelease.frameBytes(2, index ->
                index == 0 ? null : new int[][] {new int[4], null, new int[1]}));
        assertThrows(AssertionError.class, () -> FacetFrameRelease.frameBytes(1, i -> {
            throw new AssertionError("unexpected failure");
        }));
    }
}
