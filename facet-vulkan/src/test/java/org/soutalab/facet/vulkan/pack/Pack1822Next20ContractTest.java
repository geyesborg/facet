package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contracts for the #1822 next20 seats: the trusted-array colour-list build
 * behind {@link ActiveRenderTargets#immutableColorList}, used by
 * {@code PackAttachments.activeTargets} / {@code halfResActiveTargets} and by
 * both fullscreen optimizers in {@link PackFrameExecutor}. All device-free:
 * the factory and both optimizers are pure functions of record values.
 *
 * <p>The no-double-copy property is judged by identity through the record's
 * own defensive copy: {@code List.copyOf} returns an already-immutable list
 * unchanged, so a built list that survives {@code List.copyOf} as the same
 * instance proves the record constructor did not allocate a second backing
 * array for it.
 */
class Pack1822Next20ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, format, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    @Test
    void exactSizeListIsKeptAsIsByTheRecordCopy() {
        var a = view(101L, 37, ActiveRenderTargets.LoadOp.LOAD);
        var b = view(102L, 37, ActiveRenderTargets.LoadOp.CLEAR);
        List<ActiveRenderTargets.RenderTargetView> list =
                ActiveRenderTargets.immutableColorList(
                        new ActiveRenderTargets.RenderTargetView[]{a, b}, 2);
        assertEquals(List.of(a, b), list);
        assertSame(list, List.copyOf(list));
        assertThrows(UnsupportedOperationException.class, () -> list.add(a));
    }

    @Test
    void trimmedListKeepsOnlyTheFilledPrefix() {
        var a = view(201L, 37, ActiveRenderTargets.LoadOp.LOAD);
        var b = view(202L, 44, ActiveRenderTargets.LoadOp.CLEAR);
        List<ActiveRenderTargets.RenderTargetView> list =
                ActiveRenderTargets.immutableColorList(
                        new ActiveRenderTargets.RenderTargetView[]{a, b, null, null}, 2);
        assertEquals(List.of(a, b), list);
        assertSame(list, List.copyOf(list));
    }

    @Test
    void emptyAndRejectedShapes() {
        assertEquals(List.of(), ActiveRenderTargets.immutableColorList(
                new ActiveRenderTargets.RenderTargetView[3], 0));
        assertThrows(NullPointerException.class, () ->
                ActiveRenderTargets.immutableColorList(
                        new ActiveRenderTargets.RenderTargetView[]{null}, 1));
        assertThrows(IllegalArgumentException.class, () ->
                ActiveRenderTargets.immutableColorList(
                        new ActiveRenderTargets.RenderTargetView[1], 2));
        assertThrows(IllegalArgumentException.class, () ->
                ActiveRenderTargets.immutableColorList(
                        new ActiveRenderTargets.RenderTargetView[1], -1));
    }

    @Test
    void fullscreenOptimizerResultUsesTheTrustedList() {
        var in = new ActiveRenderTargets(List.of(
                view(101L, 37, ActiveRenderTargets.LoadOp.LOAD),
                view(102L, 37, ActiveRenderTargets.LoadOp.CLEAR)),
                null, 1920, 1080);
        var out = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0", "colortex1"), List.of(), null,
                false, false, -1, List.of("colortex1"));
        assertSame(PackAttachments.NULL_COLOR_VIEW, out.colorAttachments().get(1));
        assertEquals(101L, out.colorAttachments().get(0).imageViewHandle());
        // The record kept the optimizer's list as-is: no second backing array.
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
        // The input targets are untouched by the rewrite.
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                in.colorAttachments().get(1).loadOp());
    }

    @Test
    void swapchainOptimizerResultUsesTheTrustedList() {
        var color = new ActiveRenderTargets.RenderTargetView(
                777L, 37, ActiveRenderTargets.LoadOp.LOAD,
                ActiveRenderTargets.StoreOp.STORE);
        var swapchain = new ActiveRenderTargets(List.of(color), null, 1920, 1080);
        var out = PackFrameExecutor.optimizeSwapchainColorTargets(
                swapchain, null, true, false, null);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                out.colorAttachments().get(0).loadOp());
        assertEquals(777L, out.colorAttachments().get(0).imageViewHandle());
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                swapchain.colorAttachments().get(0).loadOp());
    }

    @Test
    void noRewriteStillReturnsTheInputInstance() {
        var in = new ActiveRenderTargets(List.of(
                view(101L, 37, ActiveRenderTargets.LoadOp.DONT_CARE)),
                null, 1920, 1080);
        assertSame(in, PackFrameExecutor.optimizeSwapchainColorTargets(
                in, null, true, false, null));
    }
}
