package org.soutalab.facet.impl.util;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * The sprites queued for stitching are cleared as soon as a drain starts. When
 * waiting on one sprite failed, the queue used to keep every sprite, and the next
 * load of the same atlas stitched the stale ones again.
 */
class PendingStitchDrainContractTest {

    @Test
    void drainsInOrderAndAddsOnlyTheSpritesThatLoaded() throws Throwable {
        List<String> pending = new ArrayList<>(List.of("a", "b", "c"));
        List<String> stitched = new ArrayList<>();

        PendingStitchDrain.drain(pending, s -> !s.equals("b"), stitched::add);

        assertEquals(List.of("a", "c"), stitched);
        assertTrue(pending.isEmpty());
    }

    @Test
    void aFailureWhileWaitingStillEmptiesTheQueue() {
        List<String> pending = new ArrayList<>(List.of("a", "b", "c"));
        List<String> stitched = new ArrayList<>();

        IllegalStateException failure = assertThrows(IllegalStateException.class, () ->
                PendingStitchDrain.drain(pending, s -> {
                    if (s.equals("b")) {
                        throw new IllegalStateException("load failed");
                    }
                    return true;
                }, stitched::add));

        assertEquals("load failed", failure.getMessage());
        assertEquals(List.of("a"), stitched);
        assertTrue(pending.isEmpty(), "the unprocessed sprites must not survive into the next load");
    }

    @Test
    void theNextLoadIsNotContaminatedByTheFailedOne() {
        List<String> pending = new ArrayList<>(List.of("old1", "old2"));
        assertThrows(Error.class, () -> PendingStitchDrain.drain(pending, s -> {
            throw new Error("boom");
        }, s -> { }));

        pending.add("new");
        List<String> stitched = new ArrayList<>();
        assertDoesNotThrowDrain(pending, stitched);

        assertEquals(List.of("new"), stitched);
    }

    private static void assertDoesNotThrowDrain(List<String> pending, List<String> stitched) {
        try {
            PendingStitchDrain.drain(pending, s -> true, stitched::add);
        } catch (Throwable t) {
            throw new AssertionError(t);
        }
    }

    @Test
    void aCheckedFailureIsWrappedLikeBefore() {
        List<String> pending = new ArrayList<>(List.of("a"));

        RuntimeException wrapped = assertThrows(RuntimeException.class, () ->
                PendingStitchDrain.drain(pending, s -> {
                    throw new Exception("checked");
                }, s -> { }));

        assertEquals("checked", wrapped.getCause().getMessage());
        assertTrue(pending.isEmpty());
    }
}
