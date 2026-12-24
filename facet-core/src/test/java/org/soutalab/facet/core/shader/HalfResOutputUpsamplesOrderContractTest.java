package org.soutalab.facet.core.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.PackExecutionPlan.HalfResPassPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.UpsampleMode;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * HalfResPassPlan keeps the planner's output order: HalfResCompositePlanner
 * builds outputUpsamples in pass output order and FACET_HALFRES_PLAN prints
 * the map, but the compact constructor's Map.copyOf discarded that order, so
 * the printed outputs came out in per-run order instead.
 */
class HalfResOutputUpsamplesOrderContractTest {

    private static HalfResPassPlan plan(Map<String, UpsampleMode> upsamples) {
        return new HalfResPassPlan(HalfResPassPlan.DEFAULT_SCALE, upsamples, false, 2,
                "tier2-composite-volumetric-shadow");
    }

    @Test
    void builtOrderAndValuesSurviveTheCopy() {
        Map<String, UpsampleMode> upsamples = new LinkedHashMap<>();
        upsamples.put("colortex4", UpsampleMode.DEPTH_BILATERAL);
        upsamples.put("colortex0", UpsampleMode.DEPTH_COLOR_GUIDED);
        upsamples.put("colortex1", UpsampleMode.BILINEAR);

        HalfResPassPlan plan = plan(upsamples);

        assertEquals(List.of("colortex4", "colortex0", "colortex1"),
                new ArrayList<>(plan.outputUpsamples().keySet()));
        assertEquals(UpsampleMode.DEPTH_COLOR_GUIDED, plan.outputUpsamples().get("colortex0"));
        assertEquals(UpsampleMode.BILINEAR, plan.outputUpsamples().get("colortex1"));
        // The form FACET_HALFRES_PLAN prints after out=.
        assertEquals("{colortex4=DEPTH_BILATERAL, colortex0=DEPTH_COLOR_GUIDED,"
                + " colortex1=BILINEAR}", plan.outputUpsamples().toString());
    }

    @Test
    void sourceMutationDoesNotReachThePlanAndAccessorWritesAreRefused() {
        Map<String, UpsampleMode> upsamples = new LinkedHashMap<>();
        upsamples.put("colortex0", UpsampleMode.DEPTH_COLOR_GUIDED);
        upsamples.put("colortex4", UpsampleMode.DEPTH_BILATERAL);
        HalfResPassPlan plan = plan(upsamples);

        upsamples.clear();
        upsamples.put("colortex9", UpsampleMode.BILINEAR);

        assertEquals(List.of("colortex0", "colortex4"),
                new ArrayList<>(plan.outputUpsamples().keySet()));
        assertThrows(UnsupportedOperationException.class,
                () -> plan.outputUpsamples().put("colortex9", UpsampleMode.BILINEAR));
        assertThrows(UnsupportedOperationException.class,
                () -> plan.outputUpsamples().remove("colortex0"));
        assertThrows(UnsupportedOperationException.class,
                () -> plan.outputUpsamples().clear());
    }

    @Test
    void nullMapKeyAndValueStayRefusedAndEmptyStaysEmpty() {
        assertThrows(NullPointerException.class, () -> plan(null));
        Map<String, UpsampleMode> nullKey = new LinkedHashMap<>();
        nullKey.put(null, UpsampleMode.BILINEAR);
        assertThrows(NullPointerException.class, () -> plan(nullKey));
        Map<String, UpsampleMode> nullValue = new LinkedHashMap<>();
        nullValue.put("colortex0", null);
        assertThrows(NullPointerException.class, () -> plan(nullValue));
        assertEquals(Map.of(), plan(Map.of()).outputUpsamples());
    }

    @Test
    void randomTablesKeepOrderValuesAndRefuseWrites() {
        Random random = new Random(20261224L);
        UpsampleMode[] modes = UpsampleMode.values();
        for (int trial = 0; trial < 2000; trial++) {
            int size = random.nextInt(9);
            Map<String, UpsampleMode> upsamples = new LinkedHashMap<>();
            while (upsamples.size() < size) {
                upsamples.put("colortex" + random.nextInt(16),
                        modes[random.nextInt(modes.length)]);
            }
            HalfResPassPlan plan = plan(upsamples);
            assertEquals(new ArrayList<>(upsamples.keySet()),
                    new ArrayList<>(plan.outputUpsamples().keySet()));
            assertEquals(upsamples, plan.outputUpsamples());
            assertThrows(UnsupportedOperationException.class,
                    () -> plan.outputUpsamples().put("colortex99", UpsampleMode.BILINEAR));
        }
    }
}
