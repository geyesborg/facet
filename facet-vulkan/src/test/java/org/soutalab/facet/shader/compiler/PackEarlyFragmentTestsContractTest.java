/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.model.InputAvailability;
import org.soutalab.facet.shader.transform.PatchShaderType;
import org.soutalab.facet.shader.transform.TransformPatcher;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pack-declared {@code layout(early_fragment_tests) in;} contract
 * (round 23 F20): Facet injects the SPIR-V {@code EarlyFragmentTests}
 * execution mode itself on the EQUAL colour pass
 * ({@link SpirvAnvOptimizer#injectEarlyFragmentTests(int[])}), but a pack
 * that declares the qualifier in its own fragment source - some
 * composite/gbuffers programs do - had no special handling and no test:
 * whether the transform grammar and the Vulkan lowering accept the
 * declaration, and whether the mode survives into the compiled module,
 * was unverified. Support here is compile-and-honour, not new semantics:
 * the declaration passes through transform and lowering and lands as
 * {@code OpExecutionMode <entry> EarlyFragmentTests} (mode 9), on the
 * attributes, composite, and Facet-terrain routes alike, at the GLSL
 * versions packs declare it under. A fragment without the declaration
 * must not gain the mode from the ordinary compile path - the internal
 * injection stays scoped to the EQUAL pass that asks for it.
 */
class PackEarlyFragmentTestsContractTest {

    private static String vertex(int version) {
        return """
                #version %d
                varying vec2 texcoord;
                void main() {
                    texcoord = gl_MultiTexCoord0.xy;
                    gl_Position = ftransform();
                }
                """.formatted(version);
    }

    private static String fragment(int version, String declaration) {
        return """
                #version %d
                %s
                uniform sampler2D gtexture;
                varying vec2 texcoord;
                void main() {
                    gl_FragData[0] = texture2D(gtexture, texcoord);
                }
                """.formatted(version, declaration);
    }

    private static boolean hasEarlyFragmentTestsMode(int[] words) {
        for (int i = 5; i < words.length; ) {
            int wordCount = words[i] >>> 16;
            int opcode = words[i] & 0xFFFF;
            if (wordCount == 0) {
                break;
            }
            // OpExecutionMode (16) with mode EarlyFragmentTests (9).
            if (opcode == 16 && wordCount >= 3 && words[i + 2] == 9) {
                return true;
            }
            i += wordCount;
        }
        return false;
    }

    private static void assertHonoured(String route, Map<PatchShaderType, String> transformed) {
        String fragment = transformed.get(PatchShaderType.FRAGMENT);
        assertTrue(fragment.contains("early_fragment_tests"),
                route + " transform must keep the pack declaration, got:\n" + fragment);
        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "gbuffers_textured", transformed.get(PatchShaderType.VERTEX), fragment, null);
        assertNotNull(compiled, route + " program with the declaration must compile");
        assertTrue(hasEarlyFragmentTestsMode(compiled.spirv().fragmentWords()),
                route + " fragment module must carry EarlyFragmentTests");
    }

    @Test
    void attributesRouteHonoursPackDeclaration() {
        assertHonoured("attributes", TransformPatcher.patchAttributes(
                vertex(420), null,
                fragment(420, "layout(early_fragment_tests) in;"),
                InputAvailability.ALL));
    }

    @Test
    void compositeRouteHonoursSpacedDeclaration() {
        assertHonoured("composite", TransformPatcher.patchComposite(
                vertex(420), null,
                fragment(420, "layout( early_fragment_tests ) in ;")));
    }

    @Test
    void terrainRouteHonoursPackDeclaration() {
        assertHonoured("terrain", TransformPatcher.patchFacetTerrain(
                vertex(420), null,
                fragment(420, "layout(early_fragment_tests) in;")));
    }

    @Test
    void declarationBelowGlsl420StillCompiles() {
        // Packs declare the qualifier under older #version lines (with or
        // without the ARB extension line); the lowering targets Vulkan
        // GLSL, so the declaration must not refuse the program.
        assertHonoured("attributes-330", TransformPatcher.patchAttributes(
                vertex(330), null,
                fragment(330, "layout(early_fragment_tests) in;"),
                InputAvailability.ALL));
    }

    @Test
    void fragmentWithoutDeclarationGainsNoMode() {
        Map<PatchShaderType, String> transformed = TransformPatcher.patchAttributes(
                vertex(420), null, fragment(420, ""), InputAvailability.ALL);
        PackSpirvCompiler.CompiledProgram compiled = PackSpirvCompiler.SHADERC.compileGraphics(
                "gbuffers_textured", transformed.get(PatchShaderType.VERTEX),
                transformed.get(PatchShaderType.FRAGMENT), null);
        assertNotNull(compiled);
        assertFalse(hasEarlyFragmentTestsMode(compiled.spirv().fragmentWords()),
                "no declaration, no EarlyFragmentTests from the ordinary compile path");
    }
}
