package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Contracts for the #1822 next21 seats: the trusted-array colour-list build
 * behind {@link ActiveRenderTargets#immutableColorList} as used by
 * {@code VulkanDirectGlSink}'s {@code ActiveRenderTargets} constructions -
 * {@code routedTargets} here (device-free, a pure function of record values),
 * and by the same shape in {@code resumeMain}, the framebuffer factory and
 * {@code refreshStaleExternalAttachments}, which need a live device and are
 * covered by the shared factory contract in {@code Pack1822Next20ContractTest}.
 *
 * <p>The no-double-copy property is judged by identity through the record's
 * own defensive copy: {@code List.copyOf} returns an already-immutable list
 * unchanged, so a built list that survives {@code List.copyOf} as the same
 * instance proves the record constructor did not allocate a second backing
 * array for it.
 */
class Pack1822Next21ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, format, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    @Test
    void routedTargetsMapsRoutingInOrderWithDiscardSentinel() {
        var a = view(101L, 37, ActiveRenderTargets.LoadOp.LOAD);
        var b = view(102L, 44, ActiveRenderTargets.LoadOp.CLEAR);
        var depth = view(900L, 126, ActiveRenderTargets.LoadOp.CLEAR);
        var points = new ActiveRenderTargets(List.of(a, b), depth, 1920, 1080);

        var out = VulkanDirectGlSink.routedTargets(points, new int[]{1, -1, 0});

        assertEquals(3, out.colorAttachments().size());
        assertSame(b, out.colorAttachments().get(0));
        // The discard slot is the NO_ATTACHMENT sentinel: null handle,
        // undefined format, LOAD/STORE.
        var discard = out.colorAttachments().get(1);
        assertEquals(0L, discard.imageViewHandle());
        assertEquals(0, discard.format());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, discard.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, discard.storeOp());
        assertSame(a, out.colorAttachments().get(2));
        assertSame(depth, out.depthAttachment());
        assertEquals(1920, out.width());
        assertEquals(1080, out.height());
        // The record kept the built list as-is: no second backing array.
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
        assertThrows(UnsupportedOperationException.class,
                () -> out.colorAttachments().add(a));
    }

    @Test
    void routedTargetsEmptyRoutingYieldsTheEmptyImmutableList() {
        var points = new ActiveRenderTargets(
                List.of(view(101L, 37, ActiveRenderTargets.LoadOp.LOAD)), null, 640, 480);
        var out = VulkanDirectGlSink.routedTargets(points, new int[0]);
        assertEquals(List.of(), out.colorAttachments());
        assertSame(out.colorAttachments(), List.copyOf(out.colorAttachments()));
    }

    @Test
    void routedTargetsLeavesTheInputUntouched() {
        var a = view(101L, 37, ActiveRenderTargets.LoadOp.LOAD);
        var b = view(102L, 37, ActiveRenderTargets.LoadOp.CLEAR);
        var points = new ActiveRenderTargets(List.of(a, b), null, 1920, 1080);
        VulkanDirectGlSink.routedTargets(points, new int[]{1, 0});
        assertEquals(List.of(a, b), points.colorAttachments());
        assertSame(points.colorAttachments(), List.copyOf(points.colorAttachments()));
    }
}
