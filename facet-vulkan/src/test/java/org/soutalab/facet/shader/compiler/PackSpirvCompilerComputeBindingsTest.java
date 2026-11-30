package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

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
}
