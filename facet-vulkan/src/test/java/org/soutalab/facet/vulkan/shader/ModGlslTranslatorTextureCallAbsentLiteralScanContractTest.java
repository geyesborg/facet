package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 195 (#1822): {@code lowerTextureCalls} ran 25 full-source regex
 * {@code replaceAll} scans on every stage, even though every pattern in a
 * family requires that family's literal name ({@code texture1D},
 * {@code texture2D}, {@code texture3D}, {@code textureCube}) and most stages
 * mention none of them. A family whose literal is absent is now skipped; when
 * the literal is present the original patterns still decide, in the original
 * order, so longer names and prefixed spellings stay untouched exactly as
 * before.
 */
class ModGlslTranslatorTextureCallAbsentLiteralScanContractTest {

    @Test
    void absentFamilyLiteralsReturnTheSameSourceWithoutScanning() {
        String modern = """
                #version 450
                layout(set = 1, binding = 0) uniform sampler2D tex;
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                void main() {
                    color = texture(tex, uv) + textureProj(tex, vec3(uv, 1.0));
                }
                """;
        // Same reference back proves all 25 scans were skipped.
        assertSame(modern, ModGlslTranslator.lowerTextureCalls(modern));

        // Case matters: capitalised and lower-case near-misses are not the
        // required literals.
        String nearMiss = "vec4 a = Texture2D(tex, uv);\nvec4 b = texture2d(tex, uv);\n"
                + "vec4 c = TextureCube(tex, dir);\n";
        assertSame(nearMiss, ModGlslTranslator.lowerTextureCalls(nearMiss));

        String empty = "";
        assertSame(empty, ModGlslTranslator.lowerTextureCalls(empty));
    }

    @Test
    void presentFamilyLiteralsStillLowerEveryLegacyFormExactlyAsBefore() {
        String legacy = "texture1DProjLod(a, b); texture1DLod(a, b);"
                + " texture1DProjGradARB(a, b); texture1DGradARB(a, b);"
                + " texture1DProj(a, b); texture1D(a, b);"
                + " texture2DProjLod(a, b); texture2DProjGradARB(a, b);"
                + " texture2DProj(a, b); texture2DLod(a, b); texture2DGradARB(a, b);"
                + " texture2DRectProjGradARB(a, b); texture2DRectGradARB(a, b);"
                + " texture2DRectProj(a, b); texture2DRect(a, b); texture2D(a, b);"
                + " texture3DProjLod(a, b); texture3DLod(a, b);"
                + " texture3DProjGradARB(a, b); texture3DGradARB(a, b);"
                + " texture3DProj(a, b); texture3D(a, b);"
                + " textureCubeLod(a, b); textureCubeGradARB(a, b); textureCube(a, b);";
        String expected = "textureProjLod(a, b); textureLod(a, b);"
                + " textureProjGrad(a, b); textureGrad(a, b);"
                + " textureProj(a, b); texture(a, b);"
                + " textureProjLod(a, b); textureProjGrad(a, b);"
                + " textureProj(a, b); textureLod(a, b); textureGrad(a, b);"
                + " textureProjGrad(a, b); textureGrad(a, b);"
                + " textureProj(a, b); texture(a, b); texture(a, b);"
                + " textureProjLod(a, b); textureLod(a, b);"
                + " textureProjGrad(a, b); textureGrad(a, b);"
                + " textureProj(a, b); texture(a, b);"
                + " textureLod(a, b); textureGrad(a, b); texture(a, b);";
        assertEquals(expected, ModGlslTranslator.lowerTextureCalls(legacy));

        // Only one family present: that family lowers, the rest are skipped,
        // and whitespace before the parenthesis still matches as before.
        assertEquals("texture(a, b); textureProj(a, b);",
                ModGlslTranslator.lowerTextureCalls("texture2D (a, b); texture2DProj\t(a, b);"));
        assertEquals("texture(a, b);",
                ModGlslTranslator.lowerTextureCalls("textureCube(a, b);"));
    }

    @Test
    void presentLiteralWithoutAPatternMatchIsLeftUntouched() {
        // Longer names, prefixed spellings, and bare mentions are not calls.
        String source = "vec4 a = texture2DExtra(tex, uv);\n"
                + "vec4 b = mytexture2D(tex, uv);\n"
                + "vec4 c = textureCubeExtra(tex, dir);\n"
                + "// texture1D and texture3D mentioned in a comment\n";
        assertEquals(source, ModGlslTranslator.lowerTextureCalls(source));
    }
}
