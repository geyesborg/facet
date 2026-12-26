/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.model;

import org.lwjgl.opengl.GL11;
import org.soutalab.facet.core.shader.AttachmentBlendSpec;
import org.soutalab.facet.core.shader.BlendOp;

/**
 * Pure value representation of a pack's GL blend state, convertible directly to Facet's
 * {@link AttachmentBlendSpec}.
 */
public record GlBlendState(int srcRgb, int dstRgb, int srcAlpha, int dstAlpha) {

    public GlBlendState {
        // Every producer stores a BlendModeFunction GL id (the blend
        // directive parsers resolve names through it and drop unknown
        // factors; the built-in ProgramId defaults are GL constants).
        // An int outside that set would freeze here and then silently
        // convert to BlendFactor.ONE in toAttachmentBlendSpec, so the
        // state would blend as ONE while naming something else.
        requireFactor("srcRgb", srcRgb);
        requireFactor("dstRgb", dstRgb);
        requireFactor("srcAlpha", srcAlpha);
        requireFactor("dstAlpha", dstAlpha);
    }

    private static void requireFactor(String field, int glId) {
        switch (glId) {
            case GL11.GL_ZERO, GL11.GL_ONE, GL11.GL_SRC_COLOR, GL11.GL_ONE_MINUS_SRC_COLOR,
                    GL11.GL_DST_COLOR, GL11.GL_ONE_MINUS_DST_COLOR, GL11.GL_SRC_ALPHA,
                    GL11.GL_ONE_MINUS_SRC_ALPHA, GL11.GL_DST_ALPHA,
                    GL11.GL_ONE_MINUS_DST_ALPHA, GL11.GL_SRC_ALPHA_SATURATE -> {
            }
            default -> throw new IllegalArgumentException(
                    field + " must be a GL blend factor id: " + glId);
        }
    }

    public int getSrcRgb() { return srcRgb; }
    public int getDstRgb() { return dstRgb; }
    public int getSrcAlpha() { return srcAlpha; }
    public int getDstAlpha() { return dstAlpha; }

    public AttachmentBlendSpec toAttachmentBlendSpec() {
        return new AttachmentBlendSpec(
                true,
                BlendModeFunction.toBlendFactor(srcRgb),
                BlendModeFunction.toBlendFactor(dstRgb),
                BlendOp.ADD,
                BlendModeFunction.toBlendFactor(srcAlpha),
                BlendModeFunction.toBlendFactor(dstAlpha),
                BlendOp.ADD,
                AttachmentBlendSpec.WRITE_RGBA
        );
    }
}
