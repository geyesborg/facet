package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

import org.junit.jupiter.api.Test;

/**
 * Indexed blend state contract (q-1163): the capture table used to no-op
 * glBlendFuncSeparatei/glBlendEquationi/glBlendEquationSeparatei, so even buffer 0 -
 * the one attachment this renderer has - silently kept the previous factors. Buffer 0
 * must land on the live fields exactly like the unindexed calls, and buffers beyond 0
 * must be recorded (answerable per buffer) instead of vanishing or leaking into
 * buffer 0's state.
 */
final class DirectGlIndexedBlendContractTest {

    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int ONE = 1;
    private static final int ZERO = 0;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MIN = 0x8007;
    private static final int MAX = 0x8008;

    @Test
    void bufferZeroIndexedCallsLandOnTheLiveFields() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO},
                tracker.blendFuncForBuffer(0));
        tracker.blendEquationSeparatei(0, FUNC_SUBTRACT, MIN);
        assertArrayEquals(new int[]{FUNC_SUBTRACT, MIN}, tracker.blendEquationForBuffer(0));
    }

    @Test
    void beyondBufferZeroIsRecordedWithoutTouchingBufferZero() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendEquation(FUNC_ADD);
        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        tracker.blendEquationSeparatei(2, MAX, FUNC_SUBTRACT);
        assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO},
                tracker.blendFuncForBuffer(0));
        assertArrayEquals(new int[]{ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA},
                tracker.blendFuncForBuffer(2));
        assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker.blendEquationForBuffer(0));
        assertArrayEquals(new int[]{MAX, FUNC_SUBTRACT}, tracker.blendEquationForBuffer(2));
        // A buffer nobody wrote follows buffer 0, as GL's initial per-buffer state does.
        assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(3));
        assertArrayEquals(tracker.blendEquationForBuffer(0), tracker.blendEquationForBuffer(3));
    }
}
