package org.soutalab.facet.vulkan.terrain.lane1;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.pack.SpirvReflection;
import org.soutalab.facet.vulkan.shader.ModShaderCompiler;

/**
 * The Lane 1 dynamic-light contract after CS-4: the vertex stages evaluate
 * the cluster grid over the camera-relative position (never an absolute
 * world position, whose float32 quantization displaced lights by whole
 * blocks at large coordinates), the asymmetric {@code + vec3(0.5)} sample
 * offset the pre-fix form baked in is gone, and the fragment stages measure
 * fog distance over the same relative position with the fogShape switch.
 * The earlier pin of the {@code + vec3(0.5)} form is abolished: it had
 * frozen the defect as the specification.
 */
class TerrainDynamicLightContractTest {

    @Test
    void bothVertexStreamsEvaluateTheLightGridCameraRelatively() {
        for (String source : List.of(Lane1Shaders.AXIS_VERTEX, Lane1Shaders.GENERAL_VERTEX)) {
            assertFalse(source.contains("+ vec3(0.5)"),
                    "the asymmetric half-block sample offset is removed (CS-4)");
            assertTrue(source.contains("fragDynamicLight = evaluateLights(d.section, local, relative);"),
                    "the vertex stage evaluates the grid from its section, local and relative terms");
            assertTrue(source.contains("fragRelativePos = relative;"),
                    "the vertex stage passes its camera-relative position to the fragment stage");
            var vertex = reflect(source, true);
            assertTrue(vertex.inputs().isEmpty(), "Terrain vertices are pulled from storage buffers");
            for (int binding : new int[]{4, 5}) {
                assertTrue(vertex.descriptors().stream().anyMatch(d -> d.set() == 0
                                && d.binding() == binding
                                && d.kind() == SpirvReflection.DescriptorKind.STORAGE_BUFFER),
                        "Terrain vertex stage reads LightGrid storage binding " + binding);
            }
            assertDynamicLightVarying(vertex.outputs());
            assertTrue(vertex.outputs().stream().anyMatch(v -> v.location() == 3
                            && v.vectorWidth() == 3 && v.floatingPoint()),
                    "Terrain passes the camera-relative position through location 3");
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

    @Test
    void terrainFragmentsMeasureFogOverTheRelativePositionWithTheShapeSwitch() {
        for (String source : List.of(Lane1Shaders.TERRAIN_FRAGMENT, Lane1Shaders.GENERAL_FRAGMENT,
                Lane1Shaders.TERRAIN_FRAGMENT_CAPTURE, Lane1Shaders.GENERAL_FRAGMENT_CAPTURE)) {
            assertTrue(source.contains("fragRelativePos"),
                    "the fragment stage reads the camera-relative position");
            assertTrue(source.contains("fog.fogShape"),
                    "the fragment stage honours the fog shape switch");
            assertFalse(source.contains("fogCameraPos"),
                    "the absolute camera position no longer rides the fog block (CS-4)");
            // Compiles end to end (the reflection call is the compile check).
            reflect(source, false);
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
