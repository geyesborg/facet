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
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The compute fog-shim strip runs through shared compiled patterns
 * now: stripUnusedFogShim recompiled its three constant patterns on
 * every compute lowering through String.replaceAll, and scanned the
 * whole source three times even when no iris_Fog literal was present.
 * The pattern texts are unchanged and the substring guard only rules
 * the case every pattern already required the literal for, so an
 * unreferenced shim still strips and compiles, a shim-free source
 * still lowers untouched, a source that references fog is still
 * refused rather than silently stripped, and repeated compiles
 * through the shared patterns agree.
 */
class PackFogShimStripPatternContractTest {

    private static final String FOG_SHIM = """
            uniform float iris_FogDensity;
            uniform float iris_FogStart;
            uniform float iris_FogEnd;
            uniform vec4 iris_FogColor;
            struct iris_FogParameters {vec4 color;float density;float start;float end;float scale;};
            iris_FogParameters iris_Fog = iris_FogParameters(iris_FogColor, iris_FogDensity, iris_FogStart, iris_FogEnd, iris_FogEnd > iris_FogStart ? 1.0f / (iris_FogEnd - iris_FogStart) : 0.0f);
            """;

    private static Map<String, NamedDescriptorBinding> byName(
            PackSpirvCompiler.CompiledProgram compiled) {
        return compiled.namedBindings().stream()
                .collect(Collectors.toMap(NamedDescriptorBinding::name, Function.identity()));
    }

    private static String computeSource(String shim, String mainBody) {
        return "#version 450\n"
                + "layout(local_size_x = 1, local_size_y = 1) in;\n"
                + shim
                + "layout(rgba8) uniform writeonly image2D imgOut;\n"
                + "void main() {\n"
                + mainBody
                + "}\n";
    }

    @Test
    void unreferencedFogShimStripsAndCompiles() {
        String glsl = computeSource(FOG_SHIM, "    imageStore(imgOut, ivec2(0), vec4(1.0));\n");
        for (int i = 0; i < 2; i++) {
            PackSpirvCompiler.CompiledProgram compiled =
                    PackSpirvCompiler.SHADERC.compileCompute("fog-shim-unused", glsl, null);
            assertNotNull(compiled);
            Map<String, NamedDescriptorBinding> named = byName(compiled);
            assertEquals(1, named.size(), "only the image is named: " + named.keySet());
            assertEquals(0, named.get("imgOut").binding());
            assertEquals(DescriptorBindingPlan.Kind.STORAGE_IMAGE,
                    named.get("imgOut").kind());
        }
    }

    @Test
    void shimFreeSourceLowersUntouched() {
        String glsl = computeSource("", "    imageStore(imgOut, ivec2(0), vec4(1.0));\n");
        PackSpirvCompiler.CompiledProgram compiled =
                PackSpirvCompiler.SHADERC.compileCompute("fog-shim-absent", glsl, null);
        assertNotNull(compiled);
        Map<String, NamedDescriptorBinding> named = byName(compiled);
        assertEquals(1, named.size(), "only the image is named: " + named.keySet());
        assertEquals(0, named.get("imgOut").binding());
    }

    @Test
    void referencedFogIsRefusedNotStripped() {
        String glsl = computeSource(FOG_SHIM,
                "    imageStore(imgOut, ivec2(0), iris_Fog.color);\n");
        assertThrows(RuntimeException.class,
                () -> PackSpirvCompiler.SHADERC.compileCompute("fog-shim-used", glsl, null));
    }
}
