/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.PackStateBucket;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * The (program, bucket) pipeline-cache keying of the state-variant wiring
 * (q-facet-v040-0487): while specialization is disabled the bucket
 * contributes nothing - legacy cache keys stay bit-identical - and while
 * enabled every distinct bucket keys distinctly, including CLEAR (bucket 0
 * must not alias the disabled contribution's shape by accident: it mixes a
 * non-zero multiple).
 */
class PackStateBucketKeyTest {

    @Test
    void disabledBucketContributesNothing() {
        assertEquals(0L, PackFrameExecutor.stateBucketKeyMix(false, PackStateBucket.CLEAR));
        assertEquals(0L, PackFrameExecutor.stateBucketKeyMix(false, PackStateBucket.RAIN));
        assertEquals("", PackFrameExecutor.stateBucketKeySuffix(false, PackStateBucket.RAIN));
    }

    @Test
    void enabledBucketsKeyDistinctly() {
        long clear = PackFrameExecutor.stateBucketKeyMix(true, PackStateBucket.CLEAR);
        long rain = PackFrameExecutor.stateBucketKeyMix(true, PackStateBucket.RAIN);
        long wet = PackFrameExecutor.stateBucketKeyMix(true,
                PackStateBucket.RAIN | PackStateBucket.WETNESS);
        assertNotEquals(0L, clear);
        assertNotEquals(clear, rain);
        assertNotEquals(rain, wet);
        assertEquals("#state0", PackFrameExecutor.stateBucketKeySuffix(true, PackStateBucket.CLEAR));
        assertEquals("#state1", PackFrameExecutor.stateBucketKeySuffix(true, PackStateBucket.RAIN));
    }
}
