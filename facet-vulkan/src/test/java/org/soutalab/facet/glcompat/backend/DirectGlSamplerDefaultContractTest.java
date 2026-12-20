package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.SamplerParams;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The direct-GL converter's sampler state for a texture the guest never
 * parameterised must be GL's own initial state: LINEAR magnification,
 * NEAREST_MIPMAP_LINEAR minification, REPEAT wrap on every axis. The seat that
 * reads it ({@link DirectGlResourceStore#samplerParamsOf}) used to fall back
 * to 0x2703 LINEAR_MIPMAP_LINEAR - one value off the GL initial - and the
 * sink-side {@link SamplerParams#DEFAULT} encoded the same wrong value while
 * both doc comments already named NEAREST_MIPMAP_LINEAR; a fresh texture the
 * game only ever uploaded to was therefore sampled with a linear texel filter
 * where GL specifies nearest. These tests pin the initial state and its
 * neighbours: every settable min filter keeps its own decomposition, and the
 * defaults beside the min filter stay put.
 */
class DirectGlSamplerDefaultContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_TEXTURE_WRAP_S = 0x2802;
    private static final int GL_TEXTURE_WRAP_T = 0x2803;
    private static final int GL_TEXTURE_WRAP_R = 0x8072;
    private static final int GL_NEAREST = 0x2600;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_NEAREST_MIPMAP_NEAREST = 0x2700;
    private static final int GL_LINEAR_MIPMAP_NEAREST = 0x2701;
    private static final int GL_NEAREST_MIPMAP_LINEAR = 0x2702;
    private static final int GL_LINEAR_MIPMAP_LINEAR = 0x2703;
    private static final int GL_REPEAT = 0x2901;
    private static final int GL_CLAMP_TO_EDGE = 0x812F;
    private static final int GL_MIRRORED_REPEAT = 0x8370;

    private static int newBoundTexture(DirectGlResourceStore store) {
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        return texture;
    }

    private static void assertMinDecomposition(SamplerParams params, boolean minLinear,
                                               boolean mipmapEnabled, boolean mipmapLinear,
                                               String name) {
        assertEquals(minLinear, params.minLinear(), "minLinear for " + name);
        assertEquals(mipmapEnabled, params.mipmapEnabled(), "mipmapEnabled for " + name);
        assertEquals(mipmapLinear, params.mipmapLinear(), "mipmapLinear for " + name);
    }

    @Test
    void unsetSamplerParamsAreGlInitialState() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = newBoundTexture(store);

        SamplerParams params = DirectGlResourceStore.samplerParamsOf(store.textures.get(texture));
        assertTrue(params.magLinear(), "GL initial GL_TEXTURE_MAG_FILTER is LINEAR");
        assertMinDecomposition(params, false, true, true, "unset GL_TEXTURE_MIN_FILTER");
        assertEquals(GL_REPEAT, params.wrapS(), "GL initial GL_TEXTURE_WRAP_S is REPEAT");
        assertEquals(GL_REPEAT, params.wrapT(), "GL initial GL_TEXTURE_WRAP_T is REPEAT");
        assertEquals(GL_REPEAT, params.wrapR(), "GL initial GL_TEXTURE_WRAP_R is REPEAT");
    }

    @Test
    void sinkDefaultMatchesStoreFallbackAndExplicitInitial() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = newBoundTexture(store);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        // The sink-side seat a sampled image is created with must encode the same
        // initial state the store falls back to, or a texture the guest never
        // parameterised would be sampled one way before its first parameter push
        // and another way after.
        assertEquals(SamplerParams.DEFAULT, DirectGlResourceStore.samplerParamsOf(rec));

        // A guest that writes GL's initial values explicitly lands on the same
        // sampler state as a guest that never writes them.
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST_MIPMAP_LINEAR);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_REPEAT);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_REPEAT);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_R, GL_REPEAT);
        assertEquals(SamplerParams.DEFAULT, DirectGlResourceStore.samplerParamsOf(rec),
                "explicitly recorded GL initial values equal the absent-parameter fallback");
    }

    @Test
    void everyMinFilterValueKeepsItsOwnDecomposition() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = newBoundTexture(store);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        int[] filters = {GL_NEAREST, GL_LINEAR, GL_NEAREST_MIPMAP_NEAREST, GL_LINEAR_MIPMAP_NEAREST,
                GL_NEAREST_MIPMAP_LINEAR, GL_LINEAR_MIPMAP_LINEAR};
        boolean[] minLinear = {false, true, false, true, false, true};
        boolean[] mipmapEnabled = {false, false, true, true, true, true};
        boolean[] mipmapLinear = {false, false, false, false, true, true};
        for (int i = 0; i < filters.length; i++) {
            store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filters[i]);
            assertMinDecomposition(DirectGlResourceStore.samplerParamsOf(rec),
                    minLinear[i], mipmapEnabled[i], mipmapLinear[i],
                    "0x" + Integer.toHexString(filters[i]));
        }
    }

    @Test
    void setMagFilterAndWrapsStayHonoured() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = newBoundTexture(store);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_MIRRORED_REPEAT);
        store.textureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_WRAP_R, GL_CLAMP_TO_EDGE);
        SamplerParams params = DirectGlResourceStore.samplerParamsOf(rec);
        assertFalse(params.magLinear(), "recorded GL_NEAREST magnification stays non-linear");
        assertEquals(GL_CLAMP_TO_EDGE, params.wrapS());
        assertEquals(GL_MIRRORED_REPEAT, params.wrapT());
        assertEquals(GL_CLAMP_TO_EDGE, params.wrapR());

        // Setting one parameter never disturbs the unset neighbours: the min
        // filter fallback stays NEAREST_MIPMAP_LINEAR.
        assertMinDecomposition(params, false, true, true, "min filter unset beside set neighbours");
    }

    @Test
    void mirrorRecordAgreesOnTheSameGlInitial() {
        // Neighbour seat: the game-side texture parameter record answers the same
        // GL initial min filter the converter now falls back to, so a texture
        // served by either path keeps one filtering behaviour.
        assertEquals(GL_NEAREST_MIPMAP_LINEAR,
                org.soutalab.facet.vulkan.TextureParameterRecord.defaultValue(GL_TEXTURE_MIN_FILTER));
        assertEquals(GL_LINEAR,
                org.soutalab.facet.vulkan.TextureParameterRecord.defaultValue(GL_TEXTURE_MAG_FILTER));
        assertEquals(GL_REPEAT,
                org.soutalab.facet.vulkan.TextureParameterRecord.defaultValue(GL_TEXTURE_WRAP_S));
    }
}
