package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.transform.FacetTerrainFetch;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1Shaders;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The WATER-02 shader pins: both terrain vertex-colour producers - the built-in Lane 1
 * shaders and the pack fetch headers that mirror them - take the vertex colour's alpha
 * from the quad record's baked alpha byte (axis: {@code PackedAxisQuad}, split - the
 * low seven bits in word 3's flags byte and the top bit at word 0 bit 29; general: the
 * {@code GeneralQuad} shade word's bits 8..15) instead of hardcoding 1.0, which
 * crushed the translucency of every quad whose baker wrote a real alpha (Forge fluid
 * models, mod bakers).
 */
class TerrainVertexAlphaShaderContractTest {

    @Test
    void lane1AxisVertexDecodesBakedAlpha() {
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains(
                        "float alpha = float(((q.w >> 25) & 127u) | (((q.x >> 29) & 1u) << 7u)) / 255.0;"),
                "axis vertex must decode the split alpha byte (word3 low bits + word0 bit 29)");
        assertTrue(Lane1Shaders.AXIS_VERTEX.contains(
                        "fragColor = vec4(tint * shade * aoFactor, alpha);"),
                "axis vertex must emit the decoded alpha");
        assertFalse(Lane1Shaders.AXIS_VERTEX.contains(
                        "fragColor = vec4(tint * shade * aoFactor, 1.0);"),
                "axis vertex must not hardcode alpha 1.0");
    }

    @Test
    void lane1GeneralVertexDecodesBakedAlpha() {
        assertTrue(Lane1Shaders.GENERAL_VERTEX.contains(
                        "float alpha = float((shadeWord >> 8) & 255) / 255.0;"),
                "general vertex must decode the alpha byte from the shade word");
        assertTrue(Lane1Shaders.GENERAL_VERTEX.contains(
                        "fragColor = vec4(tint * aoFactor * shade, alpha);"),
                "general vertex must emit the decoded alpha");
        assertFalse(Lane1Shaders.GENERAL_VERTEX.contains(
                        "fragColor = vec4(tint * aoFactor * shade, 1.0);"),
                "general vertex must not hardcode alpha 1.0");
    }

    @Test
    void packAxisFetchDecodesBakedAlpha() {
        String header = FacetTerrainFetch.headerGlsl(false);
        assertTrue(header.contains("float alpha = float(((q.w >> 25) & 127u) | (((q.x >> 29) & 1u) << 7u)) / 255.0;"),
                "pack axis fetch must decode the split alpha byte (word3 low bits + word0 bit 29)");
        assertTrue(header.contains("facet_Color = vec4(tint * shade * aoFactor, alpha);"),
                "pack axis fetch must emit the decoded alpha");
        assertFalse(header.contains("facet_Color = vec4(tint * shade * aoFactor, 1.0);"),
                "pack axis fetch must not hardcode alpha 1.0");
    }

    @Test
    void packGeneralFetchDecodesBakedAlpha() {
        String header = FacetTerrainFetch.headerGlsl(true);
        assertTrue(header.contains("float alpha = float((shadeWord >> 8) & 255) / 255.0;"),
                "pack general fetch must decode the alpha byte from the shade word");
        assertTrue(header.contains("facet_Color = vec4(tint * aoFactor * shade, alpha);"),
                "pack general fetch must emit the decoded alpha");
        assertFalse(header.contains("facet_Color = vec4(tint * aoFactor * shade, 1.0);"),
                "pack general fetch must not hardcode alpha 1.0");
    }
}
