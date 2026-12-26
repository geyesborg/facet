package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A {@code ProgramSpec} carries an already-resolved alpha discard threshold:
 * a program default or the pack's alpha-test override, whose reference
 * {@code AlphaTest} already refuses when non-finite. A NaN or infinite
 * threshold can therefore only arrive by direct construction, and it must be
 * refused by name where the spec freezes instead of carrying a discard
 * comparison no fragment alpha can answer consistently. Finite thresholds
 * stay unclamped, as the override contract pins.
 */
class NonTerrainProgramSpecAlphaThresholdContractTest {

    private static NonTerrainProgramCatalog.ProgramSpec spec(float alphaDiscardThreshold) {
        int[] module = {SpirvModuleBundle.SPIRV_MAGIC};
        return new NonTerrainProgramCatalog.ProgramSpec(
                "gbuffers_entities",
                SpirvModuleBundle.of(module, module),
                AttachmentFormatKey.of(new int[] {44}, 0, 0),
                BlendStateSpec.opaque(1),
                alphaDiscardThreshold,
                DescriptorBindingPlan.empty(),
                true,
                false,
                DepthCompareOp.LESS,
                0);
    }

    @Test
    void nanThresholdRefusesByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> spec(Float.NaN));
        assertTrue(e.getMessage().contains("gbuffers_entities"), e.getMessage());
        assertTrue(e.getMessage().contains("alphaDiscardThreshold"), e.getMessage());
    }

    @Test
    void infiniteThresholdsRefuseByName() {
        for (float threshold : new float[] {Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> spec(threshold));
            assertTrue(e.getMessage().contains("alphaDiscardThreshold"), e.getMessage());
        }
    }

    @Test
    void finiteThresholdsStayUnclamped() {
        for (float threshold : new float[] {0.0f, 0.0001f, 0.1f, 0.5f, 2.0f}) {
            assertEquals(threshold, spec(threshold).alphaDiscardThreshold());
        }
    }
}
