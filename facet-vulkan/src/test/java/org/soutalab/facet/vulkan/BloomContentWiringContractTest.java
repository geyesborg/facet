package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1560 second stage (follow-up to PR #1886): the frame-boundary seat wiring
 * that feeds {@link BloomContentCensus} device pixels. The seats are
 * device-bound (a live Vulkan device is required to execute them), so the
 * wiring is pinned structurally: the sink seat must latch the last
 * drawFboColor0 / main colour handles, and the adapter must consume that
 * latch only after a successful present, reading each image through the
 * frame-boundary readback ({@code facet$readImageRectangle}, which flushes
 * the deferred frame and awaits idle).
 */
class BloomContentWiringContractTest {

    private static final Path SOURCE_ROOT = locateSourceRoot();

    private static Path locateSourceRoot() {
        Path dir = Path.of("").toAbsolutePath();
        for (int i = 0; i < 8 && dir != null; i++) {
            Path candidate = dir.resolve("src/main/java");
            if (Files.isDirectory(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IllegalStateException("src/main/java not found above the working directory");
    }

    private static String read(String relative) throws IOException {
        return Files.readString(SOURCE_ROOT.resolve(relative)).replace("\r\n", "\n");
    }

    @Test
    void sinkSeatLatchesDrawFboColor0AndMainColourHandles() throws IOException {
        String sink = read("org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        assertTrue(sink.contains("if (BloomContentCensus.isEnabled()) {"),
                "the latch seat must be gated on the bloomContentCensus arming key");
        assertTrue(sink.contains("bloomImage = fbo.colorImages[0].handle();"),
                "the latch must record the draw FBO colour-0 handle");
        assertTrue(sink.contains("BloomContentCensus.latch(bloomImage, bloomW, bloomH,"),
                "the sink seat must latch the latched pair into BloomContentCensus");
        assertTrue(sink.contains("main == null ? 0L : main.colorImage(), mainW, mainH);"),
                "the latch must record the main colour handle with its extents");
        int seatAt = sink.indexOf("private static void facet$bloomCensus(");
        assertTrue(seatAt >= 0, "the facet$bloomCensus sink seat must exist");
        String seat = sink.substring(seatAt);
        int latchAt = seat.indexOf("BloomContentCensus.latch(bloomImage, bloomW, bloomH,");
        int censusGateAt = seat.indexOf("facet.debug.bloomCensus");
        assertTrue(latchAt >= 0 && censusGateAt > latchAt,
                "the content latch must run before the bloomCensus early return, "
                        + "so arming only the content key still latches");
    }

    @Test
    void adapterReadsLatchedPairOnlyAfterSuccessfulPresent() throws IOException {
        String adapter = read("org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        assertTrue(adapter.contains("boolean presented = this.presentSwapchain.facet$presentFrame();\n"
                        + "        if (presented) {\n"
                        + "            facet$bloomContentReadSeat();"),
                "the read seat must run only after a successful present (frame boundary)");
        assertTrue(adapter.contains("BloomContentCensus.Latch latch = BloomContentCensus.takeLatch();"),
                "the read seat must consume the latch exactly once");
        assertTrue(adapter.contains("facet$bloomContentReadOne(latch, \"bloom\""),
                "the read seat must read the bloom (drawFboColor0) image");
        assertTrue(adapter.contains("facet$bloomContentReadOne(latch, \"main\""),
                "the read seat must read the main colour image");
    }

    @Test
    void readSeatUsesFrameBoundaryReadbackAndEmitsTheCensusLine() throws IOException {
        String adapter = read("org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        assertTrue(adapter.contains("int[] rect = BloomContentCensus.centreRect(width, height);"),
                "the read seat must read the census centre rectangle");
        assertTrue(adapter.contains("int[] pixels = facet$readImageRectangle(image, rect[0], rect[1], rect[2], rect[3]);"),
                "the read seat must read through facet$readImageRectangle");
        assertTrue(adapter.contains("BloomContentCensus.formatLine(latch.frame(), seat, image,"),
                "the read seat must emit the FACET_BLOOM_CONTENT line");
        assertTrue(adapter.contains("this.frameCoordinator.flushDeferredFrameAndAwaitIdle(\"readImageRectangle\");"),
                "facet$readImageRectangle must stay frame-boundary only: flush deferred frame and await idle");
    }
}
