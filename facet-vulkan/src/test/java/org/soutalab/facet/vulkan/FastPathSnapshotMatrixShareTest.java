package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * The vanilla fast path's snapshot matrices are shared with the previous taken batch's
 * when their values are equal, instead of cloned per offer. These tests run the
 * production reuse rule ({@link Lane2ImmediateRecorder#facet$reuseOrCopy}) and judge by
 * return identity and contents: an equal matrix reuses the cached array, a moved one gets
 * a fresh copy, and the caller's live matrix is never handed out, so a later write to it
 * cannot reach a snapshot that is already queued.
 */
class FastPathSnapshotMatrixShareTest {

    private static float[] ortho() {
        float[] m = new float[16];
        m[0] = 2.0f / 854.0f;
        m[5] = -2.0f / 480.0f;
        m[10] = -2.0f / 2000.0f;
        m[12] = -1.0f;
        m[13] = 1.0f;
        m[14] = -1.0f;
        m[15] = 1.0f;
        return m;
    }

    @Test
    @DisplayName("an equal matrix reuses the previous snapshot's array")
    void equalMatrixReusesCachedArray() {
        float[] live = ortho();
        float[] first = Lane2ImmediateRecorder.facet$reuseOrCopy(null, live);
        assertNotSame(live, first, "the first capture is a copy, not the live matrix");
        assertArrayEquals(live, first);
        float[] second = Lane2ImmediateRecorder.facet$reuseOrCopy(first, live);
        assertSame(first, second, "an unchanged projection keeps the cached array");
    }

    @Test
    @DisplayName("a moved matrix gets a fresh copy and leaves the cached array untouched")
    void movedMatrixCopies() {
        float[] live = ortho();
        float[] cached = Lane2ImmediateRecorder.facet$reuseOrCopy(null, live);
        float[] before = cached.clone();
        live[12] += 3.0f;
        float[] next = Lane2ImmediateRecorder.facet$reuseOrCopy(cached, live);
        assertNotSame(cached, next, "a translated model view must not reuse the old array");
        assertNotSame(live, next, "the copy is never the live matrix");
        assertArrayEquals(live, next);
        assertArrayEquals(before, cached, "the earlier snapshot's array keeps its values");
    }

    @Test
    @DisplayName("the comparison is bit-exact: -0.0 and 0.0 are different matrices")
    void comparisonIsBitExact() {
        float[] live = ortho();
        float[] cached = Lane2ImmediateRecorder.facet$reuseOrCopy(null, live);
        live[4] = -0.0f;
        float[] next = Lane2ImmediateRecorder.facet$reuseOrCopy(cached, live);
        assertNotSame(cached, next, "a sign-of-zero change is a change, as the clone it replaces preserved it");
        assertEquals(Float.floatToRawIntBits(-0.0f), Float.floatToRawIntBits(next[4]));
    }

    @Test
    @DisplayName("the pre-transformed snapshot's model view is the identity")
    void preTransformedIdentity() {
        float[] identity = new float[16];
        identity[0] = 1.0f;
        identity[5] = 1.0f;
        identity[10] = 1.0f;
        identity[15] = 1.0f;
        assertArrayEquals(identity, Lane2ImmediateRecorder.FAST_PATH_IDENTITY,
                "the shared identity matches the per-offer array it replaces");
    }
}
