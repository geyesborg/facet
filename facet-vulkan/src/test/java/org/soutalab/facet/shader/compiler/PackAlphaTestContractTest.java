package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.shader.features.PackCompilerCapabilities;
import org.soutalab.facet.shader.model.AlphaTest;
import org.soutalab.facet.shader.model.AlphaTestFunction;
import org.soutalab.facet.shader.model.AlphaTestOverride;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The alpha-test contract (app-Neon Complementary audit INT-15): a pack's
 * {@code alphaTest.<program>} directive declares a comparison function and a
 * reference together, and the OFF form disables the test. The compiler used
 * to carry only the reference - clamping OFF's negative sentinel to 0.0 -
 * while the transformer-injected discard compared with a fixed {@code <=},
 * so the function was ignored everywhere and an OFF program still discarded
 * every alpha == 0 fragment. Resolution now keeps the {@link AlphaTest}
 * whole, and the bake rewrites the injected discard statement to the
 * resolved function's form.
 */
class PackAlphaTestContractTest {

    /** The transformer-injected seats, in the form the patcher hands to the bake. */
    private static final String INJECTED_FRAGMENT = """
            #version 450
            layout (location = 0) out vec4 iris_FragData0;
            uniform float iris_currentAlphaTest;
            void main() {
                iris_FragData0 = vec4(1.0);
                if (iris_FragData0.a <= iris_currentAlphaTest) discard;
            }
            """;

    // ------------------------------------------------------------------
    // Resolution: the override survives whole, OFF disables, defaults name
    // their function.
    // ------------------------------------------------------------------

    @Test
    void offOverrideResolvesToADisabledTest() {
        AlphaTest terrain = FacetPackCompiler.resolveAlphaTest(
                Optional.of(AlphaTestOverride.OFF), TerrainPassKind.MAIN_CUTOUT);
        assertEquals(AlphaTestFunction.ALWAYS, terrain.getFunction(),
                "OFF must disable the test, not clamp to a 0.0 threshold");

        AlphaTest catalog = FacetPackCompiler.resolveAlphaTest(Optional.of(AlphaTestOverride.OFF));
        assertEquals(AlphaTestFunction.ALWAYS, catalog.getFunction());
    }

    @Test
    void overrideFunctionAndReferenceSurviveResolution() {
        AlphaTestOverride less = new AlphaTestOverride(new AlphaTest(AlphaTestFunction.LESS, 0.5f));
        AlphaTest terrain = FacetPackCompiler.resolveAlphaTest(Optional.of(less), TerrainPassKind.MAIN_SOLID);
        assertEquals(AlphaTestFunction.LESS, terrain.getFunction());
        assertEquals(0.5f, terrain.getReference(), 1e-6f);

        AlphaTest catalog = FacetPackCompiler.resolveAlphaTest(Optional.of(less));
        assertEquals(AlphaTestFunction.LESS, catalog.getFunction());
        assertEquals(0.5f, catalog.getReference(), 1e-6f);
    }

