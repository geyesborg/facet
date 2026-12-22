package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.terrain.lane1.Lane1Shaders;

/**
 * q-facet-v040-2443: the general NO_DYNLIGHT cutout stage fetches its tiled
 * branch through an explicit isotropic LOD (textureLod) instead of
 * textureGrad. The q-2462 pricing leg put the fetch+discard seat at
 * 348us / 23.3% of the 1491us cutout pass; the gradient form makes the
 * driver price both derivative vectors (and any anisotropy bookkeeping)
 * per quad, while this stage's atlas sampler is isotropic in practice.
 * The LOD is the standard rho = max(|dPdx|, |dPdy|) texel footprint, so
 * mip selection matches the implicit form up to the anisotropy term.
 */
class CutoutExplicitLodContractTest {

    @Test
    void generalNoDynLightCutoutUsesExplicitLodFetch() {
        String src = Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT;
        assertTrue(src.contains("texel = textureLod(atlas, uv, lod);"), src);
        assertTrue(src.contains("float lod = clamp(log2(max(rho, 1.0)), 0.0, 16.0);"), src);
        assertFalse(src.contains("textureGrad("), src);
        // The alpha test and the untiled branch are production behaviour and stay.
        assertTrue(src.contains("if (texel.a < fog.alphaCutoff) discard;"), src);
        assertTrue(src.contains("texel = texture(atlas, fragAtlasUv);"), src);
    }

    @Test
    void fp16VariantKeepsExplicitLodFetch() {
        String src = Lane1Shaders.fp16NoDynLightFragment(Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT);
        assertTrue(src.contains("texel = f16vec4(textureLod(atlas, uv, lod));"), src);
    }

    @Test
    void nofetchDiagnosticStillStripsTheFetch() {
        String variant = Lane1Shaders.cutoutFragDiagFragment(
                Lane1Shaders.GENERAL_FRAGMENT_NO_DYNLIGHT, "nofetch");
        assertFalse(variant.contains("textureLod("), variant);
        assertFalse(variant.contains("discard;"), variant);
    }
}
