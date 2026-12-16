package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The immediate path issues the GL viewport as given and clips only the scissor, as the raw-GL path
 * ({@code VulkanDirectGlSink.applyDynamicState}) already does.
 * <p>
 * The rule used to clamp the viewport itself to the pass area, and an off-target window's pass area was the
 * window's extent. Clamping a viewport changes its mapping, so Xaero's Minimap - which draws its map into
 * 512x512 framebuffers with {@code glViewport(0, 0, 512, 512)} - was squashed into 480 rows in an 854x480
 * window and the image's top 32 rows were never written (a flat clear-colour band across the minimap).
 */
class ViewportPassThroughContractTest {

    @Test
    void aViewportTallerThanTheAreaKeepsItsMapping() {
        // The minimap's 512x512 viewport against the old window-sized area: the mapping stays 512x512.
        int[] rect = Lane2ImmediateRecorder.facet$viewportScissorRect(
                new int[] {0, 0, 512, 512}, null, false, 854, 480);
        assertArrayEquals(new int[] {0, 0, 512, 512}, java.util.Arrays.copyOf(rect, 4),
                "the viewport is a mapping and must not be clamped.");
        assertArrayEquals(new int[] {0, 0, 512, 480}, java.util.Arrays.copyOfRange(rect, 4, 8),
                "the scissor is the only clip.");
    }

    @Test
    void aChainPairSizedAreaWritesTheWholeImage() {
        int[] rect = Lane2ImmediateRecorder.facet$viewportScissorRect(
                new int[] {0, 0, 512, 512}, null, false, 512, 512);
        assertArrayEquals(new int[] {0, 0, 512, 512, 0, 0, 512, 512}, rect,
                "with the image's own extent as the area every row of the 512x512 image is drawn.");
    }

    @Test
    void aWindowSizedViewportOnASmallerImageMapsAsBefore() {
        // A mod that never set its viewport draws into a 256x256 image with the window's 854x480 viewport.
        // The mapping is the window's, as it was when the area was the window's extent; the scissor now stops
        // at the image's edge, where the render area already stopped.
        int[] rect = Lane2ImmediateRecorder.facet$viewportScissorRect(
                new int[] {0, 0, 854, 480}, null, false, 256, 256);
        assertArrayEquals(new int[] {0, 0, 854, 480, 0, 0, 256, 256}, rect);
    }

    @Test
    void aViewportPastTheDeviceLimitsKeepsTheClippedForm() {
        int tooWide = GlDeviceLimits.maxViewportWidth() + 1;
        assertFalse(Lane2ImmediateRecorder.facet$viewportPassesThrough(new int[] {0, 0, tooWide, 100}),
                "a width past maxViewportDimensions cannot reach vkCmdSetViewport.");
        int[] rect = Lane2ImmediateRecorder.facet$viewportScissorRect(
                new int[] {0, 0, tooWide, 100}, null, false, 854, 480);
        assertArrayEquals(new int[] {0, 0, 854, 100, 0, 0, 854, 100}, rect);
        assertFalse(Lane2ImmediateRecorder.facet$viewportPassesThrough(new int[] {0, 0, 0, 100}),
                "a zero extent is not a Vulkan viewport.");
        assertTrue(Lane2ImmediateRecorder.facet$viewportPassesThrough(new int[] {-10, -20, 100, 100}),
                "a negative origin inside viewportBoundsRange passes through.");
    }

    /**
     * Source shape is the contract here: the pass area is assigned inside {@code recordImmediateOnlyPass}, which
     * needs a live device to execute. The off-target window must take its area from the attached image's extent.
     */
    @Test
    void theOffTargetPassAreaIsTheAttachedImagesExtent() throws Exception {
        Path source = Paths.get("src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        String text = new String(Files.readAllBytes(source), StandardCharsets.UTF_8);
        String normalized = text.replace("\r\n", "\n");
        assertTrue(normalized.contains("this.passAreaWidth = passWidth;\n        this.passAreaHeight = passHeight;\n"),
                "the off-target window's pass area must be the attached image's extent, not the window's.");
    }
}
