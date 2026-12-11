package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Which copy sources owe the default framebuffer's alpha rule (issue #1178). GL's default framebuffer has no
 * alpha bits, so a copy out of GL name 0 yields alpha 1 whatever the colour attachment held. In the GL-less
 * route two images stand in for name 0: the frame image (main route) and the default pair's image (the route
 * {@code GuiMainMenu.renderSkybox} takes after unbinding the main framebuffer). The predicate once matched
 * only the frame image, so the panorama's copies out of the default pair served alpha &asymp;0.43 into the
 * panorama texture and its SRC_ALPHA composite darkened the title screen.
 */
class WindowAlphaSourceTest {
    private static final long FRAME = 0x1000L;
    private static final long DEFAULT_PAIR = 0x2000L;
    private static final long CHAIN_PAIR = 0x3000L;

    @Test
    void frameImageUnderNameZeroIsAWindowSource() {
        assertTrue(TextureCopyService.windowAlphaSource(0, 0L, FRAME, DEFAULT_PAIR, FRAME));
    }

    @Test
    void defaultPairImageUnderNameZeroIsAWindowSource() {
        // The panorama case: at copy time the current target is the pair's own binding, not 0, so the
        // frame-image arm's current-target condition must not gate this arm.
        assertTrue(TextureCopyService.windowAlphaSource(0, 7L, FRAME, DEFAULT_PAIR, DEFAULT_PAIR));
        assertTrue(TextureCopyService.windowAlphaSource(0, 0L, FRAME, DEFAULT_PAIR, DEFAULT_PAIR));
    }

    @Test
    void aGameFramebufferKeepsItsAlpha() {
        // A chain pair is a game framebuffer: it has the alpha channel the game asked for, so no forcing.
        assertFalse(TextureCopyService.windowAlphaSource(0, 7L, FRAME, DEFAULT_PAIR, CHAIN_PAIR));
        assertFalse(TextureCopyService.windowAlphaSource(3, 0L, FRAME, DEFAULT_PAIR, FRAME));
        assertFalse(TextureCopyService.windowAlphaSource(3, 0L, FRAME, DEFAULT_PAIR, DEFAULT_PAIR));
    }

    @Test
    void absentImagesNeverMatch() {
        assertFalse(TextureCopyService.windowAlphaSource(0, 0L, 0L, 0L, 0L));
        assertFalse(TextureCopyService.windowAlphaSource(0, 0L, FRAME, 0L, CHAIN_PAIR));
        // The frame-image arm still requires the window to be the current target.
        assertFalse(TextureCopyService.windowAlphaSource(0, 7L, FRAME, DEFAULT_PAIR, FRAME));
    }
}
