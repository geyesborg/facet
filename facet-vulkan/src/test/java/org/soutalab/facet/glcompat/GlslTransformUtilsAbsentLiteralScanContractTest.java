package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * The pre-parse renames in {@link GlslTransformUtils} scanned the whole shader
 * with a regex per legacy texture name even when the name never appeared, and
 * {@code replaceTexture} copied the whole source through a builder even with
 * no {@code texture} literal in it. The guards that skip those scans must be
 * exact: each rename pattern is its needle between ASCII word boundaries,
 * which is what {@code containsWholeWord} checks, so a longer name that merely
 * contains a needle stays untouched while a needle beside a non-ASCII letter
 * (a boundary for the ASCII pattern) still renames.
 */
class GlslTransformUtilsAbsentLiteralScanContractTest {

    @Test
    void absentLegacyNamesReturnTheSourceUntouched() {
        String source = "void main() { gl_FragColor = vec4(1.0); }";
        assertSame(source, GlslTransformUtils.renameParseBreakingTextureFunctions(source));
        assertSame(source, GlslTransformUtils.replaceTexture(source));
    }

    @Test
    void everyLegacyNameStillRenamesToTexture() {
        String source = "texture1D(a) textureCube(b) texture2DRect(c)"
                + " texture1DArray(d) texture2DArray(e) textureCubeArray(f)";
        assertEquals("texture(a) texture(b) texture(c) texture(d) texture(e) texture(f)",
                GlslTransformUtils.renameParseBreakingTextureFunctions(source));
    }

    @Test
    void longerNamesContainingANeedleStayUntouched() {
        String source = "textureCubeLod(a) texture1DArrayLod(b) mytexture1D(c) texture1D_x(d)";
        assertEquals(source, GlslTransformUtils.renameParseBreakingTextureFunctions(source));
    }

    @Test
    void needleBesideANonAsciiLetterStillRenames() {
        // Java's \b is ASCII by default, so the accented letter is a boundary
        // on both sides and the guard must not rule the rename out.
        assertEquals("étexture textureé",
                GlslTransformUtils.renameParseBreakingTextureFunctions("étexture1D texture1Dé"));
    }

    @Test
    void textureCallStaysAndTextureVariableRenames() {
        assertEquals("vec4 c = texture(s, uv); float glsm_renamed_texture = 1.0;",
                GlslTransformUtils.replaceTexture(
                        "vec4 c = texture(s, uv); float texture = 1.0;"));
        assertEquals("texture2D(s, uv);",
                GlslTransformUtils.replaceTexture("texture2D(s, uv);"));
    }
}
