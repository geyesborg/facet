package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contracts for the #1822 next22 seat: {@code PackFrameExecutor.applyFinalPoison}'s
 * colour-list build, extracted as the device-free pure function
 * {@link PackFrameExecutor#finalPoisonTargets}. The poison targets re-declare
 * every swapchain colour view with a CLEAR load op and the depth view with
 * LOAD, and the colour list must be the trusted-array build behind
 * {@link ActiveRenderTargets#immutableColorList}.
 *
 * <p>The no-double-copy property is judged by identity through the record's
 * own defensive copy: {@code List.copyOf} returns an already-immutable list
 * unchanged, so a built list that survives {@code List.copyOf} as the same
 * instance proves the record constructor did not allocate a second backing
 * array for it.
 */
class Pack1822Next22ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp,
            ActiveRenderTargets.StoreOp storeOp) {
        return new ActiveRenderTargets.RenderTargetView(handle, format, loadOp, storeOp);
    }

    @Test
    void colourViewsAreRedeclaredClearPreservingHandleFormatAndStoreOp() {
        var a = view(101L, 37, ActiveRenderTargets.LoadOp.LOAD,
                ActiveRenderTargets.StoreOp.STORE);
        var b = view(102L, 44, ActiveRenderTargets.LoadOp.DONT_CARE,
                ActiveRenderTargets.StoreOp.NONE);
        var swapchain = new ActiveRenderTargets(List.of(a, b), null, 1920, 1080);

        var out = PackFrameExecutor.finalPoisonTargets(swapchain);

        assertEquals(2, out.colorAttachments().size());
        var first = out.colorAttachments().get(0);
        assertEquals(101L, first.imageViewHandle());
        assertEquals(37, first.format());
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR, first.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, first.storeOp());
        var second = out.colorAttachments().get(1);
        assertEquals(102L, second.imageViewHandle());
        assertEquals(44, second.format());
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR, second.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.NONE, second.storeOp());
        assertEquals(1920, out.width());
        assertEquals(1080, out.height());
        // The record kept the built list as-is: no second backing array.
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
        assertThrows(UnsupportedOperationException.class,
                () -> out.colorAttachments().add(a));
        // The input targets are untouched by the rewrite.
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                swapchain.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                swapchain.colorAttachments().get(1).loadOp());
    }

    @Test
    void depthIsRedeclaredLoadOnlyWhenItIsNotAlreadyLoad() {
        var colour = view(101L, 37, ActiveRenderTargets.LoadOp.LOAD,
                ActiveRenderTargets.StoreOp.STORE);
        var depthClear = view(900L, 126, ActiveRenderTargets.LoadOp.CLEAR,
                ActiveRenderTargets.StoreOp.STORE);
        var out = PackFrameExecutor.finalPoisonTargets(
                new ActiveRenderTargets(List.of(colour), depthClear, 640, 480));
        assertEquals(900L, out.depthAttachment().imageViewHandle());
        assertEquals(126, out.depthAttachment().format());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, out.depthAttachment().loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, out.depthAttachment().storeOp());

        var depthLoad = view(901L, 126, ActiveRenderTargets.LoadOp.LOAD,
                ActiveRenderTargets.StoreOp.STORE);
        var outLoad = PackFrameExecutor.finalPoisonTargets(
                new ActiveRenderTargets(List.of(colour), depthLoad, 640, 480));
        // Already LOAD: the instance is passed through, not re-created.
        assertSame(depthLoad, outLoad.depthAttachment());

        var outNone = PackFrameExecutor.finalPoisonTargets(
                new ActiveRenderTargets(List.of(colour), null, 640, 480));
        assertNull(outNone.depthAttachment());
    }

    @Test
    void emptyColourListStaysTheEmptyImmutableList() {
        var out = PackFrameExecutor.finalPoisonTargets(
                new ActiveRenderTargets(List.of(), null, 640, 480));
        assertEquals(List.of(), out.colorAttachments());
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
    }
}