    @Test
    void kindDefaultsMatchVanillaSolidDisabledAndCutoutTranslucentGreater() {
        assertEquals(AlphaTestFunction.ALWAYS, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.MAIN_SOLID).getFunction(),
                "MAIN_SOLID disables alpha test by default so hardware Early-Z stays active");
        assertEquals(AlphaTestFunction.ALWAYS, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.SHADOW_SOLID).getFunction(),
                "SHADOW_SOLID disables alpha test by default so hardware Early-Z stays active");
        assertEquals(0.0f, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.MAIN_SOLID).getReference(), 1e-6f);
        assertEquals(AlphaTestFunction.GREATER, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.MAIN_CUTOUT).getFunction());
        assertEquals(0.1f, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.SHADOW_CUTOUT).getReference(), 1e-6f);
        assertEquals(AlphaTestFunction.GREATER, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.MAIN_TRANSLUCENT).getFunction());
        assertEquals(0.0001f, FacetPackCompiler.resolveAlphaTest(
                Optional.empty(), TerrainPassKind.MAIN_TRANSLUCENT).getReference(), 1e-6f);
        assertEquals(AlphaTestFunction.GREATER,
                FacetPackCompiler.resolveAlphaTest(Optional.empty()).getFunction(),
                "the non-terrain default keeps its historical GREATER 0.0 form");
    }

    // ------------------------------------------------------------------
    // The bake: the injected discard takes the resolved function's shape.
    // ------------------------------------------------------------------

    @Test
    void disabledTestRemovesTheInjectedDiscard() {
        String baked = FacetPackCompiler.bakeAlphaTest(INJECTED_FRAGMENT, AlphaTest.ALWAYS);
        assertFalse(baked.contains("discard"),
                "a disabled alpha test must not discard anything:\n" + baked);
        assertTrue(baked.contains("const float iris_currentAlphaTest = 0.0;"),
                "the declaration stays as a constant so stray references still compile:\n" + baked);
        assertFalse(baked.contains("uniform float iris_currentAlphaTest"));
    }

    @Test
    void neverTestMakesTheDiscardUnconditional() {
        String baked = FacetPackCompiler.bakeAlphaTest(
                INJECTED_FRAGMENT, new AlphaTest(AlphaTestFunction.NEVER, 0.0f));
        assertTrue(baked.contains("discard;"));
        assertFalse(baked.contains("iris_FragData0.a <="),
                "NEVER discards without comparing:\n" + baked);
        assertFalse(baked.contains("if (iris_FragData0.a"));
    }

    @Test
    void comparisonFunctionRewritesTheInjectedDiscard() {
        String less = FacetPackCompiler.bakeAlphaTest(
                INJECTED_FRAGMENT, new AlphaTest(AlphaTestFunction.LESS, 0.5f));
        assertTrue(less.contains("const float iris_currentAlphaTest = 0.5;"), less);
        assertTrue(less.contains("if (!(iris_FragData0.a < iris_currentAlphaTest))"),
                "LESS passes only fragments below the reference:\n" + less);

        String greater = FacetPackCompiler.bakeAlphaTest(
                INJECTED_FRAGMENT, new AlphaTest(AlphaTestFunction.GREATER, 0.1f));
        assertTrue(greater.contains("const float iris_currentAlphaTest = 0.1;"), greater);
        assertTrue(greater.contains("if (!(iris_FragData0.a > iris_currentAlphaTest))"),
                "GREATER keeps the historical pass form (discard at or below):\n" + greater);
        assertFalse(greater.contains("iris_FragData0.a <= iris_currentAlphaTest) discard"));
    }

    @Test
    void bakeToleratesTheInjectedStatementAcrossLines() {
        String split = INJECTED_FRAGMENT.replace(
                "if (iris_FragData0.a <= iris_currentAlphaTest) discard;",
                "if (iris_FragData0.a <=\n        iris_currentAlphaTest) discard;");
        String baked = FacetPackCompiler.bakeAlphaTest(split, AlphaTest.ALWAYS);
        assertFalse(baked.contains("discard"),
                "the discard seat is matched whitespace-tolerantly:\n" + baked);
    }

    /** The injected statement appears once per exit path when the pack early-returns. */
    private static final String INJECTED_FRAGMENT_EARLY_RETURN = """
            #version 450
            layout (location = 0) out vec4 iris_FragData0;
            uniform float iris_currentAlphaTest;
            void main() {
                iris_FragData0 = vec4(1.0);
                if (iris_FragData0.a > 0.9) {
                    if (iris_FragData0.a <= iris_currentAlphaTest) discard;
                    return;
                }
                if (iris_FragData0.a <= iris_currentAlphaTest) discard;
            }
            """;

    private static int occurrences(String haystack, String needle) {
        int count = 0;
        for (int i = haystack.indexOf(needle); i >= 0; i = haystack.indexOf(needle, i + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void bakeRewritesEveryInjectedCopyOnEveryExitPath() {
        String baked = FacetPackCompiler.bakeAlphaTest(
                INJECTED_FRAGMENT_EARLY_RETURN, new AlphaTest(AlphaTestFunction.LESS, 0.5f));
        assertEquals(2, occurrences(baked, "if (!(iris_FragData0.a < iris_currentAlphaTest))"),
                "every exit path carries the resolved comparison:\n" + baked);
        assertFalse(baked.contains("iris_FragData0.a <="),
                "no exit path may keep the unbaked <= form:\n" + baked);

        String off = FacetPackCompiler.bakeAlphaTest(INJECTED_FRAGMENT_EARLY_RETURN, AlphaTest.ALWAYS);
        assertFalse(off.contains("discard"),
                "a disabled test removes the discard on every exit path:\n" + off);
    }

    @Test
    void bakeLeavesAFragmentWithoutTheInjectedSeatsUntouched() {
        String plain = """
                #version 450
                layout (location = 0) out vec4 color;
                void main() { color = vec4(1.0); }
                """;
        assertEquals(plain, FacetPackCompiler.bakeAlphaTest(
                plain, new AlphaTest(AlphaTestFunction.LESS, 0.5f)));
        assertNull(FacetPackCompiler.bakeAlphaTest(null, AlphaTest.ALWAYS));
    }

    // ------------------------------------------------------------------
    // End to end: the directive in shaders.properties reaches the terrain
    // resolution (function handling is pinned by the bake tests above; the
    // record carries the reference).
    // ------------------------------------------------------------------

    private static final String TERRAIN_VSH = """
            #version 120
            attribute vec2 mc_Entity;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                tint = gl_Color;
                float entityFlag = mc_Entity.x;
                gl_Position = ftransform() + vec4(entityFlag * 0.0, 0.0, 0.0, 0.0);
            }
            """;

    private static final String SIMPLE_VSH = """
            #version 120
            varying vec2 texcoord;
            void main() {
                texcoord = gl_MultiTexCoord0.xy;
                gl_Position = ftransform();
            }
            """;

    private static final String TERRAIN_FSH = """
            #version 120
            uniform sampler2D gtexture;
            varying vec2 texcoord;
            varying vec4 tint;
            void main() {
                gl_FragData[0] = texture2D(gtexture, texcoord) * tint;
            }
            """;

    private static final String POST_FSH = """
            #version 120
            uniform sampler2D colortex0;
            varying vec2 texcoord;
            void main() {
                gl_FragData[0] = texture2D(colortex0, texcoord);
            }
            """;

    private Path writeMiniPack(Path tempDir, String properties) throws IOException {
        Path shaders = tempDir.resolve("shaders");
        Files.createDirectories(shaders);
        Files.writeString(shaders.resolve("shaders.properties"), properties, StandardCharsets.UTF_8);
        for (String name : new String[]{"shadow", "gbuffers_terrain", "gbuffers_water"}) {
            Files.writeString(shaders.resolve(name + ".vsh"), TERRAIN_VSH, StandardCharsets.UTF_8);
            Files.writeString(shaders.resolve(name + ".fsh"), TERRAIN_FSH, StandardCharsets.UTF_8);
        }
        Files.writeString(shaders.resolve("final.vsh"), SIMPLE_VSH, StandardCharsets.UTF_8);
        Files.writeString(shaders.resolve("final.fsh"), POST_FSH, StandardCharsets.UTF_8);
        return shaders;
    }

    @Test
    void propertiesOverrideReachesTheTerrainPrograms(@TempDir Path tempDir) throws IOException {
        Path shaders = writeMiniPack(tempDir, "alphaTest.gbuffers_terrain = LESS 0.5\n");
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertEquals(0.5f, compiled.terrainPrograms()
                            .programFor(TerrainPassKind.MAIN_SOLID).orElseThrow().alphaDiscardThreshold(),
                    1e-6f, "the override's reference reaches the terrain program unclamped");
        }
    }

    @Test
    void propertiesOffCompilesAndDisablesTheTerrainTest(@TempDir Path tempDir) throws IOException {
        Path shaders = writeMiniPack(tempDir, "alphaTest.gbuffers_terrain = off\n");
        FacetPackCompiler compiler = new FacetPackCompiler();
        try (CompiledShaderPack compiled = compiler.compile(
                shaders, Map.of(), PackCompilerCapabilities.DEFAULT_VULKAN_13)) {
            assertTrue(compiled.terrainPrograms().programFor(TerrainPassKind.MAIN_CUTOUT).isPresent(),
                    "an OFF alpha test still compiles the terrain programs");
        }
    }
}
