package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-1875: TerrainRenderWorker SIGSEGV at
 * {@code vkCmdDrawIndexedIndirectCount} (hs_err on main 57b606075:
 * Lane1TerrainFrontend.submitTerrainWorkerPass -&gt; recordTerrainPass -&gt;
 * drawPass, SIGSEGV in libvulkan_radeon.so+0x1a3f49).
 *
 * <p>{@code submitTerrainWorkerPass} sets {@code workerCaptureActive} and
 * records the pass into a capture stream so CPU draws are packed into the
 * worker packet. {@code sinkDraw} honoured the flag; the GPU-cull
 * {@code drawPass} bypassed it and issued the indirect-count draw straight
 * into the primary command buffer, which at capture time is outside any
 * rendering scope with no pipeline bound.
 *
 * <p>The suppression decision is a pure function and is exercised directly.
 * The {@code drawPass} seat itself is device-bound, so its wiring is pinned
 * by source contracts: which guard the device-bound seat applies cannot be
 * observed without a live device, so the seat's shape itself is the
 * contract (AGENTS.md).
 */
class Lane1WorkerCaptureDrawPassContractTest {

    private static final String FRONTEND =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/Lane1TerrainFrontend.java";

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }

    private static String methodSlice(String source, String signature, String nextSignature)
            throws IOException {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "missing method: " + signature);
        int end = nextSignature == null ? source.length() : source.indexOf(nextSignature, start);
        assertTrue(end > start, "missing next method after: " + signature);
        return source.substring(start, end);
    }

    @Test
    void captureSuppressesGpuCullDrawAndOnlyCapture() {
        assertTrue(Lane1TerrainFrontend.suppressGpuCullDrawDuringCapture(true));
        assertFalse(Lane1TerrainFrontend.suppressGpuCullDrawDuringCapture(false));
    }

    @Test
    void drawPassChecksCaptureBeforeTouchingAnyCommandBuffer() throws IOException {
        String slice = methodSlice(read(FRONTEND),
                "public void drawPass(VulkanCommandStream stream, TerrainPassKind kind, int layer,",
                "private int maxAxisIndirectCount()");
        int guard = slice.indexOf("suppressGpuCullDrawDuringCapture(workerCaptureActive)");
        int firstBufferUse = slice.indexOf("commandBufferFor(stream)");
        int draw = slice.indexOf("VK12.vkCmdDrawIndexedIndirectCount");
        assertTrue(guard >= 0, "drawPass must consult the worker-capture suppression decision");
        assertTrue(firstBufferUse > guard,
                "the capture guard must run before any command buffer is resolved");
        assertTrue(draw > guard,
                "the capture guard must run before vkCmdDrawIndexedIndirectCount is issued");
    }

    @Test
    void captureSeatStillSetsFlagAroundRecordTerrainPass() throws IOException {
        String slice = methodSlice(read(FRONTEND),
                "public synchronized TerrainRenderWorker.Ticket submitTerrainWorkerPass(",
                "public void executeTerrainWorkerPass(");
        int set = slice.indexOf("workerCaptureActive = true;");
        int record = slice.indexOf("drawStage.recordTerrainPass(captureStream");
        int clear = slice.indexOf("workerCaptureActive = false;");
        assertTrue(set >= 0 && record > set && clear > record,
                "capture must bracket recordTerrainPass with workerCaptureActive true/false");
        // The CPU sink's capture branch is the model the GPU seat now follows:
        // it packs instead of issuing. Pin that it still exists.
        assertTrue(slice.contains("workerCapturePacked"),
                "the worker packet must still be built from the captured CPU commands");
    }

    @Test
    void sinkDrawCaptureBranchRemainsThePackingPath() throws IOException {
        String source = read(FRONTEND);
        String slice = methodSlice(source,
                "private void sinkDraw(VulkanCommandStream stream, TerrainPassKind kind,",
                "private boolean facet$stageCoalescedTranslucent(");
        int guard = slice.indexOf("if (workerCaptureActive)");
        int pack = slice.indexOf("System.arraycopy(packed, offset, workerCapturePacked");
        assertTrue(guard >= 0 && pack > guard,
                "sinkDraw must keep packing CPU draws while worker capture is active");
        assertEquals(1, source.split("VK12\\.vkCmdDrawIndexedIndirectCount").length - 1,
                "drawPass remains the only vkCmdDrawIndexedIndirectCount seat");
    }
}
