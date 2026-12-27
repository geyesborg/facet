package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * The pre-parse texture renames and the reserved-word renames in
 * {@link GlslTransformUtils} each ran a guard scan and then, when the word
 * was present, a regex {@code replaceAll} scan of the whole shader. One
 * in-place whole-word scan now does both jobs. The ruling is exactly the
 * old patterns': the needle between ASCII word boundaries (so a non-ASCII
 * letter beside it is a boundary, while a letter, digit or underscore is
 * not, which also covers the sampler pattern's trailing digit lookahead),
 * occurrences consumed left to right without rescanning the replacement,
 * and a source with no whole-word occurrence returned untouched.
 */
class GlslTransformUtilsWholeWordRenameScanContractTest {

    @Test
    void absentWordsReturnTheSourceUntouched() {
        String source = "void main() { float samples = texture2D(s, uv); }";
        assertSame(source, GlslTransformUtils.renameParseBreakingTextureFunctions(source));
        assertSame(source, GlslTransformUtils.renameReservedWords(source, 450));
    }

    @Test
    void everyWholeWordOccurrenceRenames() {
        assertEquals("texture(a) texture(b) texture(c)",
                GlslTransformUtils.renameParseBreakingTextureFunctions(
                        "texture1D(a) textureCube(b) texture1D(c)"));
        assertEquals("glsm_renamed_sample=glsm_renamed_sample; glsm_renamed_new glsm_renamed_sampler",
                GlslTransformUtils.renameReservedWords("sample=sample; new sampler", 450));
    }

    @Test
    void longerNamesAndDigitOrUnderscoreNeighboursStayUntouched() {
        String textures = "textureCubeLod(a) mytexture1D(b) texture1D_x(c) texture1D2(d)";
        assertEquals(textures, GlslTransformUtils.renameParseBreakingTextureFunctions(textures));
        String reserved = "samples xsample sample_count sampler1 sampler2D _new new_";
        assertEquals(reserved, GlslTransformUtils.renameReservedWords(reserved, 450));
    }

    @Test
    void nonAsciiNeighboursAndVersionGateKeepTheirRuling() {
        assertEquals("étexture textureé",
                GlslTransformUtils.renameParseBreakingTextureFunctions("étexture1D texture1Dé"));
        assertEquals("uniform sampler s; float glsm_renamed_sample = 1.0;",
                GlslTransformUtils.renameReservedWords(
                        "uniform sampler s; float sample = 1.0;", 330));
        assertEquals("églsm_renamed_sampler glsm_renamed_sampleré",
                GlslTransformUtils.renameReservedWords("ésampler sampleré", 400));
    }

    @Test
    void replacementIsNotRescannedAndNullStillThrows() {
        assertEquals("glsm_renamed_sample glsm_renamed_sample",
                GlslTransformUtils.renameReservedWords("glsm_renamed_sample sample", 330));
        assertThrows(NullPointerException.class,
                () -> GlslTransformUtils.renameParseBreakingTextureFunctions(null));
        assertThrows(NullPointerException.class,
                () -> GlslTransformUtils.renameReservedWords(null, 450));
    }
}
