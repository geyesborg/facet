package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 127 under #1822: the sampler parameter queries probed their
 * ledgers twice on every recorded pname - {@code containsKey}, then
 * {@code get} - and the cross-ledger fallback probed a third time. Seat 62
 * left these readers on {@code containsKey} because the absent-vs-recorded
 * distinction is real here: a recorded int 0 shadows the float ledger for
 * the integer query, and a recorded 0.0f shadows the int ledger for the
 * float query. The get-first shape perf seat 125 used for
 * {@code TextureParameterRecord} keeps that distinction with one probe on
 * any non-zero answer: the ledgers' default return is 0 / 0.0f, so only a
 * zero answer needs {@code containsKey} to tell recorded from absent, and
 * the fallback ledger needs no distinction at all (an absent float rounds
 * to the same 0 a recorded 0.0f rounds to; an absent int reads the same 0
 * the float query falls back to). These tests pin the answers that must
 * not move, against the old containsKey-then-get model.
 */
class DirectGlSamplerCrossLedgerSingleProbeContractTest {

    private static final int GL_TEXTURE_MIN_FILTER = 0x2801;
    private static final int GL_TEXTURE_MAG_FILTER = 0x2800;
    private static final int GL_TEXTURE_MAX_ANISOTROPY = 0x84FE;
    private static final int GL_LINEAR = 0x2601;

    private static void assertBits(float expected, float actual, String what) {
        assertEquals(Float.floatToRawIntBits(expected), Float.floatToRawIntBits(actual),
                what + ": expected " + expected + " but got " + actual);
    }

    @Test
    void absentAndUnknownAnswerZeroOnBothSpellings() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int sampler = store.genSamplers();
        assertEquals(0, store.getSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER));
        assertBits(0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MIN_FILTER), "absent");
        assertEquals(0, store.getSamplerParameteri(987654, GL_TEXTURE_MIN_FILTER),
                "unknown sampler");
        assertBits(0f, store.getSamplerParameterf(987654, GL_TEXTURE_MIN_FILTER),
                "unknown sampler");
    }

    @Test
    void recordedValuesRoundTripAndShadowAcrossLedgers() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int sampler = store.genSamplers();

        store.samplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        store.samplerParameterf(sampler, GL_TEXTURE_MAX_ANISOTROPY, 4.0f);
        assertEquals(GL_LINEAR, store.getSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER));
        assertBits((float) GL_LINEAR,
                store.getSamplerParameterf(sampler, GL_TEXTURE_MIN_FILTER),
                "the int record answers the float query");
        assertBits(4.0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MAX_ANISOTROPY),
                "recorded float");
        assertEquals(4, store.getSamplerParameteri(sampler, GL_TEXTURE_MAX_ANISOTROPY),
                "the float record answers the integer query, rounded");

        // Rounding of the float fallback, including the extremes Math.round
        // saturates and NaN, which rounds to 0.
        float[] floats = {2.5f, -2.5f, 0.49f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        for (float value : floats) {
            store.samplerParameterf(sampler, GL_TEXTURE_MAG_FILTER, value);
            assertEquals(Math.round(value),
                    store.getSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER),
                    "float fallback rounds " + value);
            assertBits(value, store.getSamplerParameterf(sampler, GL_TEXTURE_MAG_FILTER),
                    "recorded float " + value);
        }

        // A recorded int 0 shadows the float ledger, and a recorded -0.0f
        // shadows the int ledger with its sign intact.
        store.samplerParameterf(sampler, GL_TEXTURE_MAG_FILTER, 2.5f);
        store.samplerParameteri(sampler, GL_TEXTURE_MAG_FILTER, 0);
        assertEquals(0, store.getSamplerParameteri(sampler, GL_TEXTURE_MAG_FILTER),
                "recorded int 0 must shadow the float record");
        store.samplerParameteri(sampler, GL_TEXTURE_MIN_FILTER, 7);
        store.samplerParameterf(sampler, GL_TEXTURE_MIN_FILTER, -0.0f);
        assertBits(-0.0f, store.getSamplerParameterf(sampler, GL_TEXTURE_MIN_FILTER),
                "recorded -0.0f must shadow the int record, sign intact");
        assertEquals(7, store.getSamplerParameteri(sampler, GL_TEXTURE_MIN_FILTER),
                "the shadowed int record still answers its own spelling");
    }

    @Test
    void randomLedgerStatesMatchContainsKeyModel() {
        DirectGlResourceStore store = new DirectGlRuntime().resourceStore;
        int sampler = store.genSamplers();
        DirectGlRecords.Sampler rec = store.samplers.get(sampler);
        int[] pnames = {GL_TEXTURE_MIN_FILTER, GL_TEXTURE_MAG_FILTER,
                GL_TEXTURE_MAX_ANISOTROPY, 0x813A, 0x813B};
        int[] intPool = {0, 1, -1, GL_LINEAR, Integer.MIN_VALUE, Integer.MAX_VALUE};
        float[] floatPool = {0.0f, -0.0f, 1.0f, 2.5f, -2.5f, Float.NaN,
                Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY};
        Map<Integer, Integer> intModel = new HashMap<>();
        Map<Integer, Float> floatModel = new HashMap<>();
        Random random = new Random(1822127L);
        for (int trial = 0; trial < 4000; trial++) {
            int pname = pnames[random.nextInt(pnames.length)];
            switch (random.nextInt(4)) {
                case 0 -> {
                    int value = intPool[random.nextInt(intPool.length)];
                    rec.intParams.put(pname, value);
                    intModel.put(pname, value);
                }
                case 1 -> {
                    float value = floatPool[random.nextInt(floatPool.length)];
                    rec.floatParams.put(pname, value);
                    floatModel.put(pname, value);
                }
                case 2 -> {
                    rec.intParams.remove(pname);
                    intModel.remove(pname);
                }
                default -> {
                    rec.floatParams.remove(pname);
                    floatModel.remove(pname);
                }
            }
            for (int query : pnames) {
                int expectedInt = intModel.containsKey(query)
                        ? intModel.get(query)
                        : floatModel.containsKey(query)
                                ? Math.round(floatModel.get(query)) : 0;
                assertEquals(expectedInt, store.getSamplerParameteri(sampler, query),
                        "trial " + trial + " int query 0x" + Integer.toHexString(query));
                float expectedFloat = floatModel.containsKey(query)
                        ? floatModel.get(query)
                        : intModel.containsKey(query) ? intModel.get(query) : 0f;
                assertBits(expectedFloat, store.getSamplerParameterf(sampler, query),
                        "trial " + trial + " float query 0x" + Integer.toHexString(query));
            }
        }
    }
}
