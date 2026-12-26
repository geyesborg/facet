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
 * A {@code ProgramSpec}'s blend spec carries one entry per colour
 * attachment of its {@code targetFormats}, and pipeline creation reads
 * entry i for colour attachment i. Construction therefore refuses a spec
 * covering fewer or more attachments than the formats declare — the same
 * desync {@code TerrainStageProgram} already refuses — instead of filing
 * it for the pipeline factory to trip over.
 */
class NonTerrainProgramSpecBlendCoverageContractTest {

    private static NonTerrainProgramCatalog.ProgramSpec spec(int colorFormats, int blendAttachments) {
        int[] module = {SpirvModuleBundle.SPIRV_MAGIC};
        int[] formats = new int[colorFormats];
        java.util.Arrays.fill(formats, 44);
        return new NonTerrainProgramCatalog.ProgramSpec(
                "gbuffers_entities",
                SpirvModuleBundle.of(module, module),
                AttachmentFormatKey.of(formats, 0, 0),
                BlendStateSpec.opaque(blendAttachments),
                0.0f,
                DescriptorBindingPlan.empty(),
                true,
                false,
                DepthCompareOp.LESS,
                0);
    }

    @Test
    void blendSpecCoveringFewerAttachmentsThanFormatsRefuses() {
        assertThrows(IllegalArgumentException.class, () -> spec(2, 1));
    }

    @Test
    void blendSpecCoveringMoreAttachmentsThanFormatsRefuses() {
        assertThrows(IllegalArgumentException.class, () -> spec(1, 2));
    }

    @Test
    void agreeingCountsConstruct() {
        assertEquals(2, spec(2, 2).blendSpec().attachmentCount());
        assertEquals(1, spec(1, 1).targetFormats().colorAttachmentCount());
    }
}
