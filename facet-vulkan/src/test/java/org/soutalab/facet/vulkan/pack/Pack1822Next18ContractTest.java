package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Contracts for the #1822 next18 seats in {@link PackAttachments}: the
 * value-keyed {@link PackAttachments.TargetsTransformMemo} behind the pure
 * shadow-stage transforms {@link PackAttachments#deriveLoadVariant} and
 * {@link PackAttachments#discardUnusedColorAttachments}. All device-free:
 * both transforms are pure functions of record values, so the tests build
 * {@link ActiveRenderTargets} values directly and judge by instance
 * identity and by the rewritten load/store ops.
 */
class Pack1822Next18ContractTest {

    private static ActiveRenderTargets.RenderTargetView view(
            long handle, int format, ActiveRenderTargets.LoadOp loadOp,
            ActiveRenderTargets.StoreOp storeOp) {
        return new ActiveRenderTargets.RenderTargetView(handle, format, loadOp, storeOp);
    }

    private static ActiveRenderTargets shadowTargets(long colorHandle, long depthHandle) {
        return new ActiveRenderTargets(
                List.of(view(colorHandle, 37, ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE)),
                view(depthHandle, 126, ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE),
                1024, 1024);
    }

    @Test
    void loadVariantServesSameInstanceForValueEqualInput() {
        var first = PackAttachments.deriveLoadVariant(shadowTargets(111L, 999L));
        // A freshly built but value-equal input (the per-frame shape) still hits.
        var second = PackAttachments.deriveLoadVariant(shadowTargets(111L, 999L));
        assertSame(first, second);
        assertEquals(ActiveRenderTargets.LoadOp.LOAD,
                first.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.LOAD, first.depthAttachment().loadOp());
        assertEquals(111L, first.colorAttachments().get(0).imageViewHandle());
        assertEquals(ActiveRenderTargets.StoreOp.STORE,
                first.colorAttachments().get(0).storeOp());
        assertEquals(1024, first.width());
        assertEquals(1024, first.height());
    }

    @Test
    void loadVariantRebuildsOnAnyComponentChange() {
        var first = PackAttachments.deriveLoadVariant(shadowTargets(211L, 888L));

        var otherColor = PackAttachments.deriveLoadVariant(shadowTargets(212L, 888L));
        assertNotSame(first, otherColor);
        assertEquals(212L, otherColor.colorAttachments().get(0).imageViewHandle());
        // The rebuilt entry is the one now cached for that input.
        assertSame(otherColor, PackAttachments.deriveLoadVariant(shadowTargets(212L, 888L)));

        var otherDepth = PackAttachments.deriveLoadVariant(shadowTargets(212L, 889L));
        assertNotSame(otherColor, otherDepth);
        assertEquals(889L, otherDepth.depthAttachment().imageViewHandle());
    }

    @Test
    void loadVariantReturnsInputWhenEveryViewAlreadyLoads() {
        var allLoad = new ActiveRenderTargets(
                List.of(view(311L, 37, ActiveRenderTargets.LoadOp.LOAD,
                        ActiveRenderTargets.StoreOp.STORE)),
                view(777L, 126, ActiveRenderTargets.LoadOp.LOAD,
                        ActiveRenderTargets.StoreOp.STORE),
                640, 640);
        assertSame(allLoad, PackAttachments.deriveLoadVariant(allLoad));
    }

    @Test
    void discardUnusedRewritesOnlyDeadTargetsAndMemoizes() {
        var targets = new ActiveRenderTargets(
                List.of(
                        view(411L, 37, ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE),
                        view(412L, 37, ActiveRenderTargets.LoadOp.LOAD,
                                ActiveRenderTargets.StoreOp.STORE)),
                view(900L, 126, ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE),
                1024, 1024);
        List<String> outputs = List.of("colortex0", "colortex1", "depthtex0");
        Set<String> dead = Set.of("colortex0");

        var first = PackAttachments.discardUnusedColorAttachments(targets, outputs, dead);
        var deadView = first.colorAttachments().get(0);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE, deadView.loadOp());
        assertEquals(ActiveRenderTargets.StoreOp.DONT_CARE, deadView.storeOp());
        assertEquals(411L, deadView.imageViewHandle());
        // The live target's view is passed through untouched, depth untouched.
        assertSame(targets.colorAttachments().get(1), first.colorAttachments().get(1));
        assertSame(targets.depthAttachment(), first.depthAttachment());

        // A value-equal rebuild of every argument hits the memo.
        var rebuilt = new ActiveRenderTargets(
                List.of(
                        view(411L, 37, ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE),
                        view(412L, 37, ActiveRenderTargets.LoadOp.LOAD,
                                ActiveRenderTargets.StoreOp.STORE)),
                view(900L, 126, ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE),
                1024, 1024);
        assertSame(first, PackAttachments.discardUnusedColorAttachments(
                rebuilt, List.of("colortex0", "colortex1", "depthtex0"), Set.of("colortex0")));
    }

    @Test
    void discardUnusedMemoSeparatesDeadSetsAndSurvivesAlternation() {
        var targets = new ActiveRenderTargets(
                List.of(
                        view(511L, 37, ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE),
                        view(512L, 37, ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE)),
                null, 512, 512);
        List<String> outputs = List.of("colortex0", "colortex1");

        var deadFirst = PackAttachments.discardUnusedColorAttachments(
                targets, outputs, Set.of("colortex0"));
        var deadSecond = PackAttachments.discardUnusedColorAttachments(
                targets, outputs, Set.of("colortex1"));
        assertNotSame(deadFirst, deadSecond);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                deadFirst.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                deadFirst.colorAttachments().get(1).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                deadSecond.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                deadSecond.colorAttachments().get(1).loadOp());

        // The shadow stage alternates clear/load inputs within one stage;
        // both entries stay cached (capacity 4) instead of thrashing.
        assertSame(deadFirst, PackAttachments.discardUnusedColorAttachments(
                targets, outputs, Set.of("colortex0")));
        assertSame(deadSecond, PackAttachments.discardUnusedColorAttachments(
                targets, outputs, Set.of("colortex1")));
    }

    @Test
    void discardUnusedReturnsInputWhenNothingToRewrite() {
        var targets = shadowTargets(611L, 901L);
        assertSame(targets, PackAttachments.discardUnusedColorAttachments(
                targets, List.of("colortex0", "depthtex0"), Set.of()));
        // Dead name present but the view is already fully DONT_CARE.
        var alreadyDead = new ActiveRenderTargets(
                List.of(view(612L, 37, ActiveRenderTargets.LoadOp.DONT_CARE,
                        ActiveRenderTargets.StoreOp.DONT_CARE)),
                null, 256, 256);
        assertSame(alreadyDead, PackAttachments.discardUnusedColorAttachments(
                alreadyDead, List.of("colortex0"), Set.of("colortex0")));
    }
}
