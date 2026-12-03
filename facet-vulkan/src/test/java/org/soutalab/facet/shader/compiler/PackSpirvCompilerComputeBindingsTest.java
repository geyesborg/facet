package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.PackExecutionPlan.PackUniformLayout;
import org.soutalab.facet.vulkan.pack.SpirvReflection;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Compute descriptor naming (NEON-PACK-DIAGNOSIS T1-4b, the VUID-00344
 * family): the executor lays a compute program's descriptors out by the
 * SPIR-V-reflected {@code layout(binding = N)} numbers, so the name table
 * must carry those same numbers. The previous scan renumbered declarations
 * from 0 grouped by category (samplers, then images, then buffers), which
 * silently re-pointed names at other descriptors whenever a source declared
 * its descriptors interleaved or qualified them explicitly.
 */
class PackSpirvCompilerComputeBindingsTest {

    private static Map<String, NamedDescriptorBinding> byName(
            PackSpirvCompiler.CompiledProgram compiled) {
        return compiled.namedBindings().stream()
                .collect(Collectors.toMap(NamedDescriptorBinding::name, Function.identity()));
    }

    @Test
    void interleavedDeclarationsKeepTheirReflectedBindings() {
        String glsl = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1) in;
                layout(set = 0, binding = 0, rgba8) uniform writeonly image2D imgOut;
                layout(set = 0, binding = 1) uniform sampler2D texIn;
                layout(set = 0, binding = 2) buffer Data { float v; } data;
                layout(set = 0, binding = 3) uniform sampler2D texAux;
                void main() {
                    vec4 c = texture(texIn, vec2(0.0)) + texture(texAux, vec2(0.0));
                    imageStore(imgOut, ivec2(0), c + vec4(data.v));
                }
                """;
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("pairing", glsl);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(4, named.size(), "every declared descriptor is named: " + named.keySet());
        assertEquals(0, named.get("imgOut").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, named.get("imgOut").kind());
        assertEquals(1, named.get("texIn").binding());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, named.get("texIn").kind());
        assertEquals(2, named.get("data").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_BUFFER, named.get("data").kind());
        assertEquals(3, named.get("texAux").binding());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, named.get("texAux").kind());
    }

    @Test
    void sparseExplicitBindingsPairByNumberNotByPosition() {
        // The production compiler requires explicit layout(binding = ...)
        // on every descriptor; the numbers need not be contiguous, and the
        // name table must take the reflected number of each declaration,
        // never its position among its own kind.
        String glsl = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1) in;
                layout(set = 0, binding = 0) uniform sampler2D firstTex;
                layout(set = 0, binding = 2, rgba8) uniform writeonly image2D outImg;
                layout(set = 0, binding = 5) uniform sampler2D secondTex;
                void main() {
                    vec4 c = texture(firstTex, vec2(0.0)) + texture(secondTex, vec2(0.0));
                    imageStore(outImg, ivec2(0), c);
                }
                """;
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("sparse", glsl);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(3, named.size(), "every declared descriptor is named: " + named.keySet());
        assertEquals(0, named.get("firstTex").binding());
        assertEquals(2, named.get("outImg").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, named.get("outImg").kind());
        assertEquals(5, named.get("secondTex").binding());
    }

    @Test
    void foldedUniformBlockPreservesExtensionDirectivesAfterVersion() {
        // R-272 / BH20-C2: folded FacetPackUniforms must land at the first folded
        // loose uniform's position (after #version and any #extension lines), never
        // between #version and #extension.
        String glsl = """
                #version 450 core
                #extension GL_ARB_shading_language_420pack : enable
                layout(local_size_x = 1, local_size_y = 1) in;
                layout(rgba8) uniform writeonly image2D outImg;
                uniform float viewWidth;
                void main() {
                    imageStore(outImg, ivec2(0), vec4(viewWidth, 0.0, 0.0, 1.0));
                }
                """;
        PackUniformLayout layout = new PackUniformLayout(java.util.List.of(
                new PackUniformLayout.UniformField("viewWidth", PackUniformLayout.UniformType.FLOAT, 0, 4, 0)),
                16);
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("bh20_c2_ext", glsl, layout);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(0, named.get("outImg").binding());
        assertEquals(1, named.get("FacetPackUniforms").binding());
        assertEquals(DescriptorBindingPlan.Kind.UNIFORM_BUFFER, named.get("FacetPackUniforms").kind());
    }

    @Test
    void deadEliminationKeepsNamesOnTheirSpelledBindings() {
        // The Run 4-2 seat (PACK42-SEATS-2026-12-03 seat 2,
        // VUID-vkCmdDispatch-viewType-07752 / -format-07753):
        // Complementary's shadowcomp includes a shared header declaring two
        // dozen-plus sampler2D it never reads, ahead of the 3D samplers and
        // images its colored-lighting path actually uses. The optimizer
        // deletes the unused declarations from the SPIR-V, so reflection
        // describes five descriptors where the source declares thirty -
        // and a positional pairing then names binding 25's usampler3D
        // "colortex0", binding a 2D view against a 3D declaration. The
        // lowered source spells every binding, so the name table must be
        // read off the spelled numbers, never off positions.
        StringBuilder glsl = new StringBuilder("""
                #version 450
                layout(local_size_x = 1, local_size_y = 1) in;
                """);
        for (int i = 0; i < 25; i++) {
            glsl.append("layout(set = 0, binding = ").append(i)
                    .append(") uniform sampler2D colortex").append(i).append(";\n");
        }
        glsl.append("""
                layout(set = 0, binding = 25) uniform usampler3D voxel_sampler;
                layout(set = 0, binding = 26) uniform sampler3D floodfill_sampler;
                layout(set = 0, binding = 27) uniform sampler3D floodfill_sampler_copy;
                layout(set = 0, binding = 28, rgba16f) uniform writeonly image3D floodfill_img;
                layout(set = 0, binding = 29, rgba16f) uniform writeonly image3D floodfill_img_copy;
                void main() {
                    uvec4 v = texture(voxel_sampler, vec3(0.0));
                    vec4 f = texture(floodfill_sampler, vec3(0.0))
                            + texture(floodfill_sampler_copy, vec3(0.0));
                    imageStore(floodfill_img, ivec3(0), f);
                    imageStore(floodfill_img_copy, ivec3(0), vec4(v));
                }
                """);
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("dead-elimination", glsl.toString());
        assertNotNull(compiled);
        // The premise, pinned rather than assumed: the optimizer really
        // did delete the 25 unused samplers, so reflection describes five
        // descriptors, not thirty. If a future compiler stops eliminating
        // them this fails loudly instead of passing vacuously.
        assertEquals(5, SpirvReflection.reflect(
                        PackSpirvCompiler.computeWords(compiled)).descriptors().size(),
                "the unused samplers are eliminated from the module");
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(5, named.size(), "only the surviving descriptors are named: "
                + named.keySet());
        assertEquals(25, named.get("voxel_sampler").binding());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER,
                named.get("voxel_sampler").kind());
        assertEquals(26, named.get("floodfill_sampler").binding());
        assertEquals(27, named.get("floodfill_sampler_copy").binding());
        assertEquals(28, named.get("floodfill_img").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                named.get("floodfill_img").kind());
        assertEquals(29, named.get("floodfill_img_copy").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                named.get("floodfill_img_copy").kind());
    }
}
