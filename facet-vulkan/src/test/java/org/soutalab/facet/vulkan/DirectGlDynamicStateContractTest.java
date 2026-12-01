package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkRect2D;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ExtendedFixedState;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.state.RenderStateKey;

import static org.junit.jupiter.api.Assertions.*;

class DirectGlDynamicStateContractTest {

    @Test
    void scissorRespectsEnableAndExplicitEmptyBoxes() {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkRect2D rect = VkRect2D.calloc(stack);
            assertScissor(rect, state(true, false, -2, 7, 40, 30), 0, 7, 38, 30);
            assertScissor(rect, state(false, false, -2, 7, 40, 30), 0, 0, 80, 60);
            assertScissor(rect, state(true, false, 0, 0, -1, -1), 0, 0, 80, 60);
            assertScissor(rect, state(true, false, 2, 7, 40, 0), 2, 7, 40, 0);
            assertScissor(rect, state(true, false, 2, 7, Integer.MAX_VALUE, 90), 2, 7, 78, 53);
        }
    }

    @Test
    void polygonOffsetFillAppliesOnlyToFilledPolygons() {
        var enabled = state(false, true, 0, 0, -1, -1);
        var disabled = state(false, false, 0, 0, -1, -1);
        var fill = RenderStateKey.builder().polygonMode(RenderStateKey.POLYGON_FILL).build();
        var line = RenderStateKey.builder().polygonMode(RenderStateKey.POLYGON_LINE).build();
        assertNotEquals(enabled.hash(), disabled.hash(), "even zero bias values need distinct enable states");
        assertTrue(VulkanDirectGlSink.useFillDepthBias(enabled, fill, PrimitiveTopology.TRIANGLES));
        assertFalse(VulkanDirectGlSink.useFillDepthBias(disabled, fill, PrimitiveTopology.TRIANGLES));
        assertFalse(VulkanDirectGlSink.useFillDepthBias(enabled, line, PrimitiveTopology.TRIANGLES));
        assertFalse(VulkanDirectGlSink.useFillDepthBias(enabled, fill, PrimitiveTopology.LINES));
    }

    @Test
    void bothSettleOutcomesPassTheDrawSnapshotToTheSharedDynamicStateWriter() throws IOException {
        String source = sinkSource();
        String held = source.substring(source.indexOf("FrameCoordinator.holdEntryAny("),
                source.indexOf("if (held)"));
        assertTrue(source.contains("ExtendedFixedState drawState = this.extendedState;"));
        assertTrue(source.contains("pipelineFor(state, drawState,"));
        assertEquals(2, held.lines().filter(line -> line.contains("vertices, indices, draw, drawState);")).count());
        assertTrue(source.contains("applyDynamicState(cmd, stack, main, drawState);"));
        assertTrue(source.contains("applyDynamicState(cmd, stack, targets, drawState);"));
        String dynamic = source.substring(source.indexOf("private static void applyDynamicState("),
                source.indexOf("// -- pipeline cache"));
        assertFalse(dynamic.contains("extendedState"));
    }

    @Test
    void directGlUsesStaticUnitLineWidth() throws IOException {
        String source = sinkSource();
        assertTrue(source.contains(".lineWidth(1.0f)"));
        assertFalse(source.contains("VK_DYNAMIC_STATE_LINE_WIDTH"));
        assertFalse(source.contains("vkCmdSetLineWidth("));
    }

    private static ExtendedFixedState state(boolean scissor, boolean bias, int x, int y, int width, int height) {
        return ExtendedFixedState.of(1, 0, 1, 0, 0, 0, 0, 0, 0, 0,
                1, 3, 7, 0, -1, -1, 0, 0, 0, 7, 0, -1, -1, 0, 0, 0, true, bias, 0, 0,
                0, 0, 80, 60, scissor, x, y, width, height, 3.0f, 0.0f, 1.0f);
    }

    private static void assertScissor(VkRect2D rect, ExtendedFixedState state,
                                      int x, int y, int width, int height) {
        VulkanDirectGlSink.writeDrawScissor(rect, state, 80, 60);
        assertEquals(x, rect.offset().x());
        assertEquals(y, rect.offset().y());
        assertEquals(width, rect.extent().width());
        assertEquals(height, rect.extent().height());
    }

    private static String sinkSource() throws IOException {
        Path path = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java");
        return Files.readString(Files.exists(path) ? path : Path.of("..").resolve(path));
    }
}
