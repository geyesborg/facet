package org.soutalab.facet.vulkan.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.util.shaderc.Shaderc;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.BlockBinding;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.Result;

/**
 * The single-stage compute lowering (bundle I): a guest compute shader is lowered under
 * the same layout conventions as a graphics pair - loose uniforms packed into the std140
 * block at set 0 binding 0, guest blocks seated after it in set 0 with their spelled GL
 * binding point carried as the supply key, samplers and images in set 1 - and the
 * workgroup-size declaration, which is not a declaration the pair pipeline extracts,
 * reaches the output untouched. The lowered source is checked by compiling it with
 * shaderc as a compute stage.
 */
final class ModGlslTranslatorComputeTest {

    private static final String COMPUTE_SOURCE = """
            #version 450
            layout(local_size_x = 8, local_size_y = 2) in;
            uniform float scale;
            uniform sampler2D tex;
            layout(std430, binding = 4) buffer Values {
                float data[];
            } values;
            void main() {
                vec4 t = texelFetch(tex, ivec2(0), 0);
                values.data[gl_GlobalInvocationID.x] *= scale + t.x;
            }
            """;

    @Test
    void lowersAComputeShaderUnderThePairLayoutConventions() {
        Result result = ModGlslTranslator.translateComputeDirect(COMPUTE_SOURCE);
        assertTrue(result.ok(), () -> "compute lowering refused: " + result.failure());
        String lowered = result.vertex();

        // The workgroup declaration is the stage's own: not extracted, not rewritten.
        assertTrue(lowered.contains("layout(local_size_x = 8, local_size_y = 2) in;"),
                () -> "local_size declaration lost:\n" + lowered);

        // The loose uniform is packed into the std140 block, first member at offset 0.
        assertEquals(1, result.uniforms().size());
        assertEquals("scale", result.uniforms().get(0).name());
        assertEquals(0, result.uniforms().get(0).offset());
        assertTrue(lowered.contains("layout(set = 0, binding = 0, std140) uniform FacetModUniforms"),
                () -> "packed uniform block missing:\n" + lowered);

        // The SSBO: set 0, seated after the packed block, spelled point kept for supply.
        assertEquals(1, result.blocks().size());
        BlockBinding block = result.blocks().get(0);
        assertEquals("Values", block.name());
        assertEquals("buffer", block.storage());
        assertEquals(0, block.set());
        assertEquals(1, block.binding());
        assertEquals(4, block.declaredPoint());
        assertTrue(lowered.contains("layout(set = 0, binding = 1"),
                () -> "block not seated at set 0 binding 1:\n" + lowered);

        // The sampler rides set 1, first seat.
        assertEquals(1, result.samplers().size());
        assertEquals(0, result.samplers().get(0).binding());
        assertTrue(lowered.contains("layout(set = 1, binding = 0) uniform sampler2D tex;"),
                () -> "sampler not seated at set 1 binding 0:\n" + lowered);

        assertCompiles(lowered, Shaderc.shaderc_compute_shader);
    }

    @Test
    void aStorageImageUniformIsListedAsAnImage() {
        Result result = ModGlslTranslator.translateComputeDirect("""
                #version 450
                layout(local_size_x = 1) in;
                uniform image2D img;
                void main() {
                    imageStore(img, ivec2(gl_GlobalInvocationID.xy), vec4(1.0));
                }
                """);
        assertTrue(result.ok(), () -> "compute lowering refused: " + result.failure());
        assertEquals(1, result.images().size());
        assertEquals("img", result.images().get(0).name());
        assertEquals("image2D", result.images().get(0).type());
        assertEquals(0, result.images().get(0).binding());
    }

    private static void assertCompiles(String source, int kind) {
        long compiler = Shaderc.shaderc_compiler_initialize();
        long options = Shaderc.shaderc_compile_options_initialize();
        long result = 0L;
        try {
            Shaderc.shaderc_compile_options_set_target_env(options, Shaderc.shaderc_target_env_vulkan,
                    Shaderc.shaderc_env_version_vulkan_1_2);
            result = Shaderc.shaderc_compile_into_spv(compiler, source, kind, "mod-program", "main", options);
            int status = Shaderc.shaderc_result_get_compilation_status(result);
            String log = Shaderc.shaderc_result_get_error_message(result);
            assertEquals(Shaderc.shaderc_compilation_status_success, status,
                    () -> "shaderc rejected the lowered stage: " + log + "\n" + source);
            assertTrue(Shaderc.shaderc_result_get_length(result) > 20);
        } finally {
            if (result != 0L) {
                Shaderc.shaderc_result_release(result);
            }
            Shaderc.shaderc_compile_options_release(options);
            Shaderc.shaderc_compiler_release(compiler);
        }
    }
}
