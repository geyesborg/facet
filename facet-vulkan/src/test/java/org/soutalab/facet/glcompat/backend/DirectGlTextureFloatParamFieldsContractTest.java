package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.SamplerParams;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Second-round perf audit seat 62 under #1822: {@code samplerParamsOf}
 * read the four float sampler parameters (min/max LOD, LOD bias, max
 * anisotropy) through four {@code floatParams} map probes on every
 * sampler-parameter forward. The four known pnames now live in fields on
 * the texture record with a presence mask, so the forward reads fields;
 * every other pname keeps the primitive float ledger. These tests pin
 * the answers that must not move across every writer route (scalar,
 * DSA and vector spellings, int and float forms): last write wins across
 * spellings, a recorded NaN / -0 stays bit-exact and distinct from never
 * set, unknown pnames round-trip through the ledger, and the int mirror
 * of a float write still rounds.
 */
class DirectGlTextureFloatParamFieldsContractTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_TEXTURE_MIN_LOD = 0x813A;
    private static final int GL_TEXTURE_MAX_LOD = 0x813B;
    private static final int GL_TEXTURE_LOD_BIAS = 0x8501;
    private static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;

    private static void assertBits(float expected, float actual, String what) {
        assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual),
                what + ": expected " + expected + " but got " + actual);
    }

    @Test
    void knownFloatPnamesLandInFieldsNotTheLedger() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_MIN_LOD, -2.5f);
        store.textureParameterf(texture, GL_TEXTURE_2D, GL_TEXTURE_MAX_LOD, 7.25f);
        store.texParameterfv(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, FloatBuffer.wrap(new float[]{0.5f}));
        store.textureParameterfv(texture, GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT,
                FloatBuffer.wrap(new float[]{8.0f}));

        assertEquals(0xF, rec.floatParamMask, "all four presence bits set");
        assertFalse(rec.floatParams.containsKey(GL_TEXTURE_MIN_LOD),
                "known pnames no longer enter the ledger");
        SamplerParams params = DirectGlResourceStore.samplerParamsOf(rec);
        assertBits(-2.5f, params.minLod(), "minLod");
        assertBits(7.25f, params.maxLod(), "maxLod");
        assertBits(0.5f, params.lodBias(), "lodBias");
        assertBits(8.0f, params.maxAnisotropy(), "maxAnisotropy");
        assertBits(-2.5f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MIN_LOD), "query");
        assertBits(8.0f, store.getTextureParameterf(texture, GL_TEXTURE_2D,
                GL_TEXTURE_MAX_ANISOTROPY_EXT), "DSA query");
    }

    @Test
    void intSpellingWritesTheSameFieldAndLastWriteWins() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, 2.5f);
        assertEquals(3, store.getTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS),
                "float write mirrors rounded into the int ledger");
        store.texParameteri(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, -1);
        assertBits(-1.0f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS),
                "int spelling overwrites the float field");
        store.textureParameteriv(texture, GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT,
                IntBuffer.wrap(new int[]{4}));
        assertBits(4.0f, DirectGlResourceStore.samplerParamsOf(rec).maxAnisotropy(),
                "DSA vector int spelling lands in the field");
        store.texParameteriv(GL_TEXTURE_2D, GL_TEXTURE_MIN_LOD, IntBuffer.wrap(new int[]{-3}));
        assertBits(-3.0f, DirectGlResourceStore.samplerParamsOf(rec).minLod(),
                "vector int spelling lands in the field");
    }

    @Test
    void recordedNanAndSignedZeroStayDistinctFromUnset() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        SamplerParams unset = DirectGlResourceStore.samplerParamsOf(rec);
        assertBits(-1000.0f, unset.minLod(), "unset minLod initial");
        assertBits(1000.0f, unset.maxLod(), "unset maxLod initial");
        assertBits(0.0f, unset.lodBias(), "unset bias initial");
        assertBits(1.0f, unset.maxAnisotropy(), "unset anisotropy initial");
        assertBits(0f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS),
                "absent query answers 0f");

        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, Float.NaN);
        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_MIN_LOD, -0.0f);
        assertTrue(Float.isNaN(DirectGlResourceStore.samplerParamsOf(rec).lodBias()),
                "recorded NaN is not the unset initial");
        assertBits(-0.0f, DirectGlResourceStore.samplerParamsOf(rec).minLod(),
                "recorded -0 keeps its sign");
        assertTrue(Float.isNaN(store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS)),
                "recorded NaN query");
    }

    @Test
    void unknownPnamesKeepTheLedger() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture rec = store.textures.get(texture);

        store.texParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, 3.5f);
        store.textureParameterf(texture, GL_TEXTURE_2D, 0x9999, -1.25f);
        assertEquals(0, rec.floatParamMask, "unknown pnames set no field bit");
        assertBits(3.5f, store.getTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER),
                "unknown pname round-trips");
        assertBits(-1.25f, store.getTextureParameterf(texture, GL_TEXTURE_2D, 0x9999),
                "unknown DSA pname round-trips");
        assertBits(0f, store.getTexParameterf(GL_TEXTURE_2D, 0x9998),
                "absent unknown pname answers 0f");
        store.texParameterf(GL_TEXTURE_2D, 0x9998, Float.NaN);
        assertTrue(Float.isNaN(store.getTexParameterf(GL_TEXTURE_2D, 0x9998)),
                "recorded NaN unknown pname answers as recorded");
    }

    @Test
    void randomWritesMatchLedgerModel() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int texture = store.genTextures();
        store.bindTexture(GL_TEXTURE_2D, texture);
        DirectGlRecords.Texture rec = store.textures.get(texture);
        int[] pnames = {GL_TEXTURE_MIN_LOD, GL_TEXTURE_MAX_LOD, GL_TEXTURE_LOD_BIAS,
                GL_TEXTURE_MAX_ANISOTROPY_EXT, GL_TEXTURE_MAG_FILTER, 0x9999};
        float[] pool = {0.0f, -0.0f, 1.0f, -1000.0f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, 2.5f};
        java.util.Map<Integer, Float> model = new java.util.HashMap<>();
        Random random = new Random(18226262L);
        for (int trial = 0; trial < 4000; trial++) {
            int pname = pnames[random.nextInt(pnames.length)];
            if (random.nextBoolean()) {
                float value = pool[random.nextInt(pool.length)];
                store.texParameterf(GL_TEXTURE_2D, pname, value);
                model.put(pname, value);
            } else {
                int value = random.nextInt(21) - 10;
                store.textureParameteri(texture, GL_TEXTURE_2D, pname, value);
                // The int spelling mirrors into the float seat only for the
                // four float sampler pnames; other pnames keep their float.
                if (pname == GL_TEXTURE_MIN_LOD || pname == GL_TEXTURE_MAX_LOD
                        || pname == GL_TEXTURE_LOD_BIAS
                        || pname == GL_TEXTURE_MAX_ANISOTROPY_EXT) {
                    model.put(pname, (float) value);
                }
            }
            for (int query : pnames) {
                float expected = model.getOrDefault(query, 0f);
                assertBits(expected, store.getTexParameterf(GL_TEXTURE_2D, query),
                        "trial " + trial + " pname 0x" + Integer.toHexString(query));
            }
            SamplerParams params = DirectGlResourceStore.samplerParamsOf(rec);
            assertBits(model.getOrDefault(GL_TEXTURE_MIN_LOD, -1000.0f), params.minLod(),
                    "trial " + trial + " sampler minLod");
            assertBits(model.getOrDefault(GL_TEXTURE_MAX_ANISOTROPY_EXT, 1.0f),
                    params.maxAnisotropy(), "trial " + trial + " sampler anisotropy");
        }
    }
}
