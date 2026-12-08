package org.soutalab.facet.shader.shaderpack.loading;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendFactor;
import org.soutalab.facet.core.shader.BlendOp;
import org.soutalab.facet.shader.model.BlendModeOverride;
import org.soutalab.facet.shader.model.GlBlendState;

/**
 * The damaged-block blend contract (q-facet-v040-0722): vanilla
 * {@code RenderGlobal.preRenderDamagedBlocks} draws the crack overlay under
 * {@code glBlendFunc(DST_COLOR, SRC_COLOR)} - the multiply blend that lets
 * the destroy-stage sprite's white ground pass through while its dark
 * cracks darken the block. A pack such as BSL declares no blend for
 * {@code gbuffers_damagedblock}, so the program id's built-in default is the
 * only seat that state can land in; without it the pipeline fell back to
 * opaque and the block being broken painted solid white.
 */
class DamagedBlockBlendContractTest {

    @Test
    void damagedBlockCarriesVanillaMultiplyBlendAsBuiltInDefault() {
        BlendModeOverride override = ProgramId.DamagedBlock.getBlendModeOverride();
        assertNotNull(override, "DamagedBlock must carry a built-in blend default");
        GlBlendState state = override.getBlendMode();
        assertNotNull(state);
        // glBlendFunc(DST_COLOR, SRC_COLOR) for colour; the alpha factors are
        // ONE/ZERO so the overlay writes the sprite's own alpha instead of
        // multiplying the destination alpha by it (q-facet-v040-0745).
        assertEquals(GL11.GL_DST_COLOR, state.getSrcRgb());
        assertEquals(GL11.GL_SRC_COLOR, state.getDstRgb());
        assertEquals(GL11.GL_ONE, state.getSrcAlpha());
        assertEquals(GL11.GL_ZERO, state.getDstAlpha());
    }

    @Test
    void damagedBlockCarriesVanillaAlphaTestAsBuiltInDefault() {
        // preRenderDamagedBlocks also sets alphaFunc(GREATER, 0.1F); without a
        // built-in the catalog bake resolved the historical GREATER 0.0 form.
        org.soutalab.facet.shader.model.AlphaTestOverride alphaOverride =
                ProgramId.DamagedBlock.getDefaultAlphaTestOverride();
        assertNotNull(alphaOverride, "DamagedBlock must carry a built-in alpha-test default");
        assertNotNull(alphaOverride.getAlphaTest());
        assertEquals(org.soutalab.facet.shader.model.AlphaTestFunction.GREATER,
                alphaOverride.getAlphaTest().getFunction());
        assertEquals(0.1f, alphaOverride.getAlphaTest().getReference(), 1e-6f);
    }

    @Test
    void builtInDefaultResolvesToEnabledMultiplyAttachmentBlend() {
        AttachmentBlendSpec spec = ProgramId.DamagedBlock.getBlendModeOverride()
                .toAttachmentBlendSpec();
        assertTrue(spec.blendEnabled(), "the overlay must blend, not paint opaque");
        assertEquals(BlendFactor.DST_COLOR, spec.srcColorFactor());
        assertEquals(BlendFactor.SRC_COLOR, spec.dstColorFactor());
        assertEquals(BlendOp.ADD, spec.colorOp());
        assertEquals(BlendFactor.ONE, spec.srcAlphaFactor());
        assertEquals(BlendFactor.ZERO, spec.dstAlphaFactor());
        assertEquals(BlendOp.ADD, spec.alphaOp());
    }
}
