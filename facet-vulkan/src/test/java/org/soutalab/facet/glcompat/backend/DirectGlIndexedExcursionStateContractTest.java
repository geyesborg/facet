package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;

/**
 * Indexed GL state is excursion-local: Lane 2 carries only scalar render state, so
 * {@code syncFromRegister} must drop every indexed enable exception and per-buffer
 * blend/mask record left by the previous excursion and rebuild the scalar broadcast
 * from the freshly seeded enables. Without this, an excursion that wrote
 * {@code glEnablei}/{@code glDisablei}/{@code glBlendFuncSeparatei}/
 * {@code glBlendEquationSeparatei}/{@code glColorMaski} behind a clean Lane 2 register
 * leaked its indexed state into the next excursion's draws and sink push.
 */
final class DirectGlIndexedExcursionStateContractTest {

    private static final int GL_BLEND = 0x0BE2;
    private static final int GL_DEPTH_TEST = 0x0B71;
    private static final int ZERO = 0;
    private static final int ONE = 1;
    private static final int SRC_ALPHA = 0x0302;
    private static final int ONE_MINUS_SRC_ALPHA = 0x0303;
    private static final int FUNC_ADD = 0x8006;
    private static final int FUNC_SUBTRACT = 0x800A;
    private static final int MAX = 0x8008;

    @Test
    void indexedStateDoesNotSurviveAnExcursionBoundary() {
        DirectGlStateTracker tracker = new DirectGlRuntime().stateTracker;
        try (LightStateRegister first = new LightStateRegister();
                LightStateRegister second = new LightStateRegister()) {
            tracker.syncFromRegister(first);

            // Excursion 1 writes indexed and per-buffer deviations on top of scalar state.
            tracker.enable(GL_BLEND);
            tracker.disablei(GL_BLEND, 1);
            tracker.enablei(GL_BLEND, 2);
            tracker.disablei(GL_DEPTH_TEST, 3);
            tracker.blendFuncSeparate(ONE, ZERO, ONE, ZERO);
            tracker.blendFuncSeparatei(1, SRC_ALPHA, ONE_MINUS_SRC_ALPHA,
                    SRC_ALPHA, ONE_MINUS_SRC_ALPHA);
            tracker.blendEquationSeparatei(1, FUNC_SUBTRACT, MAX);
            tracker.colorMask(true, true, true, true);
            tracker.colorMaski(1, false, false, false, false);
            tracker.syncToRegister(first);

            assertTrue(tracker.isEnabledIndexed(GL_BLEND, 2));
            assertFalse(tracker.isEnabledIndexed(GL_BLEND, 1));
            assertFalse(tracker.isEnabledIndexed(GL_DEPTH_TEST, 3));
            assertEquals(8, tracker.perAttachmentBlend().size());

            // Excursion 2 starts from Lane 2's clean scalar register: blend off, depth on.
            second.setKey(RenderStateKey.DEFAULT);
            tracker.syncFromRegister(second);

            assertFalse(tracker.getBoolean(GL_BLEND));
            assertFalse(tracker.isEnabledIndexed(GL_BLEND, 0));
            assertFalse(tracker.isEnabledIndexed(GL_BLEND, 1),
                    "an indexed disable exception from the previous excursion must not survive");
            assertFalse(tracker.isEnabledIndexed(GL_BLEND, 2),
                    "an indexed enable exception from the previous excursion must not survive");
            assertFalse(tracker.isEnabledIndexed(GL_BLEND, 3),
                    "a scalar enable broadcast from the previous excursion must not survive");
            assertTrue(tracker.isEnabledIndexed(GL_DEPTH_TEST, 3),
                    "the seeded scalar depth enable must broadcast to indexed slots again");

            assertTrue(tracker.perAttachmentBlend().isEmpty(),
                    "no indexed deviation may remain after the excursion boundary");
            assertArrayEquals(tracker.blendFuncForBuffer(0), tracker.blendFuncForBuffer(1));
            assertArrayEquals(tracker.blendEquationForBuffer(0), tracker.blendEquationForBuffer(1));
            assertEquals(tracker.colorMaskForBuffer(0), tracker.colorMaskForBuffer(1));
            assertArrayEquals(new int[] {ONE, ZERO, ONE, ZERO}, tracker.blendFuncForBuffer(1));
            assertArrayEquals(new int[] {FUNC_ADD, FUNC_ADD}, tracker.blendEquationForBuffer(1));
            assertEquals(0b1111, tracker.colorMaskForBuffer(1));
        }
    }
}
