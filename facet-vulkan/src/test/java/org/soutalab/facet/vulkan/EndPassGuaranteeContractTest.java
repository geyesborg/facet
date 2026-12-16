package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1773 Component B: the seats that open a render pass on the frame command buffer must
 * guarantee {@code endPass} even when a statement between beginPass and the close throws,
 * so the {@link VulkanCommandBufferState} tracker can never be stranded in RENDER_PASS
 * (the frame-boundary {@code end()} then throws "command buffer is RENDER_PASS, expected
 * RECORDING" - the Component B signature). The live seats are device-bound, so the wiring
 * is pinned structurally (the R125 form) and the state-machine half is executed directly.
 * This is a source-shape contract test in the AGENTS.md sense: the try/finally shape of
 * these seats IS the contract, because the failure it prevents needs a live Vulkan device
 * and a throwing native call to reproduce at runtime.
 */
class EndPassGuaranteeContractTest {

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
        // Normalise line endings: a Windows checkout may carry CRLF, and the
        // shape needles below are written with LF.
        return Files.readString(SOURCE_ROOT.resolve(relative)).replace("\r\n", "\n");
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void terrainSeatsRunBeginTerrainStatisticsInsideTheGuardedTry() throws IOException {
        String adapter = read("org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        // Both terrain seats (inline facet$lane1DrawLayer and deferred facet$replayLane1Pass):
        // the statistics begin is an assignment inside the try, not a statement before it.
        assertEquals(2, occurrences(adapter,
                "statsQuery = this.frameCoordinator.beginTerrainStatistics(statsPass);"));
        assertEquals(0, occurrences(adapter,
                "int statsQuery = this.frameCoordinator.beginTerrainStatistics(statsPass);"));
    }

    @Test
    void terrainSeatsGuaranteeEndPassIndependentlyOfEndRendering() throws IOException {
        String adapter = read("org/soutalab/facet/vulkan/VulkanBackendAdapter.java");
        // In each seat's finally, endPass sits in the finally of the native endRendering call,
        // so a native-side throw cannot skip it.
        assertEquals(2, occurrences(adapter, "} finally {\n                                this.frameCoordinator.commandState.endPass();")
                + occurrences(adapter, "} finally {\n                            this.frameCoordinator.commandState.endPass();"));
    }

    @Test
    void immediateOnlyPassIsWrappedInAnEndPassFinally() throws IOException {
        String recorder = read("org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("boolean immediatePassCloseDelegated = false;"));
        assertTrue(recorder.contains("immediatePassCloseDelegated = true;"));
        assertTrue(recorder.contains(
                "if (!immediatePassCloseDelegated && this.frame.commandState.inRenderPass()) {"));
    }

    @Test
    void offloadReopenSeatsCloseThePassOnFailure() throws IOException {
        String recorder = read("org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        assertTrue(recorder.contains("private void facet$closePassAfterFailedReopen("));
        assertEquals(1, occurrences(recorder, "facet$closePassAfterFailedReopen(this.frame.commandBuffer);"));
        assertEquals(1, occurrences(recorder, "facet$closePassAfterFailedReopen(next);"));
    }

    @Test
    void injectedThrowBetweenBeginAndEndLeavesTheTrackerRecording() {
        VulkanCommandBufferState state = new VulkanCommandBufferState(202);
        state.begin();
        state.beginPass(7);
        // The guarded form every fixed seat now uses: endPass in a finally.
        assertThrows(RuntimeException.class, () -> {
            try {
                throw new RuntimeException("injected failure between beginPass and endPass");
            } finally {
                state.endPass();
            }
        });
        assertEquals(VulkanCommandBufferState.State.RECORDING, state.state());
        state.end();
        assertEquals(VulkanCommandBufferState.State.EXECUTABLE, state.state());
    }
}
