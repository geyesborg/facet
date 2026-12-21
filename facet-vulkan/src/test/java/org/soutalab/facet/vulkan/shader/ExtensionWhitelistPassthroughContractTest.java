package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;

/**
 * A source declaring a {@code #extension} this lowering can honour
 * (control-flow attributes, samplerless texture functions, formatless
 * image load/store — the three the codebase already emits for the same
 * compiler) keeps the declaration in the lowered {@code #version 450}
 * output, per stage, instead of losing it in the strip and failing at
 * shaderc with the body intact. Every other extension keeps the old
 * strip: desktop extensions core in 450 must not start breaking packs.
 */
class ExtensionWhitelistPassthroughContractTest {

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            varying vec2 uv;
            void main(void) {
                gl_Position = vec4(position, 0.0, 1.0);
                uv = position * 0.5 + 0.5;
            }
            """;

    @Test
    void whitelistedFragmentExtensionSurvivesPerStage() {
        String fragment = """
                #version 450
                #extension GL_EXT_control_flow_attributes : enable
                #extension GL_ARB_separate_shader_objects : enable
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                void main() {
                    float sum = 0.0;
                    [[dont_unroll]] for (int i = 0; i < 4; i++) {
                        sum += uv.x;
                    }
                    color = vec4(sum);
                }
                """;
        var result = ModGlslTranslator.translateDirect(VERTEX, fragment);
        assertTrue(result.ok(), () -> "lowering refused: " + result.failure());
        assertTrue(result.fragment().startsWith(
                "#version 450\n#extension GL_EXT_control_flow_attributes : enable\n"),
                () -> "whitelisted extension not re-emitted after #version:\n" + result.fragment());
        assertFalse(result.fragment().contains("GL_ARB_separate_shader_objects"),
                () -> "desktop extension must stay stripped:\n" + result.fragment());
        assertFalse(result.vertex().contains("#extension"),
                () -> "fragment extension leaked into the vertex stage:\n" + result.vertex());
        // The kept declaration is what lets shaderc accept [[dont_unroll]].
        assertCompiles(result.fragment(), Shaderc.shaderc_fragment_shader);
    }

    @Test
    void commentedDisabledAndDuplicateDeclarationsDoNotPass() {
        String fragment = """
                #version 450
                // #extension GL_EXT_control_flow_attributes : enable
                #extension GL_EXT_samplerless_texture_functions : disable
                #extension GL_EXT_control_flow_attributes : require
                #extension GL_EXT_control_flow_attributes : enable
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                void main() { color = vec4(uv, 0.0, 1.0); }
                """;
        var result = ModGlslTranslator.translateDirect(VERTEX, fragment);
        assertTrue(result.ok(), () -> "lowering refused: " + result.failure());
        assertEquals(1, result.fragment().split("GL_EXT_control_flow_attributes").length - 1,
                () -> "duplicate declaration not deduplicated:\n" + result.fragment());
        assertTrue(result.fragment().contains("#extension GL_EXT_control_flow_attributes : enable"),
                () -> "last declaration wins, as the preprocessor leaves it:\n" + result.fragment());
        assertFalse(result.fragment().contains("GL_EXT_samplerless_texture_functions"),
                () -> "disabled extension must stay stripped:\n" + result.fragment());
    }

    @Test
    void disabledAndInactiveBranchDeclarationsDoNotPass() {
        String fragment = """
                #version 450
                #extension GL_EXT_control_flow_attributes : enable
                #extension GL_EXT_control_flow_attributes : disable
                #if 0
                #extension GL_EXT_samplerless_texture_functions : enable
                #endif
                #ifdef FACET_NOT_DEFINED_HERE
                #extension GL_EXT_shader_image_load_formatted : require
                #else
                #extension GL_EXT_samplerless_texture_functions : warn
                #endif
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                void main() { color = vec4(uv, 0.0, 1.0); }
                """;
        var result = ModGlslTranslator.translateDirect(VERTEX, fragment);
        assertTrue(result.ok(), () -> "lowering refused: " + result.failure());
        assertFalse(result.fragment().contains("GL_EXT_control_flow_attributes"),
                () -> "enable then disable must leave nothing in force:\n" + result.fragment());
        assertFalse(result.fragment().contains("GL_EXT_shader_image_load_formatted"),
                () -> "extension in a rejected branch must not pass:\n" + result.fragment());
        assertTrue(result.fragment().contains(
                "#extension GL_EXT_samplerless_texture_functions : warn"),
                () -> "the selected branch's warn declaration passes as written:\n" + result.fragment());
        assertEquals(1, result.fragment().split("GL_EXT_samplerless_texture_functions").length - 1,
                () -> "inactive enable must not duplicate the live warn:\n" + result.fragment());
    }

    @Test
    void reEnableAfterDisableAndAllDisableFollowTheLastWord() {
        String fragment = """
                #version 450
                #extension GL_EXT_control_flow_attributes : disable
                #extension GL_EXT_control_flow_attributes : enable
                #extension GL_EXT_samplerless_texture_functions : enable
                #extension all : disable
                #extension GL_EXT_samplerless_texture_functions : require
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                void main() { color = vec4(uv, 0.0, 1.0); }
                """;
        var result = ModGlslTranslator.translateDirect(VERTEX, fragment);
        assertTrue(result.ok(), () -> "lowering refused: " + result.failure());
        assertFalse(result.fragment().contains("GL_EXT_control_flow_attributes"),
                () -> "all : disable clears earlier enables:\n" + result.fragment());
        assertTrue(result.fragment().contains(
                "#extension GL_EXT_samplerless_texture_functions : require"),
                () -> "enable after all : disable is back in force:\n" + result.fragment());
    }

    @Test
    void computeStageKeepsItsWhitelistedExtension() {
        String compute = """
                #version 450
                #extension GL_EXT_shader_image_load_formatted : require
                layout(local_size_x = 8) in;
                uniform image2D target;
                void main() {
                    imageStore(target, ivec2(gl_GlobalInvocationID.xy), vec4(1.0));
                }
                """;
        var result = ModGlslTranslator.translateComputeDirect(compute);
        assertTrue(result.ok(), () -> "compute lowering refused: " + result.failure());
        assertTrue(result.vertex().startsWith(
                "#version 450\n#extension GL_EXT_shader_image_load_formatted : require\n"),
                () -> "compute extension not re-emitted after #version:\n" + result.vertex());
    }

    @Test
    void imageExtensionIsNotDuplicatedWhenTheSharedHeaderEmitsIt() {
        String fragment = """
                #version 450
                #extension GL_EXT_shader_image_load_formatted : require
                layout(location = 0) in vec2 uv;
                layout(location = 0) out vec4 color;
                uniform image2D target;
                void main() {
                    imageStore(target, ivec2(uv), vec4(1.0));
                    color = vec4(uv, 0.0, 1.0);
                }
                """;
        var result = ModGlslTranslator.translateDirect(VERTEX, fragment);
        assertTrue(result.ok(), () -> "lowering refused: " + result.failure());
        assertEquals(1, result.fragment().split("GL_EXT_shader_image_load_formatted").length - 1,
                () -> "image extension emitted twice:\n" + result.fragment());
    }

    private static void assertCompiles(String source, int kind) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        long result = 0L;
        try {
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);
            result = Shaderc.shaderc_compile_into_spv(compiler, source, kind, "extension-program", "main", options);
            int status = Shaderc.shaderc_result_get_compilation_status(result);
            String log = Shaderc.shaderc_result_get_error_message(result);
            assertEquals(Shaderc.shaderc_compilation_status_success, status,
                    () -> "shaderc rejected the lowered stage: " + log + "\n" + source);
        } finally {
            if (result != 0L) {
                Shaderc.shaderc_result_release(result);
            }
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }
}
