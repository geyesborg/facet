package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * An indexed write to draw buffer 0 ({@code glBlendFuncSeparatei(0, ...)},
 * {@code glBlendEquationSeparatei(0, ...)}, {@code glColorMaski(0, ...)}) changes buffer 0
 * only: GL keeps blend factors, equations and colour masks per draw buffer, and the indexed
 * forms address exactly the buffer they name. The tracker resolves a buffer nobody wrote
 * through buffer 0's live fields, so before this contract an indexed buffer-0 write moved
 * buffers 1..7 too, and the sink's per-attachment form stayed empty - every attachment of
 * an MRT target blended (or masked) like buffer 0. The tracker's own {@code enablei} /
 * {@code isEnabledIndexed} pair already keeps that distinction for {@code GL_BLEND}; these
 * tests hold the factor, equation and mask setters to the same semantics.
 */
final class DirectGlIndexedBufferZeroContractTest {

    private static final int ZERO = 0;
    private static final int ONE = 1;
    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int GL_BLEND = 0x0BE2;

    @Test
    void bufferZeroIndexedFactorsLeaveUnwrittenBuffersOnThePreviousFactors() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.enable(GL_BLEND);
        tracker.blendFunc(ONE, ZERO);
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ONE_MINUS_SRC_ALPHA);

        assertArrayEquals(new int[]{SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ONE_MINUS_SRC_ALPHA},
                tracker.blendFuncForBuffer(0));
        assertArrayEquals(new int[]{ONE, ZERO, ONE, ZERO}, tracker.blendFuncForBuffer(1),
                "glBlendFuncSeparatei(0, ...) must not move buffer 1");
        var attachments = tracker.perAttachmentBlend();
        assertEquals(8, attachments.size(),
                "buffers 0 and 1 now differ, so the sink must receive the per-attachment form");
        assertEquals(DirectGlStateTracker.blendFactor(SRC_ALPHA), attachments.get(0).srcRgb());
        assertEquals(DirectGlStateTracker.blendFactor(ONE), attachments.get(1).srcRgb());
        assertEquals(DirectGlStateTracker.blendFactor(ZERO), attachments.get(1).dstRgb());
    }

    @Test
    void bufferZeroIndexedEquationsLeaveUnwrittenBuffersOnThePreviousPair() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.blendEquation(FUNC_ADD);
        tracker.blendEquationSeparatei(0, FUNC_SUBTRACT, FUNC_SUBTRACT);

        assertArrayEquals(new int[]{FUNC_SUBTRACT, FUNC_SUBTRACT}, tracker.blendEquationForBuffer(0));
        assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker.blendEquationForBuffer(1));
        assertEquals(DirectGlStateTracker.blendOp(FUNC_ADD),
                tracker.perAttachmentBlend().get(1).equationRgb());
    }

    @Test
    void bufferZeroIndexedColourMaskLeavesUnwrittenBuffersOnThePreviousMask() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.colorMask(true, true, true, true);
        tracker.colorMaski(0, false, false, false, true);

        assertEquals(0b1000, tracker.colorMaskForBuffer(0));
        assertEquals(0b1111, tracker.colorMaskForBuffer(1));
        assertEquals(0b1111, tracker.perAttachmentBlend().get(1).colorWriteMask());
    }

    @Test
    void unchangedBufferZeroWriteKeepsTheUniformFormAndBroadcastEndsThePin() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendEquationSeparatei(0, FUNC_ADD, FUNC_ADD);
        tracker.colorMaski(0, true, true, true, true);
        assertTrue(tracker.perAttachmentBlend().isEmpty(),
                "a buffer-0 write that changes nothing is still the uniform state");

        tracker.blendFuncSeparatei(0, ONE, ZERO, ONE, ZERO);
        tracker.blendFunc(ONE, ONE);
        tracker.blendEquation(FUNC_ADD);
        tracker.colorMask(true, true, true, true);
        assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(1));
        assertTrue(tracker.perAttachmentBlend().isEmpty(),
                "the unindexed form sets every draw buffer and ends the deviation");
    }

    @Test
    void recordedBuffersAreNotOverwrittenByThePin() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        tracker.blendFunc(ONE, ZERO);
        tracker.blendFuncSeparatei(2, ZERO, ONE, ZERO, ONE);
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);

        assertArrayEquals(new int[]{ZERO, ONE, ZERO, ONE}, tracker.blendFuncForBuffer(2));
        assertArrayEquals(new int[]{ONE, ZERO, ONE, ZERO}, tracker.blendFuncForBuffer(3));
    }
}
