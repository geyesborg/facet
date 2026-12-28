package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 507 (#1822): {@code lowerTextureCalls} renamed the legacy
 * texture calls with a whole-source regex {@code replaceAll} scan per
 * name in every family a stage mentions - ten scans and nine
 * intermediate copies for a stage sampling with {@code texture2D}. One
 * candidate pass over the {@code texture} occurrences now renames all
 * 25 forms, with exactly the patterns' ruling: a candidate spelling a
 * listed name followed by optional whitespace and {@code (}, with no
 * ASCII word character before it, renames; longer identifiers,
 * unlisted forms and bare mentions stay verbatim, a source with no
 * renaming comes back as the same instance, and a candidate that
 * would rename beside a non-ASCII neighbour keeps the original
 * patterns' ruling.
 */
class ModGlslTranslatorTextureCallSpliceContractTest {

    @Test
    void everyLegacyFormRenamesInOnePass() {
        String legacy = "texture1DProjLod(a); texture1DLod(a);"
                + " texture1DProjGradARB(a); texture1DGradARB(a);"
                + " texture1DProj(a); texture1D(a);"
                + " texture2DProjLod(a); texture2DProjGradARB(a);"
                + " texture2DProj(a); texture2DLod(a); texture2DGradARB(a);"
                + " texture2DRectProjGradARB(a); texture2DRectGradARB(a);"
                + " texture2DRectProj(a); texture2DRect(a); texture2D(a);"
                + " texture3DProjLod(a); texture3DLod(a);"
                + " texture3DProjGradARB(a); texture3DGradARB(a);"
                + " texture3DProj(a); texture3D(a);"
                + " textureCubeLod(a); textureCubeGradARB(a); textureCube(a);";
        String expected = "textureProjLod(a); textureLod(a);"
                + " textureProjGrad(a); textureGrad(a);"
                + " textureProj(a); texture(a);"
                + " textureProjLod(a); textureProjGrad(a);"
                + " textureProj(a); textureLod(a); textureGrad(a);"
                + " textureProjGrad(a); textureGrad(a);"
                + " textureProj(a); texture(a); texture(a);"
                + " textureProjLod(a); textureLod(a);"
                + " textureProjGrad(a); textureGrad(a);"
                + " textureProj(a); texture(a);"
                + " textureLod(a); textureGrad(a); texture(a);";
        assertEquals(expected, ModGlslTranslator.lowerTextureCalls(legacy));
        // Whitespace before the parenthesis is dropped, as the patterns
        // dropped it.
        assertEquals("texture(a); textureProj(a); textureLod(a);",
                ModGlslTranslator.lowerTextureCalls(
                        "texture2D (a); texture2DProj\t\n(a); textureCubeLod\u000B(a);"));
    }

    @Test
    void unlistedFormsAndLongerIdentifiersStayVerbatim() {
        String nearMiss = "texture2DRectLod(a); texture2DRectProjLod(a);"
                + " textureCubeProj(a); textureCubeProjLod(a);"
                + " texture1DRect(a); texture2DExtra(a); mytexture2D(a);"
                + " _textureCube(a); 9texture3D(a); texture2DGrad(a);"
                + " texture2DProjGrad(a); Texture2D(a); texture2d(a);"
                + " texture2D; textureCube mentioned";
        assertSame(nearMiss, ModGlslTranslator.lowerTextureCalls(nearMiss));
        assertEquals("texture2DExtra(a); texture(a);",
                ModGlslTranslator.lowerTextureCalls(
                        "texture2DExtra(a); texture2D(a);"));
    }

    @Test
    void modernAndAbsentSourcesReturnTheSameInstance() {
        String modern = "vec4 c = texture(tex, uv)"
                + " + textureProj(tex, vec3(uv, 1.0));";
        assertSame(modern, ModGlslTranslator.lowerTextureCalls(modern));
        String empty = "";
        assertSame(empty, ModGlslTranslator.lowerTextureCalls(empty));
    }

    @Test
    void nonAsciiFlanksKeepThePatternRuling() {
        // A non-ASCII neighbour is not a regex word character, so the
        // original patterns rename beside it; the fallback keeps that.
        assertEquals("étexture(a); texture(a);",
                ModGlslTranslator.lowerTextureCalls(
                        "étexture2D(a); texture2D(a);"));
        // A combining mark after a word character extends the word for
        // the patterns, so this candidate does not rename.
        String combining = "9\u0301texture2D(a);";
        assertEquals(combining, ModGlslTranslator.lowerTextureCalls(combining));
        // A non-breaking space is not pattern whitespace.
        String nbsp = "texture2D\u00A0(a);";
        assertSame(nbsp, ModGlslTranslator.lowerTextureCalls(nbsp));
    }
}
