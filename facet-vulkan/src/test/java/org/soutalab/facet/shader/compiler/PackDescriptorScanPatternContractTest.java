/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;

import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * The compute descriptor scans run through shared compiled patterns
 * now: scanDescriptorSpans recompiled its three large constant
 * patterns on every compute lowering, declSpanOf recompiled the
 * binding-number pattern per descriptor span, and
 * scanComputeDeclarations recompiled its declaration pattern on every
 * named-binding read. The pattern texts are unchanged, so descriptor
 * spans, spelled bindings and the name table rule exactly as before
 * across the sampler, image, buffer-block and prefixed-qualifier
 * forms, and repeated compiles through the shared patterns agree.
 */
class PackDescriptorScanPatternContractTest {

    private static Map<String, NamedDescriptorBinding> byName(
            PackSpirvCompiler.CompiledProgram compiled) {
        return compiled.namedBindings().stream()
                .collect(Collectors.toMap(NamedDescriptorBinding::name, Function.identity()));
    }

    private static final String SAMPLER_IMAGE_BUFFER = """
            #version 450
            layout(local_size_x = 1, local_size_y = 1) in;
            uniform sampler2D texIn;
            layout(rgba8) uniform writeonly image2D imgOut;
            buffer Data { float v; };
            void main() {
                vec4 c = texture(texIn, vec2(0.0));
                v = c.r;
                imageStore(imgOut, ivec2(0), c);
            }
            """;

    @Test
    void samplerImageAndBufferTakeBindingsInOrder() {
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute(
                        "descriptor-scan-order", SAMPLER_IMAGE_BUFFER, null);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(3, named.size(), "sampler + image + buffer are all named: " + named.keySet());
        assertEquals(0, named.get("texIn").binding());
        assertEquals(DescriptorBindingPlan.Kind.COMBINED_IMAGE_SAMPLER, named.get("texIn").kind());
        assertEquals(1, named.get("imgOut").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, named.get("imgOut").kind());
        assertEquals(2, named.get("Data").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_BUFFER, named.get("Data").kind());
    }

    @Test
    void spelledBufferBindingIsKept() {
        String glsl = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1) in;
                uniform sampler2D texIn;
                layout(rgba8) uniform writeonly image2D imgOut;
                layout(std430, binding = 5) writeonly buffer Data { float v; };
                void main() {
                    vec4 c = texture(texIn, vec2(0.0));
                    v = c.r;
                    imageStore(imgOut, ivec2(0), c);
                }
                """;
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("descriptor-scan-bound", glsl, null);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(3, named.size(), "sampler + image + buffer are all named: " + named.keySet());
        assertEquals(0, named.get("texIn").binding());
        assertEquals(1, named.get("imgOut").binding());
        // The spelled binding is read off the layout by the shared
        // binding-number pattern, so it survives the scan unchanged.
        assertEquals(5, named.get("Data").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_BUFFER, named.get("Data").kind());
    }

    @Test
    void prefixedQualifierImagesTakeBindingsAndNames() {
        String glsl = """
                #version 450
                layout(local_size_x = 1, local_size_y = 1, local_size_z = 1) in;
                writeonly uniform image3D floodfill_img;
                writeonly uniform image3D floodfill_img_copy;
                void main() {
                    imageStore(floodfill_img, ivec3(0), vec4(0.0));
                    imageStore(floodfill_img_copy, ivec3(0), vec4(1.0));
                }
                """;
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("descriptor-scan-prefixed", glsl, null);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(2, named.size(), "both prefixed images are named: " + named.keySet());
        assertEquals(0, named.get("floodfill_img").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE, named.get("floodfill_img").kind());
        assertEquals(1, named.get("floodfill_img_copy").binding());
        assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                named.get("floodfill_img_copy").kind());
    }

    @Test
    void repeatedCompilesThroughSharedPatternsAgree() {
        var first = PackSpirvCompiler.SHADERC.compileCompute(
                "descriptor-scan-repeat", SAMPLER_IMAGE_BUFFER, null);
        assertNotNull(first);
        for (int i = 0; i < 2; i++) {
            var again = PackSpirvCompiler.SHADERC.compileCompute(
                    "descriptor-scan-repeat", SAMPLER_IMAGE_BUFFER, null);
            assertNotNull(again);
            assertEquals(first.namedBindings(), again.namedBindings());
        }
    }
}
