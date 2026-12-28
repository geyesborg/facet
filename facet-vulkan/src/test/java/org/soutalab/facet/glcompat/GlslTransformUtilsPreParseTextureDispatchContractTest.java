package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The pre-parse texture renames in {@link GlslTransformUtils} ran one
 * whole-source scan per legacy name, six scans of every shader, even though
 * all six names share the {@code texture} prefix. One candidate pass over
 * that prefix now dispatches on the character after it. The ruling is
 * exactly the six whole-word scans': each name between ASCII word
 * boundaries renames to {@code texture}, longer names that merely start
 * with a needle stay untouched, and a source with no whole-word occurrence
 * is returned untouched.
 */
class GlslTransformUtilsPreParseTextureDispatchContractTest {

    @Test
    void everyLegacyNameRenamesInOnePass() {
        assertEquals("texture(a) texture(b) texture(c) texture(d) texture(e) texture(f)",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "texture1D(a) textureCube(b) texture2DRect(c)"
                                + " texture1DArray(d) texture2DArray(e) textureCubeArray(f)"));
        // Reverse order too, so a longer name is never read as its
        // shorter prefix plus a glued suffix, whichever comes first.
        assertEquals("texture texture texture texture texture texture",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "textureCubeArray texture2DArray texture1DArray"
                                + " texture2DRect textureCube texture1D"));
    }

    @Test
    void absentAndLongerNamesReturnTheSourceUntouched() {
        String absent = "void main() { gl_FragColor = texture2D(s, uv) + texture(t, uv); }";
        assertSame(absent, GlslTransformUtils.renameParseBreakingTextureFunctions(absent));
        String longer = "textureCubeLod(a) texture1DArrayLod(b) texture2DRectProj(c)"
                + " textureCubeArrayX(d) texture1D2(e) texture1D_x(f) mytextureCube(g)";
        assertEquals(longer, GlslTransformUtils.renameParseBreakingTextureFunctions(longer));
    }

    @Test
    void boundariesKeepTheirRuling() {
        assertEquals("étexture textureé texture",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "étexture1D textureCubeé texture2DArray"));
        assertEquals("(texture);texture,texture",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "(texture1D);textureCube,textureCubeArray"));
        // A refused occurrence does not hide a later one, and a partial
        // name at the end of the source is left as written.
        assertEquals("texturetexture1D texture textureCubeArra",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "texturetexture1D texture1D textureCubeArra"));
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> GlslTransformUtils.renameParseBreakingTextureFunctions(null));
    }
}
