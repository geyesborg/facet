package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * {@code replaceTexture} copied the whole shader through a builder even
 * when every match was a {@code texture(} call kept as written, or no
 * match renamed at all. The output is now built lazily at the first bare
 * {@code texture} word that actually renames, so a source with nothing to
 * rename is returned untouched and a rename produces exactly the text the
 * builder copy produced.
 */
class GlslTransformUtilsReplaceTextureLazyBuilderContractTest {

    @Test
    void textureCallsOnlyReturnTheSourceUntouched() {
        String source = "vec4 c = texture(s, uv) + texture (t, uv) + texture\n(u, uv);";
        assertSame(source, GlslTransformUtils.replaceTexture(source));
    }

    @Test
    void longerNamesContainingTextureReturnTheSourceUntouched() {
        String source = "texture2D(s, uv); mytexture = 1.0; texture_x = 2.0;";
        assertSame(source, GlslTransformUtils.replaceTexture(source));
    }

    @Test
    void bareTextureWordStillRenamesAroundCalls() {
        assertEquals("vec4 c = texture(s, uv); float glsm_renamed_texture = 1.0;",
                GlslTransformUtils.replaceTexture(
                        "vec4 c = texture(s, uv); float texture = 1.0;"));
    }

    @Test
    void bareTextureWordsAtBothEndsRename() {
        assertEquals("glsm_renamed_texture + texture(s, uv) + glsm_renamed_texture",
                GlslTransformUtils.replaceTexture("texture + texture(s, uv) + texture"));
    }

    @Test
    void emptyAndLiteralFreeSourcesReturnUntouched() {
        assertSame("", GlslTransformUtils.replaceTexture(""));
        String source = "void main() { gl_FragColor = vec4(1.0); }";
        assertSame(source, GlslTransformUtils.replaceTexture(source));
    }
}
