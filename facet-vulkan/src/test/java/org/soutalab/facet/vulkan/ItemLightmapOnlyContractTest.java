package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The lightmap-only ITEM variant (item 29 (b)): an unlit ITEM batch offered inside a
 * light-map-enabled bracket - the first-person hand, where GVCR2 draws its gun with
 * lighting off - is modulated by the light map alone in real GL. The variant is selected
 * by a key flag the state hash never sets (the unit's enable state is a Facet hook's, not
 * a captured GL state), and its vertex shaders sample the light map at the record's
 * coordinate with no diffuse eval and no normal attribute.
 */
class ItemLightmapOnlyContractTest {

    private static Path findShader(String name) throws IOException {
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (int depth = 0; depth < 4 && dir != null; depth++) {
            Path candidate = dir.resolve("src/main/shaders").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            candidate = dir.resolve("facet-vulkan/src/main/shaders").resolve(name);
            if (Files.isRegularFile(candidate)) {
                return candidate;
            }
            dir = dir.getParent();
        }
        throw new IOException("shader not found from " + System.getProperty("user.dir") + ": " + name);
    }

    @Test
    void keyBitIsAnAcceptPathFlagTheHashNeverSets() {
        assertEquals(1L << 59, Lane2ImmediateRecorder.ITEM_LIGHTMAP_KEY_BIT);
        assertTrue((Lane2ImmediateRecorder.KEY_FLAG_BITS
                & Lane2ImmediateRecorder.ITEM_LIGHTMAP_KEY_BIT) != 0,
                "the folds must preserve the flag, so it belongs to the flag mask");
        assertEquals(0L, Lane2ImmediateRecorder.TOPOLOGY_KEY_BITS
                & Lane2ImmediateRecorder.ITEM_LIGHTMAP_KEY_BIT,
                "the topology mask stays the topology pair alone");
        int[] state = new int[16];
        state[8] = 0;
        assertEquals(0L, Lane2ImmediateRecorder.facet$stateKey(4, state)
                & Lane2ImmediateRecorder.ITEM_LIGHTMAP_KEY_BIT);
    }

    @Test
    void recordsVertexSamplesTheLightmapAndNothingElse() throws IOException {
        String shader = Files.readString(findShader("immediate_tex_color_lightmap_records.vert"));
        assertTrue(shader.contains("u_Lightmap"), "the variant must sample the light map");
        assertTrue(shader.contains("(record.u_LightCoordPad.xy + 8.0) / 256.0"),
                "the sample takes the record's coordinate with vanilla's +8 texel-centre bias");
        assertFalse(shader.contains("a_Normal"), "no diffuse eval: the normal is not an input");
        assertFalse(shader.contains("u_Ambient"), "no lighting payload in the record layout");
        assertTrue(shader.contains("layout(location = 5) flat out vec3 v_CombineColour"),
                "the lit fragment's combine varying is emitted, attenuated by the sample");
    }

    @Test
    void arrayVertexReadsBothIndicesFromTheRecord() throws IOException {
        String shader = Files.readString(findShader("immediate_tex_color_lightmap_array.vert"));
        assertTrue(shader.contains("floatBitsToInt(record.u_LightCoordPad.z)"),
                "the diffuse index rides at offset 216");
        assertTrue(shader.contains("floatBitsToInt(record.u_LightCoordPad.w)"),
                "the light-map index rides at offset 220");
        assertFalse(shader.contains("a_Normal"), "no diffuse eval: the normal is not an input");
    }

    @Test
    void shaderNamesInTheLoaderMatchTheFiles() throws IOException {
        assertEquals("immediate_tex_color_lightmap_records.vert",
                SpirvShaders.IMMEDIATE_TEX_COLOR_LIGHTMAP_RECORDS_VERTEX);
        assertEquals("immediate_tex_color_lightmap_array.vert",
                SpirvShaders.IMMEDIATE_TEX_COLOR_LIGHTMAP_ARRAY_VERTEX);
        assertTrue(Files.exists(findShader(SpirvShaders.IMMEDIATE_TEX_COLOR_LIGHTMAP_RECORDS_VERTEX)));
        assertTrue(Files.exists(findShader(SpirvShaders.IMMEDIATE_TEX_COLOR_LIGHTMAP_ARRAY_VERTEX)));
    }
}
