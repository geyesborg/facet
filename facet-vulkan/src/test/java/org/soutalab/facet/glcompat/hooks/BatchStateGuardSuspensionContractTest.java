package org.soutalab.facet.glcompat.hooks;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The suspension counter is the guard's whole state, and both readers
 * ({@code isSuspended} and the drain path) test it against zero. An
 * unmatched resume used to drive it negative, so the guard read as
 * suspended for good and no deferred-geometry drain ever ran again;
 * wrapping the counter past {@code Integer.MAX_VALUE} landed in the
 * same negative state. Both are refused without moving the counter,
 * while paired and nested suspend/resume keep working.
 */
class BatchStateGuardSuspensionContractTest {

    private static Field suspendedField() throws Exception {
        Field field = BatchStateGuard.class.getDeclaredField("suspended");
        field.setAccessible(true);
        return field;
    }

    /** Runs {@code body} from a known counter value, restoring the captured one after. */
    private static void withCounter(int start, ThrowingRunnable body) throws Exception {
        Field field = suspendedField();
        int captured = field.getInt(null);
        Runnable capturedFlush = BatchStateGuard.flush;
        Runnable capturedDrawFlush = BatchStateGuard.drawFlush;
        try {
            field.setInt(null, start);
            body.run();
        } finally {
            field.setInt(null, captured);
            BatchStateGuard.flush = capturedFlush;
            BatchStateGuard.drawFlush = capturedDrawFlush;
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }

    @Test
    void anUnmatchedResumeIsRefusedAndMovesNoState() throws Exception {
        withCounter(0, () -> {
            assertFalse(BatchStateGuard.isSuspended(), "unsuspended at the start");
            assertThrows(IllegalStateException.class, BatchStateGuard::resume,
                    "resume without a suspend is refused");
            assertEquals(0, suspendedField().getInt(null),
                    "the refused resume moves no state");
            assertFalse(BatchStateGuard.isSuspended(),
                    "the guard does not read as suspended after the refusal");
            // A later balanced pair still returns to unsuspended, which
            // the old negative counter never did.
            BatchStateGuard.suspend();
            assertTrue(BatchStateGuard.isSuspended(), "suspend still suspends");
            BatchStateGuard.resume();
            assertFalse(BatchStateGuard.isSuspended(),
                    "the balanced pair returns to unsuspended");
        });
    }

    @Test
    void aSecondResumeAfterABalancedPairIsRefused() throws Exception {
        withCounter(0, () -> {
            BatchStateGuard.suspend();
            BatchStateGuard.resume();
            assertThrows(IllegalStateException.class, BatchStateGuard::resume,
                    "the extra resume is refused");
            assertEquals(0, suspendedField().getInt(null),
                    "the refused extra resume moves no state");
            assertFalse(BatchStateGuard.isSuspended(), "still unsuspended");
        });
    }

    @Test
    void nestedSuspensionsNeedEveryResume() throws Exception {
        withCounter(0, () -> {
            BatchStateGuard.suspend();
            BatchStateGuard.suspend();
            BatchStateGuard.resume();
            assertTrue(BatchStateGuard.isSuspended(),
                    "one resume of two suspensions stays suspended");
            BatchStateGuard.resume();
            assertFalse(BatchStateGuard.isSuspended(),
                    "the last resume unsuspends");
        });
    }

    @Test
    void suspendingPastTheLargestCountIsRefusedAndMovesNoState() throws Exception {
        withCounter(Integer.MAX_VALUE, () -> {
            assertTrue(BatchStateGuard.isSuspended(), "suspended at the largest count");
            assertThrows(IllegalStateException.class, BatchStateGuard::suspend,
                    "the wrapping suspend is refused");
            assertEquals(Integer.MAX_VALUE, suspendedField().getInt(null),
                    "the refused suspend moves no state");
            BatchStateGuard.resume();
            assertEquals(Integer.MAX_VALUE - 1, suspendedField().getInt(null),
                    "resume from the largest count still works");
        });
    }
}
