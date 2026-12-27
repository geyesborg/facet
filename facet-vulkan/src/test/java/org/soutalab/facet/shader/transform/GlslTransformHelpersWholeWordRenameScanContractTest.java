package org.soutalab.facet.shader.transform;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Both renames in {@code GlslTransformHelpers} scan in place instead of
 * guard scans plus a regex find plus a replaceAll rescan. The ruling is
 * unchanged: a bare {@code texture} variable (not a call, not a member,
 * not part of a longer identifier) becomes {@code iris_texture_var}, and
 * a whole-token reserved word gains the {@code facet_resv_} prefix at
 * GLSL 130+. No match returns the source itself.
 */
class GlslTransformHelpersWholeWordRenameScanContractTest {

    @Test
    void bareTextureRenamedAtEveryBoundary() {
        assertEquals("iris_texture_var", GlslTransformHelpers.replaceTexture("texture"));
        assertEquals("iris_texture_var.r + iris_texture_var",
                GlslTransformHelpers.replaceTexture("texture.r + texture"));
        assertEquals("(iris_texture_var,iris_texture_var)",
                GlslTransformHelpers.replaceTexture("(texture,texture)"));
        // A non-ASCII letter is not an ASCII word char, so the old
        // word boundary still falls beside it.
        assertEquals("éiris_texture_var iris_texture_varé",
                GlslTransformHelpers.replaceTexture("étexture textureé"));
    }

    @Test
    void textureCallMemberAndLongerIdentifierUntouched() {
        String calls = "texture(tex) texture (tex) texture\t(tex) texture\n(tex)"
                + " texture\r(tex) texture\f(tex) texture\u000B(tex)";
        assertSame(calls, GlslTransformHelpers.replaceTexture(calls));
        String other = "a.texture .texture mytexture texture2 _texture texture_ 9texture texture9";
        assertSame(other, GlslTransformHelpers.replaceTexture(other));
        // Only regex whitespace may sit before the call paren.
        assertEquals("iris_texture_var\u00A0(tex)",
                GlslTransformHelpers.replaceTexture("texture\u00A0(tex)"));
    }

    @Test
    void textureNullAndAbsentUnchanged() {
        assertNull(GlslTransformHelpers.replaceTexture(null));
        assertSame("", GlslTransformHelpers.replaceTexture(""));
        String plain = "void main() { gl_FragColor = vec4(1.0); }";
        assertSame(plain, GlslTransformHelpers.replaceTexture(plain));
    }

    @Test
    void everyReservedWordRenamedAsWholeToken() {
        assertEquals("facet_resv_sample facet_resv_subroutine facet_resv_common"
                        + " facet_resv_partition facet_resv_active facet_resv_filter"
                        + " facet_resv_resource facet_resv_patch",
                GlslTransformHelpers.renameReservedWords(
                        "sample subroutine common partition active filter resource patch", 330));
        assertEquals("(facet_resv_patch,facet_resv_sample)",
                GlslTransformHelpers.renameReservedWords("(patch,sample)", 130));
        assertEquals("éfacet_resv_sample facet_resv_sampleé",
                GlslTransformHelpers.renameReservedWords("ésample sampleé", 330));
    }

    @Test
    void reservedNearMissesAndGatesUnchanged() {
        String longer = "samples commonly myfilter patch2 _sample sample_ 9sample Sample PATCH";
        assertSame(longer, GlslTransformHelpers.renameReservedWords(longer, 330));
        assertNull(GlslTransformHelpers.renameReservedWords(null, 330));
        String present = "float sample;";
        assertSame(present, GlslTransformHelpers.renameReservedWords(present, 129));
        assertSame("", GlslTransformHelpers.renameReservedWords("", 330));
    }
}
