package org.soutalab.facet.shader.compiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

/**
 * Perf seat 185 (#1822), second-round audit: the compute descriptor scans
 * ran their whole-source regexes even on a source with no {@code uniform}
 * or {@code buffer} at all, which none of the patterns can match (each
 * spells its keyword literally). {@code contains} guards now skip the
 * scan for the absent kind. Every ruling after the guards is unchanged:
 * uniform-only, buffer-only, uniform-block and interleaved declarations
 * keep their names, kinds and spelled bindings, and identifiers that
 * merely contain the words ({@code uniformValue}, {@code bufferSize})
 * still declare nothing.
 */
class PackSpirvCompilerDescriptorGuardContractTest {

    private static Map<String, NamedDescriptorBinding> byName(
            PackSpirvCompiler.CompiledProgram compiled) {
        assertNotNull(compiled);
        return compiled.namedBindings().stream()
                .collect(Collectors.toMap(NamedDescriptorBinding::name, Function.identity()));
    }

    @Test
    void sourceWithoutEitherKeywordDeclaresNoDescriptors() {
        String glsl = """
                #version 450
                layout(local_size_x = 1) in;
                void main() {
                    float uniformValue = 1.0;
                    float bufferSize = uniformValue + 1.0;
                    if (bufferSize > 3.0) {
                        uniformValue = bufferSize;
                    }
                }
                """;
        Map<String, NamedDescriptorBinding> named =
                byName(PackSpirvCompiler.SHADERC.compileCompute("no-descriptors", glsl));
        assertTrue(named.isEmpty(), "no descriptors declared: " + named.keySet());
    }

    @Test
    void uniformOnlyAndBufferOnlyKeepTheirBindings() {
        String uniformOnly = """
                #version 450
                layout(local_size_x = 1) in;
                layout(set = 0, binding = 2) uniform sampler2D texIn;
                layout(set = 0, binding = 4, rgba8) uniform writeonly image2D imgOut;
                void main() {
                    imageStore(imgOut, ivec2(0), texture(texIn, vec2(0.0)));
                }
                """;
        Map<String, NamedDescriptorBinding> named =
                byName(PackSpirvCompiler.SHADERC.compileCompute("uniform-only", uniformOnly));
        assertEquals(2, named.size(), named.keySet().toString());
        assertEquals(2, named.get("texIn").binding());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, named.get("texIn").kind());
        assertEquals(4, named.get("imgOut").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, named.get("imgOut").kind());

        String bufferOnly = """
                #version 450
                layout(local_size_x = 1) in;
                layout(set = 0, binding = 1) buffer Data { float v; } data;
                void main() {
                    data.v = data.v + 1.0;
                }
                """;
        named = byName(PackSpirvCompiler.SHADERC.compileCompute("buffer-only", bufferOnly));
        assertEquals(1, named.size(), named.keySet().toString());
        assertEquals(1, named.get("data").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_BUFFER, named.get("data").kind());
    }

    @Test
    void uniformBlockAndInterleavedFormsAreUnchanged() {
        String glsl = """
                #version 450
                layout(local_size_x = 1) in;
                layout(set = 0, binding = 0) uniform Params { float scale; } params;
                layout(set = 0, binding = 1) buffer Data { float v; } data;
                layout(set = 0, binding = 2) uniform sampler2D texIn;
                layout(set = 0, binding = 3, rgba8) uniform writeonly image2D imgOut;
                void main() {
                    data.v = params.scale;
                    imageStore(imgOut, ivec2(0), texture(texIn, vec2(0.0)) * params.scale);
                }
                """;
        Map<String, NamedDescriptorBinding> named =
                byName(PackSpirvCompiler.SHADERC.compileCompute("interleaved", glsl));
        assertEquals(4, named.size(), named.keySet().toString());
        assertEquals(0, named.get("params").binding());
        assertEquals(DescriptorBindingPlan.Kind.UNIFORM_BUFFER, named.get("params").kind());
        assertEquals(1, named.get("data").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_BUFFER, named.get("data").kind());
        assertEquals(2, named.get("texIn").binding());
        assertEquals(3, named.get("imgOut").binding());
    }
}
