package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The {@link PackAttachments.TargetsTransformMemo} behind
 * {@link PackAttachments#discardUnusedColorAttachments} retained the
 * caller's output-target list and dead-target set live as its entry
 * key. Mutating either table after the store moved the key with it,
 * so the next lookup carrying those same (mutated) tables matched by
 * identity and was served the result computed for the values they
 * held at store time - the stale result the memo contract rules
 * out. The entry now freezes both key tables at store time; the
 * steady-state lookup still copies nothing, and null output names
 * (read as non-colour slots) survive the copy.
 */
class PackAttachmentsMemoFrozenKeyTablesContractTest {

    private static ActiveRenderTargets twoColors(long first, long second) {
        return new ActiveRenderTargets(
                List.of(
                        new ActiveRenderTargets.RenderTargetView(first, 37,
                                ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE),
                        new ActiveRenderTargets.RenderTargetView(second, 37,
                                ActiveRenderTargets.LoadOp.CLEAR,
                                ActiveRenderTargets.StoreOp.STORE)),
                null, 512, 512);
    }

    @Test
    void mutatingDeadSetAfterStoreDoesNotServeStaleResult() {
        var targets = twoColors(711L, 712L);
        List<String> outputs = new ArrayList<>(List.of("colortex0", "colortex1"));
        Set<String> dead = new LinkedHashSet<>(Set.of("colortex0"));

        var first = PackAttachments.discardUnusedColorAttachments(targets, outputs, dead);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                first.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                first.colorAttachments().get(1).loadOp());

        // The caller rewrites its own dead set in place; the memo key
        // must stay the values the first result was computed for.
        dead.clear();
        dead.add("colortex1");
        var second = PackAttachments.discardUnusedColorAttachments(targets, outputs, dead);
        assertNotSame(first, second);
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                second.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                second.colorAttachments().get(1).loadOp());
    }

    @Test
    void mutatingOutputListAfterStoreDoesNotServeStaleResult() {
        var targets = twoColors(721L, 722L);
        List<String> outputs = new ArrayList<>(List.of("colortex0", "colortex1"));
        Set<String> dead = Set.of("colortex0");

        var first = PackAttachments.discardUnusedColorAttachments(targets, outputs, dead);
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                first.colorAttachments().get(0).loadOp());

        // Swapping the caller's list moves which view the dead name
        // maps to; the stored key must not move with it.
        outputs.set(0, "colortex1");
        outputs.set(1, "colortex0");
        var second = PackAttachments.discardUnusedColorAttachments(targets, outputs, dead);
        assertNotSame(first, second);
        assertEquals(ActiveRenderTargets.LoadOp.CLEAR,
                second.colorAttachments().get(0).loadOp());
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                second.colorAttachments().get(1).loadOp());
    }

    @Test
    void valueEqualRebuildStillHitsMemoAndNullOutputNameSurvives() {
        var targets = new ActiveRenderTargets(
                List.of(new ActiveRenderTargets.RenderTargetView(731L, 37,
                        ActiveRenderTargets.LoadOp.CLEAR,
                        ActiveRenderTargets.StoreOp.STORE)),
                null, 256, 256);
        List<String> outputs = new ArrayList<>();
        outputs.add(null);
        outputs.add("colortex0");

        var first = PackAttachments.discardUnusedColorAttachments(
                targets, outputs, Set.of("colortex0"));
        assertEquals(ActiveRenderTargets.LoadOp.DONT_CARE,
                first.colorAttachments().get(0).loadOp());

        List<String> rebuiltOutputs = new ArrayList<>();
        rebuiltOutputs.add(null);
        rebuiltOutputs.add("colortex0");
        assertSame(first, PackAttachments.discardUnusedColorAttachments(
                targets, rebuiltOutputs, Set.of("colortex0")));
    }
}
