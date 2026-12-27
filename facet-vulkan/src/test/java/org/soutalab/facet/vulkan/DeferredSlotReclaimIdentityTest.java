package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #6861: a frame slot confirmed directly (the begin-deferred wait or a device-idle settle)
 * leaves its deferred entry queued until the next poll or settle reclaims it. If the slot is then
 * reused and a newer submission B is queued on it, the old entry A's reclaim callback must not
 * confirm B: doing so clears B's deferred token, marks B reusable and resets/re-records its
 * command buffer while the GPU may still execute it.
 * <p>
 * The race is CPU-side state only, so this drives the production callback guard and scheduler
 * without a device.
 */
class DeferredSlotReclaimIdentityTest {

    @Test
    void staleReclaimAfterDirectConfirmAndResubmitLeavesTheNewerSlotIntact() throws Exception {
        Fixture fixture = new Fixture();
        long expectedA = fixture.scheduler.submitSequence() + 1L;
        long seqA = fixture.scheduler.noteSubmitted(0);
        assertEquals(expectedA, seqA, "the deferred submit captures the sequence bookkeeping stamps");
        long tokenA = 41L;
        fixture.coordinator.slotDeferredTokens[0] = tokenA;

        // A is confirmed directly by beginDeferredFrameIfEligible/settleGpu: its deferred entry
        // stays in context.deferredSubmits.
        fixture.scheduler.noteCompleted(0, seqA);
        fixture.coordinator.slotDeferredTokens[0] = 0L;

        // The slot is reused and B is submitted with its own token.
        long expectedB = fixture.scheduler.submitSequence() + 1L;
        long seqB = fixture.scheduler.noteSubmitted(0);
        assertEquals(expectedB, seqB);
        long tokenB = 42L;
        fixture.coordinator.slotDeferredTokens[0] = tokenB;
        assertTrue(fixture.coordinator.facet$deferredSlotConfirmationMatches(0, expectedB),
                "B's own callback still matches its submission");
        assertFalse(fixture.coordinator.facet$deferredSlotConfirmationMatches(0, expectedA),
                "A's callback no longer matches the slot now owned by B");

        Consumer<Boolean> staleReclaimA =
                lost -> fixture.coordinator.facet$noteDeferredSlotConfirmed(0, expectedA, lost.booleanValue());
        staleReclaimA.accept(false);

        assertTrue(fixture.scheduler.isPending(0), "stale A's callback must not confirm the executing B");
        assertEquals(seqB, fixture.scheduler.slotSubmitSequence(0), "B remains the slot's submission");
        assertEquals(tokenB, fixture.coordinator.slotDeferredTokens[0],
                "stale A's callback must not clear B's deferred token");
    }

    @Test
    void staleLostReclaimDoesNotApplyItsVerdictToTheNewerSubmission() throws Exception {
        Fixture fixture = new Fixture();
        long expectedA = fixture.scheduler.submitSequence() + 1L;
        long seqA = fixture.scheduler.noteSubmitted(1);
        assertEquals(expectedA, seqA);
        fixture.scheduler.noteCompleted(1, seqA);

        long expectedB = fixture.scheduler.submitSequence() + 1L;
        long seqB = fixture.scheduler.noteSubmitted(1);
        assertEquals(expectedB, seqB);
        long tokenB = 73L;
        fixture.coordinator.slotDeferredTokens[1] = tokenB;

        fixture.coordinator.facet$noteDeferredSlotConfirmed(1, expectedA, true);

        assertTrue(fixture.scheduler.isPending(1), "a stale lost verdict must not confirm B");
        assertEquals(seqB, fixture.scheduler.slotSubmitSequence(1));
        assertEquals(tokenB, fixture.coordinator.slotDeferredTokens[1]);
    }

    @Test
    void staleReclaimAfterDirectConfirmWithoutResubmitIsANoOp() throws Exception {
        Fixture fixture = new Fixture();
        long expectedA = fixture.scheduler.submitSequence() + 1L;
        long seqA = fixture.scheduler.noteSubmitted(0);
        assertEquals(expectedA, seqA);
        fixture.scheduler.noteCompleted(0, seqA);
        fixture.coordinator.slotDeferredTokens[0] = 0L;

        fixture.coordinator.facet$noteDeferredSlotConfirmed(0, expectedA, false);

        assertFalse(fixture.scheduler.isPending(0), "the directly confirmed slot stays confirmed");
        assertEquals(seqA, fixture.scheduler.slotSubmitSequence(0));
        assertEquals(0L, fixture.coordinator.slotDeferredTokens[0]);
    }

    private static final class Fixture {
        final FrameSubmissionScheduler scheduler = new FrameSubmissionScheduler();
        final FrameCoordinator coordinator = TestInstances.allocate(FrameCoordinator.class);

        Fixture() throws Exception {
            setField(this.coordinator, "scheduler", this.scheduler);
            setField(this.coordinator, "slotDeferredTokens", new long[FrameCoordinator.FRAME_SLOTS]);
        }
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = FrameCoordinator.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
