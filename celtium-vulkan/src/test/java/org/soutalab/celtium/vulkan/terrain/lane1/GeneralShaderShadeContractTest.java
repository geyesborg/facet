package org.soutalab.celtium.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.celtium.core.geometry.GeneralQuad;
import org.soutalab.celtium.vulkan.shader.ModShaderCompiler;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The L-1b contract (Neon culling review, 2026-11-29; ledger R-116): the
 * general vertex shader applies the vanilla directional shade derived from
 * the quad's packed normal, the same table the axis path bakes into every
 * PackedAxisQuad (TerrainDirs.SHADE: DOWN 0.5, UP 1.0, NORTH/SOUTH 0.8,
 * WEST/EAST 0.6). Before the fix the general path emitted
 * {@code fragColor = vec4(tint, 1.0)} - no shade at all - so general-path
 * surfaces (grass_side among them) sat a full shade step off their axis-path
 * neighbours. The shade selection runs on the GPU, so the table is pinned
 * here by transcribing the shader's selection exactly and evaluating it
 * against the vanilla table; the source pins keep the transcription honest.
 */
class GeneralShaderShadeContractTest {

    /** The shader's generalShade selection, transcribed. */
    private static float generalShade(int normalPacked) {
        float nx = GeneralQuad.unpackNormalComponent(normalPacked, 0);
        float ny = GeneralQuad.unpackNormalComponent(normalPacked, 10);
        float nz = GeneralQuad.unpackNormalComponent(normalPacked, 20);
        float ax = Math.abs(nx);
        float ay = Math.abs(ny);
        float az = Math.abs(nz);
        if (ax >= ay && ax >= az) {
            if (ax < 0.01f) {
                return 1.0f;
            }
            return 153f / 255f;
        }
        if (ay >= az) {
            return (ny > 0 ? 255f : 128f) / 255f;
        }
        return 204f / 255f;
    }

    @Test
    void generalVertexCompilesToSpirV() {
        assertTrue(ModShaderCompiler.available(),
                "shaderc must be available in test runtime: " + ModShaderCompiler.unavailableReason());
        byte[] words = ModShaderCompiler.compile(Lane1Shaders.GENERAL_VERTEX, true);
        assertTrue(words != null && words.length > 4, "the general vertex shader compiles");
        int magic = java.nio.ByteBuffer.wrap(words)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt(0);
        assertEquals(0x07230203, magic, "the compiled module carries the SPIR-V magic word");
    }

    @Test
    void shadeSelectionIsInTheShader() {
        String shader = Lane1Shaders.GENERAL_VERTEX;
        assertTrue(shader.contains("float generalShade(int normalPacked) {"),
                "the general vertex shader carries the shade selection");
        assertTrue(shader.contains("return 153.0 / 255.0;"),
                "west/east shade is TerrainDirs.SHADE 153 over 255");
        assertTrue(shader.contains("return (ny > 0.0 ? 255.0 : 128.0) / 255.0;"),
                "up/down shades are TerrainDirs.SHADE 255 / 128 over 255");
        assertTrue(shader.contains("return 204.0 / 255.0;"),
                "north/south shade is TerrainDirs.SHADE 204 over 255");
        assertTrue(shader.contains(
                        "fragColor = vec4(tint * aoFactor * generalShade(normalPacked), 1.0);"),
                "the shade multiplies the tint into fragColor, beside the corner AO factor");
    }

    @Test
    void shadeTableMatchesVanillaDirectionalShade() {
        // Indexed by TerrainDirs direction: DOWN, UP, NORTH, SOUTH, WEST, EAST.
        float[][] normals = {
                {0, -1, 0}, {0, 1, 0}, {0, 0, -1}, {0, 0, 1}, {-1, 0, 0}, {1, 0, 0}};
        int[] shadeBytes = {128, 255, 204, 204, 153, 153};
        for (int dir = 0; dir < 6; dir++) {
            float[] n = normals[dir];
            float shade = generalShade(GeneralQuad.packNormal(n[0], n[1], n[2]));
            assertEquals(shadeBytes[dir] / 255f, shade, 1e-6f,
                    "direction " + dir + " takes the vanilla directional shade");
        }
    }

    @Test
    void diagonalNormalTakesTheXShadeAndDegenerateNormalTakesNone() {
        // A cross quad's diagonal normal: |nx| == |nz| ties break to X, the
        // convention the mesher's light sampling used - shade 0.6, not 0.8.
        assertEquals(153f / 255f,
                generalShade(GeneralQuad.packNormal(0.7071f, 0, 0.7071f)), 1e-6f,
                "a diagonal normal takes the west/east shade");
        assertEquals(1.0f, generalShade(GeneralQuad.packNormal(0, 0, 0)), 1e-6f,
                "a degenerate normal takes no shade");
    }
}
