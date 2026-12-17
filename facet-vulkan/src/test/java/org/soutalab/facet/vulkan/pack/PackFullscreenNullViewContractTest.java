package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1822: {@link PackFrameExecutor#optimizeFullscreenColorTargets} used
 * to allocate a fresh {@code RenderTargetView(0L, 0, DONT_CARE, DONT_CARE)}
 * for every colour slot it nulled (dead outputs and statically unwritten,
 * unflipped outputs), on every fullscreen pass. That value is a pure
 * constant - it is exactly {@link PackAttachments#NULL_COLOR_VIEW}, the
 * shared instance the attachment builder already emits for skipped slots -
 * so both nulling branches now return the shared instance. These tests run
 * the production static method device-free and pin instance identity (not
 * just value equality) for nulled slots, across slots and across calls,
 * plus the unchanged behaviour of the opaque-overwrite branch that shares
 * the method.
 */
class PackFullscreenNullViewContractTest {

    private static ActiveRenderTargets.RenderTargetView view(long handle,
            ActiveRenderTargets.LoadOp loadOp) {
        return new ActiveRenderTargets.RenderTargetView(
                handle, 37, loadOp, ActiveRenderTargets.StoreOp.STORE);
    }

    private static ActiveRenderTargets targets(ActiveRenderTargets.RenderTargetView... colors) {
        return new ActiveRenderTargets(List.of(colors), null, 1920, 1080);
    }

    @Test
    void deadOutputSlotIsTheSharedNullViewInstance() {
        ActiveRenderTargets in = targets(
                view(101L, ActiveRenderTargets.LoadOp.LOAD),
                view(102L, ActiveRenderTargets.LoadOp.CLEAR));
        ActiveRenderTargets out = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0", "colortex1"), List.of(), null,
                false, false, -1, List.of("colortex1"));
        assertSame(PackAttachments.NULL_COLOR_VIEW, out.colorAttachments().get(1));
        assertEquals(101L, out.colorAttachments().get(0).imageViewHandle());
    }

    @Test
    void unwrittenUnflippedSlotIsTheSharedNullViewInstance() {
        ActiveRenderTargets in = targets(
                view(101L, ActiveRenderTargets.LoadOp.LOAD),
                view(102L, ActiveRenderTargets.LoadOp.LOAD));
        // Fragment output mask writes location 0 only; slot 1 is unwritten.
        ActiveRenderTargets out = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0", "colortex1"), List.of(), null,
                false, false, 0b01, List.of());
        assertSame(PackAttachments.NULL_COLOR_VIEW, out.colorAttachments().get(1));
    }

    @Test
    void nulledSlotsShareOneInstanceAcrossSlotsAndCalls() {
        ActiveRenderTargets in = targets(
                view(101L, ActiveRenderTargets.LoadOp.CLEAR),
                view(102L, ActiveRenderTargets.LoadOp.CLEAR));
        List<String> outputs = List.of("colortex0", "colortex1");
        List<String> dead = List.of("colortex0", "colortex1");
        ActiveRenderTargets first = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, outputs, List.of(), null, false, false, -1, dead);
        ActiveRenderTargets second = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, outputs, List.of(), null, false, false, -1, dead);
        assertSame(first.colorAttachments().get(0), first.colorAttachments().get(1));
        assertSame(first.colorAttachments().get(0), second.colorAttachments().get(0));
        assertEquals(new ActiveRenderTargets.RenderTargetView(
                        0L, 0, ActiveRenderTargets.LoadOp.DONT_CARE,
                        ActiveRenderTargets.StoreOp.DONT_CARE),
                first.colorAttachments().get(0));
    }

    @Test
    void opaqueOverwriteBranchBehaviourIsUnchangedWithNullBlendSpec() {
        ActiveRenderTargets in = targets(view(101L, ActiveRenderTargets.LoadOp.CLEAR));
        ActiveRenderTargets out = PackFrameExecutor.optimizeFullscreenColorTargets(
                in, List.of("colortex0"), List.of(), null,
                true, false, -1, List.of());
        ActiveRenderTargets.RenderTargetView v = out.colorAttachments().get(0);
        assertEquals(101L, v.imageViewHandle());
        assertEquals(37, v.format());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, v.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.STORE, v.storeOp());
    }
}
