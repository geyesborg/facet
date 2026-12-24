package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.BarrierSpec;
import org.soutalab.facet.core.shader.PackExecutionPlan.OrderedPass;
import org.soutalab.facet.core.shader.PackExecutionPlan.RenderTargetSpec;

/**
 * {@code Result.deadOutputsByPass} is built in pass order (a LinkedHashMap
 * filled as the optimizer walks the pass list, copied into another
 * LinkedHashMap in the record constructor) and the compiler's load log
 * prints the map whole. Storing it with {@code Map.copyOf} discarded that
 * order -- its iteration order is unspecified and varies between runs -- so
 * the same pack's dead outputs listed in a different order on every load.
 * The stored map must iterate in the order it was built in, with the same
 * contents, snapshot and unmodifiability {@code Map.copyOf} gave.
 */
class PackPlanDeadOutputsOrderContractTest {

    private static RenderTargetSpec target(String name) {
        return new RenderTargetSpec(name, RenderTargetSpec.Kind.COLOR_TEXTURE, 0, 1.0f,
                false, new float[4]);
    }

    @Test
    void deadOutputsIterateInPassOrder() {
        // Twelve composite passes in reverse name order, each writing the
        // live colortex0 plus one clearing target nothing later reads,
        // writes or flips, so every pass earns exactly one dead output.
        List<RenderTargetSpec> targets = new ArrayList<>();
        targets.add(target("colortex0"));
        List<OrderedPass> passes = new ArrayList<>();
        List<String> expectedOrder = new ArrayList<>();
        for (int i = 12; i >= 1; i--) {
            targets.add(target("colortex" + i));
            List<String> outputs = List.of("colortex0", "colortex" + i);
            passes.add(new OrderedPass.CompositePass("composite" + i, null,
                    List.of("colortex0"), outputs, BarrierSpec.NONE, outputs,
                    PackExecutionPlan.PassViewport.FULL));
            expectedOrder.add("composite" + i);
        }
        passes.add(new OrderedPass.FinalPass("final", null,
                List.of("colortex0"), BarrierSpec.NONE));

        PackPlanOptimizer.Result result = PackPlanOptimizer.optimize(targets, passes);

        assertEquals(expectedOrder, List.copyOf(result.deadOutputsByPass().keySet()),
                "dead outputs must list in pass order, not per-run Map.copyOf order");
        for (int i = 12; i >= 1; i--) {
            assertEquals(List.of("colortex" + i),
                    result.deadOutputsByPass().get("composite" + i));
        }
        assertThrows(UnsupportedOperationException.class,
                () -> result.deadOutputsByPass().put("composite99", List.of("colortex0")));
    }

    @Test
    void resultConstructorKeepsGivenOrderAndSnapshot() {
        Map<String, List<String>> dead = new LinkedHashMap<>();
        List<String> expectedOrder = new ArrayList<>();
        for (int i = 12; i >= 1; i--) {
            dead.put("composite" + i, new ArrayList<>(List.of("colortex" + i)));
            expectedOrder.add("composite" + i);
        }

        PackPlanOptimizer.Result result = new PackPlanOptimizer.Result(
                List.of(), List.of(), Map.of(), List.of(), List.of(), List.of(), dead);

        // Mutating the source map and its lists after construction must not
        // reach the stored snapshot.
        dead.put("composite99", List.of("colortex0"));
        dead.get("composite12").add("colortex0");
        dead.remove("composite1");

        assertEquals(expectedOrder, List.copyOf(result.deadOutputsByPass().keySet()));
        assertEquals(List.of("colortex12"), result.deadOutputsByPass().get("composite12"));
        assertEquals(List.of("colortex1"), result.deadOutputsByPass().get("composite1"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.deadOutputsByPass().remove("composite12"));
        assertThrows(UnsupportedOperationException.class,
                () -> result.deadOutputsByPass().get("composite12").add("colortex0"));
    }

    @Test
    void nullKeyStillRefusedAndEmptyStaysEmpty() {
        Map<String, List<String>> withNullKey = new LinkedHashMap<>();
        withNullKey.put(null, List.of("colortex1"));
        assertThrows(NullPointerException.class, () -> new PackPlanOptimizer.Result(
                List.of(), List.of(), Map.of(), List.of(), List.of(), List.of(), withNullKey));

        PackPlanOptimizer.Result empty = new PackPlanOptimizer.Result(
                List.of(), List.of(), Map.of(), List.of(), List.of(), List.of(), Map.of());
        assertTrue(empty.deadOutputsByPass().isEmpty());
        assertThrows(UnsupportedOperationException.class,
                () -> empty.deadOutputsByPass().put("composite1", List.of("colortex1")));
    }
}
