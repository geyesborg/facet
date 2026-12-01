package org.soutalab.facet.vulkan.shader;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The borrowed-present {@code facet_fragCoordY} injection (Neon ruling P21, contract
 * test 2): only the routes that can draw into the borrowed present image take it -
 * {@code translateDirect} always, the pack route only through the FinalPass entry - and
 * only when the fragment stage actually reads a window coordinate. A shader that reads
 * none of them, and every non-final pack program, lowers exactly as before (no push
 * block, no wrapper, no rewritten token).
 */
class FragCoordFlipInjectionTest {

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec2 position;
            varying vec2 uv;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = position * 0.5 + 0.5;
            }
            """;

    private static final String FRAGCOORD_FRAGMENT = """
            #version 120
            varying vec2 uv;
            uniform sampler2D first;
            void main() {
                float shade = dFdy(gl_FragCoord.y);
                gl_FragColor = texture2D(first, uv) + vec4(shade);
            }
            """;

    private static final String POINTCOORD_FRAGMENT = """
            #version 120
            void main() {
                gl_FragColor = vec4(gl_PointCoord, 0.0, 1.0);
            }
            """;

    private static final String PLAIN_FRAGMENT = """
            #version 120
            varying vec2 uv;
            uniform sampler2D first;
            void main() {
                gl_FragColor = texture2D(first, uv);
            }
            """;

    @Test
    void directRouteInjectsForFragCoordAndDerivativeReads() {
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(QUAD_VERTEX, FRAGCOORD_FRAGMENT);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        String fragment = result.fragment();
        assertTrue(fragment.contains("layout(push_constant) uniform FacetFragCoordFlip { vec2 facet_fragCoordY; };"),
                fragment);
        assertTrue(fragment.contains("facet_fragCoord()"), fragment);
        assertTrue(fragment.contains("facet_dFdy("), fragment);
        assertCompiles(fragment);
    }

    @Test
    void directRouteInjectsForPointCoordReads() {
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(QUAD_VERTEX, POINTCOORD_FRAGMENT);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertTrue(result.fragment().contains("facet_pointCoord()"), result.fragment());
        assertTrue(result.fragment().contains("max(0.0, -facet_fragCoordY.x)"), result.fragment());
        assertCompiles(result.fragment());
    }

    @Test
    void noInjectionWhenNothingIsRead() {
        ModGlslTranslator.Result result = ModGlslTranslator.translateDirect(QUAD_VERTEX, PLAIN_FRAGMENT);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertFalse(result.fragment().contains("FacetFragCoordFlip"), result.fragment());
        assertFalse(result.fragment().contains("facet_fragCoordY"), result.fragment());
    }

    @Test
    void packRouteNeverInjectsOutsideTheFinalPass() {
        ModGlslTranslator.Result result = ModGlslTranslator.translatePack(QUAD_VERTEX, FRAGCOORD_FRAGMENT);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertFalse(result.fragment().contains("FacetFragCoordFlip"), result.fragment());
        assertTrue(result.fragment().contains("gl_FragCoord"), result.fragment());
    }

    @Test
    void packFinalPassInjects() {
        ModGlslTranslator.Result result =
                ModGlslTranslator.translatePackFinalPass(QUAD_VERTEX, FRAGCOORD_FRAGMENT, null, null);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertTrue(result.fragment().contains("FacetFragCoordFlip"), result.fragment());
        assertTrue(result.fragment().contains("facet_fragCoord()"), result.fragment());
        assertCompiles(result.fragment());
    }

    /**
     * The push-block collision: a pack final whose own uniform block is small enough to
     * ride push constants must move to the buffer route when the injection fires - GLSL
     * allows one push_constant block per stage, and the flip block is that one.
     */
    @Test
    void packFinalWithPushRoutedUniformsMovesTheBlockToABuffer() {
        String fragment = """
                #version 120
                varying vec2 uv;
                uniform sampler2D first;
                uniform float strength;
                void main() {
                    float shade = dFdy(gl_FragCoord.y);
                    gl_FragColor = texture2D(first, uv) * strength + vec4(shade);
                }
                """;
        ModGlslTranslator.Result result =
                ModGlslTranslator.translatePackFinalPass(QUAD_VERTEX, fragment, null, null);
        assertNull(result.failure(), () -> "unexpected failure: " + result.failure());
        assertTrue(result.uniformsViaBuffer(), result.fragment());
        // Buffer route: the block is a bound std140 buffer (its binding is the pack
        // plan's to choose), and no push-routed FacetModUniforms remains - the flip
        // block below is the stage's only push_constant block.
        assertTrue(result.fragment().contains("std140) uniform FacetModUniforms {"), result.fragment());
        assertFalse(result.fragment().contains(
                "layout(push_constant, std140) uniform FacetModUniforms"), result.fragment());
        assertTrue(result.fragment().contains("FacetFragCoordFlip"), result.fragment());
        assertCompiles(result.fragment());
    }

    private static void assertCompiles(String fragmentGlsl) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        long result = 0L;
        try {
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);
            result = Shaderc.shaderc_compile_into_spv(compiler, fragmentGlsl,
                    Shaderc.shaderc_fragment_shader, "mod-program", "main", options);
            int status = Shaderc.shaderc_result_get_compilation_status(result);
            String log = Shaderc.shaderc_result_get_error_message(result);
            org.junit.jupiter.api.Assertions.assertEquals(
                    Shaderc.shaderc_compilation_status_success, status,
                    () -> "shaderc rejected the lowered stage: " + log + "\n" + fragmentGlsl);
        } finally {
            if (result != 0L) {
                Shaderc.shaderc_result_release(result);
            }
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }
}
