package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_D32_SFLOAT;

class FrameTargetLifetimeTest {
    @Test
    void resizingGuardsTheRecordingAndSettlesBeforeReleasingTheViews() throws IOException {
        String source = Lane2DynamicRenderingContractTest.readSource("CopyReadSide.java");
        int start = source.indexOf("boolean ensureFrameTarget(int width, int height)");
        int openGuard = source.indexOf("funnel.facet$recordingOpen()", start);
        int settle = source.indexOf("!funnel.facet$settleGpuForReadSide(\"frame target recreation\")", openGuard);
        int release = source.indexOf("funnel.frameTarget.delete()", settle);
        int invalidate = source.indexOf("funnel.targetRegistry.noteFrameTargetReplaced()", release);
        assertTrue(start >= 0 && openGuard > start && settle > openGuard && release > settle && invalidate > release);
        assertTrue(source.substring(settle, release).contains("return false;"));
    }

    @Test
    void aWindowRejectsMissingColorOrDepthViews() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            var missingColor = stack.longs(11, 0);
            var liveColor = stack.longs(11);
            assertThrows(IllegalStateException.class, () -> Lane2ImmediateRecorder.facet$windowRenderingInfo(
                    stack, missingColor, 12, VK_FORMAT_D32_SFLOAT, 256, 256, true));
            assertThrows(IllegalStateException.class, () -> Lane2ImmediateRecorder.facet$windowRenderingInfo(
                    stack, liveColor, 0, VK_FORMAT_D32_SFLOAT, 256, 256, false));
        }
    }

    @Test
    void creationAndRetirementHaveDifferentPairGenerations() {
        long created = GllessFrameTarget.facet$nextPairGeneration(0L);
        assertEquals(1L, created);
        assertEquals(2L, GllessFrameTarget.facet$nextPairGeneration(created));
    }
}
