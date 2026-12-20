package org.soutalab.facet.glcompat.backend;

import it.unimi.dsi.fastutil.ints.Int2FloatOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * perfnext7: the texture and sampler parameter ledgers were boxed
 * {@code HashMap<Integer, Integer>} / {@code HashMap<Integer, Float>} even
 * though every key is a GL pname (all far outside the Integer cache) and every
 * value a plain int/float. They are written per parameter set and read back
 * per sink-texture creation ({@code samplerParamsOf} reads five entries) and
 * per parameter query, so each record and each read paid up to two boxings.
 * The ledgers are now primitive fastutil maps; the semantics that must not
 * move are the absent-vs-recorded distinctions: a sampler parameter recorded
 * as int 0 shadows a float record for the same pname (and a recorded 0f
 * shadows an int record), and an unrecorded pname answers 0 / 0f.
 */
class DirectGlTexSamplerParamsPrimitiveContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MAX_ANISOTROPY = 0x84FE;
    private static final int GL_LINEAR = 0x2601;
    private static final int GL_NEAREST = 0x2600;

    private static Object fieldOf(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    @Test
    void ledgersArePrimitiveAndSamplerAnswersPreserveAbsentVsRecorded() throws Exception {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;

        int sampler = store.genSamplers();
        DirectGlRecords.Sampler samplerRec = store.samplers.get(sampler);
        Object intLedger = fieldOf(samplerRec, "intParams");
        Object floatLedger = fieldOf(samplerRec, "floatParams");
        assertTrue(intLedger instanceof Int2IntOpenHashMap,
                "sampler intParams must be a primitive int-to-int map, got " + intLedger.getClass());
        assertTrue(floatLedger instanceof Int2FloatOpenHashMap,
                "sampler floatParams must be a primitive int-to-float map, got "
                        + floatLedger.getClass());
        Int2IntOpenHashMap samplerInts = (Int2IntOpenHashMap) intLedger;
        Int2FloatOpenHashMap samplerFloats = (Int2FloatOpenHashMap) floatLedger;

        // Absent answers 0 / 0f on both query spellings.
        assertEquals(0, store.getSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER));
        assertEquals(0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MIN_FILTER));
        assertFalse(samplerInts.containsKey(GL_TEXTURE_MIN_FILTER));

        // Plain records round-trip through both spellings.
        store.samplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        store.samplerParameterf(sampler, GL_TEXTURE_MAX_ANISOTROPY, 4.0f);
        assertEquals(GL_LINEAR, store.getSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER));
        assertEquals(4.0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MAX_ANISOTROPY));
        assertEquals(4, store.getSamplerParameteri(sampler, GL_TEXTURE_MAX_ANISOTROPY),
                "the float record answers the integer query, rounded");

        // A recorded int 0 shadows the float ledger for the same pname.
        store.samplerParameterf(sampler, GL_TEXTURE_MAG_FILTER, 2.5f);
        store.samplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, 0);
        assertEquals(0, store.getSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER),
                "recorded int 0 must shadow the float record");
        // And a recorded float 0f shadows the int ledger.
        store.samplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, 7);
        store.samplerParameterf(sampler, GL_TEXTURE_MIN_FILTER, 0f);
        assertEquals(0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MIN_FILTER),
                "recorded float 0f must shadow the int record");
        assertEquals(7, samplerInts.get(GL_TEXTURE_MIN_FILTER),
                "the shadowed int record itself is still in the ledger");
        assertEquals(0f, samplerFloats.get(GL_TEXTURE_MIN_FILTER));
    }

    @Test
    void textureLedgersArePrimitiveAndAnswersRoundTrip() throws Exception {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;

        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture texRec = store.textures.get(texture);
        Object intLedger = fieldOf(texRec, "intParams");
        Object floatLedger = fieldOf(texRec, "floatParams");
        assertTrue(intLedger instanceof Int2IntOpenHashMap,
                "texture intParams must be a primitive int-to-int map, got " + intLedger.getClass());
        assertTrue(floatLedger instanceof Int2FloatOpenHashMap,
                "texture floatParams must be a primitive int-to-float map, got "
                        + floatLedger.getClass());

        assertEquals(0, store.getTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER));
        assertEquals(0f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY));

        store.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY, 8.0f);
        assertEquals(GL_NEAREST, store.getTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER));
        assertEquals(GL_NEAREST,
                store.getTextureParameteri(texture, GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER));
        assertEquals(8.0f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY));

        // samplerParamsOf reads the GL initials for unset sampler pnames and the
        // recorded values for set ones, off the primitive ledger.
        org.soutalab.facet.core.glcompat.DirectGlVulkanSink.SamplerParams params =
                DirectGlResourceStore.samplerParamsOf(texRec);
        assertFalse(params.magLinear(), "recorded GL_NEAREST magnification stays non-linear");
        assertFalse(params.minLinear(),
                "unset minification falls back to NEAREST_MIPMAP_LINEAR: nearest texel fetch");
        assertTrue(params.mipmapEnabled(), "NEAREST_MIPMAP_LINEAR keeps the mip chain enabled");
        assertTrue(params.mipmapLinear(), "NEAREST_MIPMAP_LINEAR interpolates between mip levels");
    }
}
