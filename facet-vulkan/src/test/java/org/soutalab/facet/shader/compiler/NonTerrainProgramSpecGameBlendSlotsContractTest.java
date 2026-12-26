package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DepthCompareOp;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A {@code ProgramSpec}'s {@code gameBlendSlots} is a bit set over the
 * colour attachments its {@code targetFormats} declare, and
 * {@code BlendStateSpec.underGameState} only reads bits below the
 * attachment count. Construction therefore refuses a mask naming an
 * attachment the program does not have — silently inert at draw time yet
 * still splitting spec equality — instead of freezing the desync.
 */
class NonTerrainProgramSpecGameBlendSlotsContractTest {

    private static NonTerrainProgramCatalog.ProgramSpec spec(int colorFormats, int gameBlendSlots) {
        int[] module = {SpirvModuleBundle.SPIRV_MAGIC};
        int[] formats = new int[colorFormats];
        java.util.Arrays.fill(formats, 44);
        return new NonTerrainProgramCatalog.ProgramSpec(
                "gbuffers_entities",
                SpirvModuleBundle.of(module, module),
                AttachmentFormatKey.of(formats, 0, 0),
                BlendStateSpec.opaque(colorFormats),
                0.0f,
                DescriptorBindingPlan.empty(),
                true,
                false,
                DepthCompareOp.LESS,
                gameBlendSlots);
    }

    @Test
    void bitBeyondTheAttachmentCountRefuses() {
        assertThrows(IllegalArgumentException.class, () -> spec(2, 0b100));
        assertThrows(IllegalArgumentException.class, () -> spec(1, 0b10));
    }

    @Test
    void negativeMaskRefuses() {
        assertThrows(IllegalArgumentException.class, () -> spec(2, -1));
        assertThrows(IllegalArgumentException.class, () -> spec(2, Integer.MIN_VALUE));
    }

    @Test
    void agreeingMasksConstruct() {
        assertEquals(0, spec(2, 0).gameBlendSlots());
        assertEquals(0b01, spec(2, 0b01).gameBlendSlots());
        assertEquals(0b11, spec(2, 0b11).gameBlendSlots());
    }
}
