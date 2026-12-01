package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.pack.SpirvReflection;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

class TerrainDynamicLightContractTest {

    @Test
    void bothVertexStreamsSampleTheLightGridAtTheirWorldPosition() {
        for (String source : List.of(Lane1Shaders.AXIS_VERTEX, Lane1Shaders.GENERAL_VERTEX)) {
            assertTrue(source.contains("fragDynamicLight = evaluateLights(worldPos + vec3(0.5));"),
                    "Both terrain vertex stages sample at the same world-space offset");
            var vertex = reflect(source, true);
            assertTrue(vertex.inputs().isEmpty(), "Terrain vertices are pulled from storage buffers");
            for (int binding : new int[]{4, 5}) {
                assertTrue(vertex.descriptors().stream().anyMatch(d -> d.set() == 0
                                && d.binding() == binding
                                && d.kind() == SpirvReflection.DescriptorKind.STORAGE_BUFFER),
                        "Terrain vertex stage reads LightGrid storage binding " + binding);
            }
            assertDynamicLightVarying(vertex.outputs());
        }
    }

    @Test
    void terrainFragmentsConsumeTheDynamicLightVaryingInBothCaptureModes() {
        for (String source : List.of(Lane1Shaders.TERRAIN_FRAGMENT, Lane1Shaders.GENERAL_FRAGMENT,
                Lane1Shaders.TERRAIN_FRAGMENT_CAPTURE, Lane1Shaders.GENERAL_FRAGMENT_CAPTURE)) {
            assertTrue(source.contains("light + fragDynamicLight"),
                    "The fragment lighting equation includes the dynamic light contribution");
            assertDynamicLightVarying(reflect(source, false).inputs());
        }
    }

    private static void assertDynamicLightVarying(List<SpirvReflection.InterfaceVariable> variables) {
        assertTrue(variables.stream().anyMatch(v -> v.location() == 4
                        && v.vectorWidth() == 3 && v.floatingPoint()),
                "Terrain passes dynamic RGB through location 4");
    }

    private static SpirvReflection.ModuleInfo reflect(String source, boolean vertex) {
        var spirv = ByteBuffer.wrap(ModShaderCompiler.compile(source, vertex))
                .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        int[] words = new int[spirv.remaining()];
        spirv.get(words);
        return SpirvReflection.reflect(words);
    }
}
