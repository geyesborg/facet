package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The borrowed-present viewport origin (seat bundle 2026-12-02 section 3): every
 * seat that issues a negative-height {@code VkViewport} into a borrowed swapchain
 * image must take its origin from {@link PresentFlip#flipViewportY} - the far
 * edge, {@code frameHeight - y} - and never from {@code flipY}, whose value is
 * the scissor/readback conversion. With {@code flipY} as the origin the whole
 * flipped frame rasterizes at rows {@code [-H, 0]} and is clipped away (the
 * black world and the never-presented title screen). These pins hold the four
 * seats to the corrected form; the arithmetic itself is pinned in
 * {@link PresentFlipTest}.
 */
class PresentFlipViewportOriginContractTest {

    /** Seat 1: the Lane 2 pass default viewport, with its trackers and dedup check aligned. */
    @Test
    void passDefaultViewportOriginIsTheFarEdge() throws IOException {
        String method = slice(recorderSource(),
                "void setViewportAndScissor(MemoryStack stack, int areaWidth, int areaHeight)",
                "this.passScH = areaHeight;");
        assertTrue(method.contains("int vpY = flip ? PresentFlip.flipViewportY(areaHeight, 0) : 0;"),
                "the flipped pass viewport origin must be flipViewportY(areaHeight, 0)");
        assertTrue(method.contains(".y(vpY)"), "the issued viewport must carry vpY");
        assertTrue(method.contains("this.passVpY = vpY;"),
                "the pass tracker must hold the issued origin");
        assertTrue(method.contains("this.passVpY == vpY"),
                "the dedup check must compare the tracker against the issued origin");
        assertFalse(method.contains(".y(0.0f)"),
                "an origin of 0 with a negative height clips the whole pass off the image");
    }

    /** Seat 2: the per-group viewport of facet$issueViewportScissor; its scissor keeps flipY. */
    @Test
    void groupViewportOriginIsTheFarEdgeAndScissorKeepsFlipY() throws IOException {
        String flipBlock = slice(recorderSource(),
                "void facet$issueViewportScissor(int[] rect)",
                "scissorY = PresentFlip.flipY(frameHeight, scissorY, scissorHeight);");
        assertTrue(flipBlock.contains("y = PresentFlip.flipViewportY(frameHeight, y);"),
                "the flipped group viewport origin must be flipViewportY(frameHeight, y)");
        assertFalse(flipBlock.contains("y = PresentFlip.flipY(frameHeight, y, height);"),
                "flipY as a negative-height viewport origin clips the group off the image");
        // The end marker itself is the third assertion: the scissor origin keeps
        // the flipY conversion (asserted by the slice having found it in this method).
    }

    /** Seat 3: the Lane 3 dynamic-state viewport of VulkanDirectGlSink.applyDynamicState. */
    @Test
    void directGlViewportOriginIsTheFarEdge() throws IOException {
        String viewportBlock = slice(sinkSource(),
                "private void applyDynamicState(",
                ".height(vpH)");
        assertTrue(viewportBlock.contains("PresentFlip.flipViewportY(frameHeight, state.viewportY())"),
                "the flipped Lane 3 viewport origin must be flipViewportY(frameHeight, viewportY)");
        assertFalse(viewportBlock.contains("PresentFlip.flipY(frameHeight, state.viewportY(), vpHeight)"),
                "flipY as a negative-height viewport origin clips the draw off the image");
        assertTrue(viewportBlock.contains("float vpH = flip ? -vpHeight : vpHeight;"),
                "the height local still negates exactly when flipped");
        // The end marker is the fourth seat fact: the recorded height is that local.
    }

    /** Seat 4: the pack final pass' present flip in PackFrameExecutor.applyFinalPresentFlip. */
    @Test
    void packFinalPresentViewportOriginIsTheFarEdge() throws IOException {
        String viewportBlock = slice(packExecutorSource(),
                "private void applyFinalPresentFlip(",
                ".height(-vpH)");
        assertTrue(viewportBlock.contains(".y(PresentFlip.flipViewportY((float) height, vpY))"),
                "the flipped final-pass viewport origin must be flipViewportY(height, vpY)");
        assertFalse(viewportBlock.contains("height - (vpY + vpH)"),
                "height - (vpY + vpH) is flipY: with a negative height it clips the pass off the image");
        // The end marker is the fourth seat fact: the height still negates on the borrowed target.
    }

    /** The source span from the seat's marker through its end marker, both inclusive. */
    private static String slice(String source, String startMarker, String endMarker) {
        int start = source.indexOf(startMarker);
        assertTrue(start >= 0, "seat not found: " + startMarker);
        int end = source.indexOf(endMarker, start);
        assertTrue(end >= 0, "seat end not found after " + startMarker + ": " + endMarker);
        return source.substring(start, end + endMarker.length());
    }

    private static String recorderSource() throws IOException {
        return readSource("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
    }

    private static String sinkSource() throws IOException {
        return readSource("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
    }

    private static String packExecutorSource() throws IOException {
        return readSource("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java");
    }

    private static String readSource(String relative) throws IOException {
        Path path = Path.of(relative);
        return Files.readString(Files.exists(path) ? path : Path.of("..").resolve(path));
    }
}
