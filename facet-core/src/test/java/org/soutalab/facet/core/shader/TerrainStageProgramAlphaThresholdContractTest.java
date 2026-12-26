package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A terrain program's alpha threshold is resolved before the record exists
 * (pass default or the pack's alpha-test override, whose reference AlphaTest
 * already refuses when non-finite), so a NaN or infinite threshold reaching
 * this record is a construction error and must be refused by name instead of
 * freezing a discard comparison no fragment alpha can answer consistently.
 * Finite values stay unclamped, as the override contract pins.
 */
class TerrainStageProgramAlphaThresholdContractTest {

    private static TerrainStageProgram program(float alphaDiscardThreshold) {
        SpirvModuleBundle bundle = SpirvModuleBundle.of(
                new int[]{SpirvModuleBundle.SPIRV_MAGIC},
                new int[]{SpirvModuleBundle.SPIRV_MAGIC});
        return new TerrainStageProgram(
                TerrainPassKind.MAIN_CUTOUT, bundle,
                AttachmentFormatKey.of(new int[]{37}, 0, 0), BlendStateSpec.opaque(1),
                alphaDiscardThreshold, true, true, DescriptorBindingPlan.empty());
    }

    @Test
    void nanThresholdIsRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> program(Float.NaN));
        assertTrue(e.getMessage().contains("alphaDiscardThreshold"), e.getMessage());
    }

    @Test
    void infiniteThresholdsAreRefusedByName() {
        for (float threshold : new float[]{Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> program(threshold));
            assertTrue(e.getMessage().contains("alphaDiscardThreshold"), e.getMessage());
        }
    }

    @Test
    void finiteThresholdsStayUnclamped() {
        assertEquals(0.0f, program(0.0f).alphaDiscardThreshold());
        assertEquals(0.1f, program(0.1f).alphaDiscardThreshold());
        assertEquals(0.5f, program(0.5f).alphaDiscardThreshold());
        assertEquals(2.0f, program(2.0f).alphaDiscardThreshold());
    }
}
