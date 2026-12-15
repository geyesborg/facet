package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    private static final int GL_BLEND = 0x0BE2;

    @Test
    void uniformStateCarriesNoPerAttachmentForm() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.enable(GL_BLEND);
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        assertTrue(tracker.perAttachmentBlend().isEmpty());
    }

    @Test
    void bufferZeroOnlyBlendExceptionIsNotADeviation() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.enablei(GL_BLEND, 0);
        assertTrue(tracker.perAttachmentBlend().isEmpty(),
                "an indexed exception for buffer 0 alone is the uniform state");
        tracker.enablei(GL_BLEND, 2);
        assertEquals(8, tracker.perAttachmentBlend().size(),
                "an indexed exception beyond buffer 0 raises the form");
        // The unindexed form broadcasts and ends the deviation.
        tracker.enable(GL_BLEND);
        assertTrue(tracker.perAttachmentBlend().isEmpty());
        tracker.disablei(GL_BLEND, 1);
        assertEquals(8, tracker.perAttachmentBlend().size());
        tracker.disable(GL_BLEND);
        assertTrue(tracker.perAttachmentBlend().isEmpty());
    }

    @Test
    void uniformPerAttachmentAnswerAllocatesNothingPerDraw() {
        // pushExtendedState asks perAttachmentBlend() on every direct-GL
        // draw. Building two stream pipelines over the (usually empty)
        // indexed-exception sets allocated per draw even when the answer
        // was the uniform empty form.
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.enable(GL_BLEND);
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        long thread = Thread.currentThread().threadId();
        int draws = 100_000;
        long empty = 0;
        for (int i = 0; i < draws; i++) {
            empty += tracker.perAttachmentBlend().isEmpty() ? 1 : 0;
        }
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int i = 0; i < draws; i++) {
            empty += tracker.perAttachmentBlend().isEmpty() ? 1 : 0;
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertEquals(2L * draws, empty);
        assertTrue(allocated < 64 * 1024,
                "uniform perAttachmentBlend allocated " + allocated + " bytes over " + draws + " draws");
    }

    @Test
    void perBufferDeviationReachesTheSinkFormResolvedPerSlot() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.enable(GL_BLEND);
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendFuncSeparatei(2, ONE, ZERO, SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
        tracker.blendEquationSeparatei(2, MAX, FUNC_SUBTRACT);
        tracker.disablei(GL_BLEND, 1);
        var attachments = tracker.perAttachmentBlend();
        assertEquals(8, attachments.size());
        // Buffer 0 keeps the uniform state; buffer 1 only lost its enable.
        assertTrue(attachments.get(0).blendEnable());
        assertEquals(DirectGlStateTracker.blendFactor(SRC_ALPHA), attachments.get(0).srcRgb());
        assertFalse(attachments.get(1).blendEnable());
        assertEquals(DirectGlStateTracker.blendFactor(SRC_ALPHA), attachments.get(1).srcRgb());
        // Buffer 2 carries its own factors and equations, translated.
        assertTrue(attachments.get(2).blendEnable());
        assertEquals(DirectGlStateTracker.blendFactor(ONE), attachments.get(2).srcRgb());
        assertEquals(DirectGlStateTracker.blendFactor(SRC_ALPHA), attachments.get(2).srcAlpha());
        assertEquals(DirectGlStateTracker.blendOp(MAX), attachments.get(2).equationRgb());
        assertEquals(DirectGlStateTracker.blendOp(FUNC_SUBTRACT), attachments.get(2).equationAlpha());
        // A slot nobody wrote resolves like buffer 0, enable included.
        assertTrue(attachments.get(3).blendEnable());
        assertEquals(attachments.get(0).srcRgb(), attachments.get(3).srcRgb());
    }

    @Test
    void perBufferColorMaskReachesTheSinkFormAndBroadcastEndsIt() {
        // q-1224: glColorMaski beyond buffer 0 was recorded nowhere the pipeline
        // read, so that attachment wrote every channel regardless of the mask.
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.colorMask(true, false, false, true);
        tracker.colorMaski(2, false, true, false, false);
        assertEquals(0b1001, tracker.colorMaskForBuffer(0));
        assertEquals(0b0010, tracker.colorMaskForBuffer(2));
        assertEquals(0b1001, tracker.colorMaskForBuffer(3),
                "a buffer nobody wrote follows buffer 0");
        var attachments = tracker.perAttachmentBlend();
        assertEquals(8, attachments.size(), "a mask deviation alone raises the form");
        assertEquals(0b1001, attachments.get(0).colorWriteMask());
        assertEquals(0b0010, attachments.get(2).colorWriteMask());
        // An indexed buffer-0 write is not a broadcast: buffer 2's mask survives it.
        tracker.colorMaski(0, true, true, true, true);
        assertEquals(0b0010, tracker.colorMaskForBuffer(2));
        // The unindexed form sets every draw buffer, ending the deviation.
        tracker.colorMask(false, false, false, true);
        assertEquals(0b1000, tracker.colorMaskForBuffer(2));
        assertTrue(tracker.perAttachmentBlend().isEmpty());
    }

    @Test
    void unindexedSettersBroadcastAndEndPerBufferDeviations() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        tracker.blendFuncSeparatei(2, ONE, ZERO, ONE, ZERO);
        tracker.blendEquationSeparatei(2, MAX, MAX);
        // An indexed buffer-0 write is not a broadcast: buffer 2's sets survive it.
        tracker.blendFuncSeparatei(0, SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendEquationSeparatei(0, FUNC_SUBTRACT, FUNC_SUBTRACT);
        assertArrayEquals(new int[]{ONE, ZERO, ONE, ZERO}, tracker.blendFuncForBuffer(2));
        assertArrayEquals(new int[]{MAX, MAX}, tracker.blendEquationForBuffer(2));
        // The unindexed forms set every draw buffer, ending the deviations.
        tracker.blendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO);
        tracker.blendEquation(FUNC_ADD);
        assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(2));
        assertArrayEquals(new int[]{FUNC_ADD, FUNC_ADD}, tracker.blendEquationForBuffer(2));
        assertTrue(tracker.perAttachmentBlend().isEmpty());
    }
}
