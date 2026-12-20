package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The CEM {@code smooth(id, value[, upSec[, downSec]])} dt has a defined
 * ceiling: a pause or lag spike - one render frame seconds long - advances the
 * smoothed value by the capped step instead of snapping to the target. This is
 * the same 0.5 s ceiling the frame-state feeder already applies to its
 * pack-facing smoothing dt; a normal frame under the cap is untouched, the
 * first sample still initialises to the raw target, and a non-positive dt
 * still changes nothing.
 */
class CemSmoothDtCapContractTest {

    private static final float EPS = 1e-5f;

    private static CemProgram smoothProgram() {
        String jem = """
                {
                  "models": [
                    {
                      "part": "head",
                      "id": "s",
                      "animations": [
                        { "this.tx": "smooth(7, limb_swing, 1, 1)" }
                      ]
                    }
                  ]
                }
                """;
        return CemModelParser.parse("sm_dt", jem);
    }

    private static CemRenderContext ctx(float limbSwing, double nowSeconds) {
        return CemRenderContext.builder().limbSwing(limbSwing).nowSeconds(nowSeconds).build();
    }

    @Test
    void smoothAdvancesByCappedStepOnHugeDt() {
        CemProgram program = smoothProgram();
        CemState state = program.createState();
        int idx = program.findPartIndexById("s");

        program.updateAll(state, ctx(0.0f, 0.0));
        assertEquals(0.0f, state.get(idx, CemVariableType.TX), EPS);

        // A 600 s gap (pause / hitch) in one frame: dt clamps to the 0.5 s
        // cap, so alpha = 0.5 / (0.5 + 1) = 1/3 instead of ~1.
        program.updateAll(state, ctx(10.0f, 600.0));
        assertEquals(10.0f / 3.0f, state.get(idx, CemVariableType.TX), EPS,
                "a 600 s gap must advance the smooth by the 0.5 s cap, not snap to the target");
        assertTrue(state.get(idx, CemVariableType.TX) < 10.0f,
                "value must still be en route after a huge dt");
    }

    @Test
    void smoothDtAtAndBelowCapUnchanged() {
        CemProgram program = smoothProgram();
        CemState state = program.createState();
        int idx = program.findPartIndexById("s");

        program.updateAll(state, ctx(0.0f, 0.0));

        // dt = 0.5 lands exactly on the cap: alpha = 0.5 / 1.5 = 1/3.
        program.updateAll(state, ctx(9.0f, 0.5));
        assertEquals(3.0f, state.get(idx, CemVariableType.TX), EPS,
                "a dt exactly at the cap keeps the uncapped fade fraction");

        // dt = 0.25 under the cap: alpha = 0.25 / 1.25 = 0.2, on the
        // remaining 6.0 gap -> +1.2.
        program.updateAll(state, ctx(9.0f, 0.75));
        assertEquals(4.2f, state.get(idx, CemVariableType.TX), EPS,
                "a normal sub-cap dt keeps the uncapped fade fraction");
    }

    @Test
    void smoothFirstSampleAndNonPositiveDtUnchanged() {
        CemProgram program = smoothProgram();
        CemState state = program.createState();
        int idx = program.findPartIndexById("s");

        // First sample initialises to the raw target regardless of clock.
        program.updateAll(state, ctx(5.0f, 42.0));
        assertEquals(5.0f, state.get(idx, CemVariableType.TX), EPS);

        // A non-positive dt still changes nothing.
        program.updateAll(state, ctx(9.0f, 42.0));
        assertEquals(5.0f, state.get(idx, CemVariableType.TX), EPS);
        program.updateAll(state, ctx(9.0f, 41.0));
        assertEquals(5.0f, state.get(idx, CemVariableType.TX), EPS);
    }
}
