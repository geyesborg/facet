/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.HalfResPassPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.UpsampleMode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link HalfResCompositePlanner.Analysis} is the planner's readout: the
 * plans decide which passes run at half resolution and the rejections say
 * why the rest did not. Both tables must answer as built - the planner's
 * working result map must not stay live in the record (the legacy
 * {@code analyze()} entry point returns {@code plans()} directly), and a
 * holder must not be able to rewrite either table through the accessor.
 * Plan order is pass order, so the freeze preserves it instead of
 * collapsing the map into hash order.
 */
class HalfResAnalysisFrozenTablesContractTest {

    private static HalfResPassPlan plan(String target) {
        return new HalfResPassPlan(0.5f, Map.of(target, UpsampleMode.BILINEAR),
                false, 1, "contract");
    }

    @Test
    void producerMutationAfterConstructionMovesNeitherTable() {
        Map<String, HalfResPassPlan> plans = new LinkedHashMap<>();
        plans.put("ssao", plan("colortex5"));
        plans.put("bloom", plan("colortex6"));
        List<HalfResCompositePlanner.Rejection> rejections = new ArrayList<>();
        rejections.add(new HalfResCompositePlanner.Rejection("mainlight", "writes-colortex0"));

        HalfResCompositePlanner.Analysis analysis =
                new HalfResCompositePlanner.Analysis(plans, rejections);

        plans.remove("ssao");
        plans.put("bloom", plan("colortex7"));
        plans.put("late", plan("colortex8"));
        rejections.clear();

        assertEquals(List.of("ssao", "bloom"), List.copyOf(analysis.plans().keySet()),
                "plans keep the passes they were built with, in pass order");
        assertEquals(Map.of("colortex6", UpsampleMode.BILINEAR),
                analysis.plans().get("bloom").outputUpsamples(),
                "a producer replacing a plan does not move the installed one");
        assertEquals(
                List.of(new HalfResCompositePlanner.Rejection("mainlight", "writes-colortex0")),
                analysis.rejections());
    }

    @Test
    void accessorTablesRefuseMutation() {
        Map<String, HalfResPassPlan> plans = new LinkedHashMap<>();
        plans.put("ssao", plan("colortex5"));
        HalfResCompositePlanner.Analysis analysis = new HalfResCompositePlanner.Analysis(
                plans,
                new ArrayList<>(List.of(
                        new HalfResCompositePlanner.Rejection("mainlight", "writes-colortex0"))));

        assertThrows(UnsupportedOperationException.class,
                () -> analysis.plans().put("late", plan("colortex8")));
        assertThrows(UnsupportedOperationException.class,
                () -> analysis.plans().remove("ssao"));
        assertThrows(UnsupportedOperationException.class, () -> analysis.plans().clear());
        assertThrows(UnsupportedOperationException.class,
                () -> analysis.rejections().add(
                        new HalfResCompositePlanner.Rejection("late", "reason")));
        assertEquals(List.of("ssao"), List.copyOf(analysis.plans().keySet()));
        assertEquals(1, analysis.rejections().size());
    }

    @Test
    void emptyAnalysisStaysEmptyAndEqual() {
        Map<String, HalfResPassPlan> plans = new LinkedHashMap<>();
        List<HalfResCompositePlanner.Rejection> rejections = new ArrayList<>();
        HalfResCompositePlanner.Analysis analysis =
                new HalfResCompositePlanner.Analysis(plans, rejections);

        plans.put("late", plan("colortex8"));
        rejections.add(new HalfResCompositePlanner.Rejection("late", "reason"));

        assertTrue(analysis.plans().isEmpty());
        assertTrue(analysis.rejections().isEmpty());
        assertEquals(Map.of(), analysis.plans(),
                "the frozen plans still equal a plain map with the same entries");
    }
}
