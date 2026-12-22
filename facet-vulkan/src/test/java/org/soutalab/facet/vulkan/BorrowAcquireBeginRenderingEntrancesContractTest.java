package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #1879, the VUID-vkCmdBeginRendering-pRenderingInfo-09592 first-cycle residue after
 * PR #1944 (measured by the q-facet-v040-2078 leg: four first-cycle violations, one per
 * swapchain image, all in buffers submitted by the async present submitter).
 * <p>
 * PR #1944 recorded the present-borrow acquire at the Lane 1 stream's begin and at the
 * pipelined packet buffer's begin. The remaining begins into the borrowed swapchain image
 * reach the queue through other entrances: the {@code VulkanDynamicRendering} funnel (the
 * backend adapter's pass begin/resume, the DirectGL sink's resume, and the pack executor's
 * stages over the seated swapchain targets, including the pack worker's own buffer) and the
 * Lane 2 window begin with its two splice resume begins. Each of those entrances must record
 * the view-guarded {@code FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny} ahead of
 * its {@code vkCmdBeginRendering}, into the very buffer that declares the attachment, so the
 * UNDEFINED / PRESENT_SRC_KHR to COLOR_ATTACHMENT_OPTIMAL transition is part of that
 * buffer's own submission.
 * <p>
 * This is a source-shape contract test: the property under test is the recording order at
 * named seats in the source (an acquire call textually ahead of the begin it guards), which
 * no device-free execution can observe, because the guarded call is a no-op unless a live
 * present borrow and a Vulkan device stand behind it. It follows the shape of
 * {@code DrawpathPresentBundleContractTest}. The pure decision the guard applies
 * ({@code FrameCoordinator.needsBorrowAcquire}) is executed directly in
 * {@code WaitingMainClearTest}.
 */
class BorrowAcquireBeginRenderingEntrancesContractTest {

    private static String source(String relative) throws IOException {
        String repoRelative = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative;
        Path path = Path.of(repoRelative);
        if (!Files.exists(path)) {
            path = Path.of("..").resolve(repoRelative);
        }
        return Files.readString(path).replace("\r\n", "\n");
    }

    private static void assertAcquireAheadOfBegin(String source, String beginNeedle, String seat) {
        int begin = source.indexOf(beginNeedle);
        assertTrue(begin > 0, seat + ": begin site not found");
        int acquire = source.lastIndexOf("recordBorrowAcquireAtBeginRenderingAny", begin);
        assertTrue(acquire > 0, seat + ": no borrow-acquire record ahead of the begin");
        String between = source.substring(acquire, begin);
        assertTrue(!between.contains("vkCmdBeginRendering"),
                seat + ": another begin sits between the acquire record and the begin it guards");
    }

    @Test
    void dynamicRenderingFunnelRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        String source = source("hal/VulkanDynamicRendering.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(cmd, rendering)",
                "VulkanDynamicRendering.beginRendering");
    }

    @Test
    void lane2WindowBeginRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(this.frame.commandBuffer, begin)",
                "Lane2ImmediateRecorder window begin");
    }

    @Test
    void hudCacheCompositeRecordsBorrowAcquireAheadOfItsBegin() throws IOException {
        // The residue measured after PR #1950 (facet-1950accept2-1217 leg, 10 hits):
        // the composite funnel records no transition of its destination view, so a
        // caller whose acquire landed in another buffer of the frame left the
        // borrowed image at PRESENT_SRC_KHR for this begin.
        String source = source("HudCacheCompositePass.java");
        assertAcquireAheadOfBegin(source, "vkCmdBeginRendering(cmd, rendering);",
                "HudCacheCompositePass.recordInto");
    }

    @Test
    void maskedClearDrawRecordsBorrowAcquireAheadOfItsColorBegin() throws IOException {
        String source = source("MaskedClearDraw.java");
        assertAcquireAheadOfBegin(source, "vkCmdBeginRendering(cmd, rendering);",
                "MaskedClearDraw.recordDynamic");
    }

    @Test
    void lane2SpliceResumesRecordBorrowAcquireAheadOfTheirBegins() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(this.frame.commandBuffer, resume)",
                "Lane2ImmediateRecorder splice fallback resume");
        assertAcquireAheadOfBegin(source, "VK13.vkCmdBeginRendering(next, resume)",
                "Lane2ImmediateRecorder splice auxiliary resume");
    }

    /**
     * Issue #3973: the worker records its buffer at any time after the hand-off, also after the render thread has
     * folded the present transition into a buffer that is submitted later. The tracked layout then reads
     * PRESENT_SRC_KHR while the worker's buffer still runs ahead of the fold (VUID-vkCmdDraw-None-09600), so the
     * worker must not decide from it.
     */
    @Test
    void pipelinedWorkerLeavesTheBorrowAcquireToTheRenderThread() throws IOException {
        String source = source("PipelinedRenderThread.java");
        int start = source.indexOf("private void recordPacketVulkan(");
        int begin = source.indexOf("VK13.vkCmdBeginRendering(cmd, rendering)", start);
        assertTrue(start > 0 && begin > start, "the worker's begin site not found");
        assertFalse(source.contains("FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny("),
                "the worker reads and advances a layout the render thread has already moved on");
    }

    /** Issue #3973: the hand-off records the acquire the worker's begin needs, into the buffer submitted before it. */
    @Test
    void lane2SpliceRecordsTheBorrowAcquireAheadOfTheWorkerBuffer() throws IOException {
        String source = source("Lane2ImmediateRecorder.java");
        int splice = source.indexOf("this.frame.spliceExternalPrimary(p.cmd)");
        assertTrue(splice > 0, "the hand-off's splice not found");
        int passEnd = source.lastIndexOf("VulkanDynamicRendering.endRendering(this.frame.commandBuffer)", splice);
        int acquire = source.lastIndexOf("FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(", splice);
        assertTrue(passEnd > 0 && acquire > passEnd,
                "the acquire has to follow the pass end and precede the splice that queues the worker's buffer");
        assertTrue(source.substring(acquire, splice).contains("this.frame.commandBuffer, colorView)"),
                "the acquire belongs in the buffer the splice submits ahead of the worker's");
    }
}
