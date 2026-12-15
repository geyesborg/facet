package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.hooks.GLSMConfig;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;

/** Rejects fragments that make no visible contribution to a depth capture. */
public final class CoverageDiscard {
    public static final int OFF = 0;
    private static final int ALPHA = 1;
    private static final int RGB = 2;
    private static final int RGB_ALPHA = 3;
    private static final int ALWAYS = 4;

    public static final String GLSL = """
        uniform int u_CoverMode;

        void coverageTest(vec4 color) {
            if (u_CoverMode == %d) return;
            float rgb = max(color.r, max(color.g, color.b));
            float coverage = color.a;
            if (u_CoverMode == %d) coverage = rgb;
            if (u_CoverMode == %d) coverage = rgb * color.a;
            if (u_CoverMode == %d) coverage = 0.0;
            if (coverage < 0.004) discard;
        }
        """.formatted(OFF, RGB, RGB_ALPHA, ALWAYS);

    private CoverageDiscard() {}

    public static boolean active() {
        return GLSMConfig.depthPeel() || DepthEcho.discardsCoverage();
    }

    public static int drawMode() {
        return GLSMConfig.depthPeel() || DepthEcho.replaying() ? mode() : OFF;
    }

    public static int mode() {
        if (!GLSMBlend.getBlendMode().isEnabled()) return OFF;
        final var blend = GLSMBlend.getBlendState();
        // An indexed blend-func/equation write leaves the cache not describing every
        // buffer (buffer 0 included), so classifying from it could discard fragments
        // that do contribute. Stay off until an unindexed set makes the cache uniform.
        if (blend.isFuncUnknown() || blend.isEquationUnknown()) return OFF;
        // Only FUNC_ADD has a coverage reading: MIN/MAX ignore the factors and the
        // subtract equations can change the destination however small the source is.
        if (blend.getEquationRgb() != GL14.GL_FUNC_ADD) return OFF;
        final int src = blend.getSrcRgb();
        final int dst = blend.getDstRgb();
        // ZERO/ONE leaves the destination untouched, so nothing ever contributes.
        if (src == GL11.GL_ZERO && dst == GL11.GL_ONE) return ALWAYS;
        final boolean srcVanishesWithAlpha = src == GL11.GL_SRC_ALPHA || src == GL11.GL_SRC_ALPHA_SATURATE;
        // Replace (dst ZERO) and additive (dst ONE) coverage is the source term itself:
        // ONE/ZERO must not take the ALPHA discard, a bright low-alpha fragment replaces.
        if (dst == GL11.GL_ZERO || dst == GL11.GL_ONE) return srcVanishesWithAlpha ? RGB_ALPHA : RGB;
        // The ALPHA discard is only safe when both terms vanish as alpha does, i.e.
        // the normal SRC_ALPHA / ONE_MINUS_SRC_ALPHA shape; anything else stays off.
        if (dst == GL11.GL_ONE_MINUS_SRC_ALPHA && srcVanishesWithAlpha) return ALPHA;
        return OFF;
    }
}
