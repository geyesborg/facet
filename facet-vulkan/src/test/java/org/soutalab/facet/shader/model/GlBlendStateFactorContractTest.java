package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.shader.BlendFactor;

/**
 * A blend state stores GL blend-factor ids: the directive parsers
 * resolve factor names through {@link BlendModeFunction} and drop
 * unknown ones, and the built-in program defaults are GL constants.
 * An int outside that set used to freeze in the record and then
 * silently convert to {@link BlendFactor#ONE}, so the state blended
 * as ONE while naming something else. Construction now refuses it,
 * naming the field; every known factor stays legal in every slot.
 */
class GlBlendStateFactorContractTest {

    @Test
    void unknownFactorIdRefusesNamingTheField() {
        IllegalArgumentException src = assertThrows(IllegalArgumentException.class,
                () -> new GlBlendState(2, GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_ZERO));
        assertTrue(src.getMessage().contains("srcRgb"), src.getMessage());

        IllegalArgumentException dstAlpha = assertThrows(IllegalArgumentException.class,
                () -> new GlBlendState(GL11.GL_ONE, GL11.GL_ZERO, GL11.GL_ONE, -1));
        assertTrue(dstAlpha.getMessage().contains("dstAlpha"), dstAlpha.getMessage());
    }

    @Test
    void everyKnownFactorStaysLegalAndConvertsToItself() {
        for (BlendModeFunction fn : BlendModeFunction.values()) {
            GlBlendState state = new GlBlendState(fn.getGlId(), fn.getGlId(),
                    fn.getGlId(), fn.getGlId());
            assertEquals(fn.toBlendFactor(), state.toAttachmentBlendSpec().srcColorFactor(),
                    fn.name());
            assertEquals(fn.toBlendFactor(), state.toAttachmentBlendSpec().dstAlphaFactor(),
                    fn.name());
        }
        // The raw 1/0 spelling existing tests use is GL_ONE/GL_ZERO.
        assertEquals(BlendFactor.ONE,
                new GlBlendState(1, 0, 1, 0).toAttachmentBlendSpec().srcColorFactor());
    }
}
