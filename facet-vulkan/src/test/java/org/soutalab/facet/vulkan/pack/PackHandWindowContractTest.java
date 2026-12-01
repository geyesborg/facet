package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the tail/hand window split (EXE-04): Iris defines
 * {@code depthtex2} as the scene depth before the hand is drawn, so the
 * translucent tail window - the part of the post-translucent scene the
 * snapshot includes - must exclude the hand, and the hand window must take
 * exactly the hand inputs. Together the two predicates partition the old
 * tail family: every input the tail used to consume is consumed by exactly
 * one of the two windows, and no other input joins either.
 */
class PackHandWindowContractTest {

    private static Lane2CaptureLedger.Input input(Lane2CaptureLedger.InputKind kind,
                                                  boolean translucent) {
        return new Lane2CaptureLedger.Input(1L, kind, translucent, true, 0, 4, 0, 0, true,
                Lane2CaptureLedger.SkySubStage.NONE, false);
    }

    /** The tail predicate as it stood before the split (the oracle). */
    private static boolean oldTail(Lane2CaptureLedger.Input input) {
        return input.window() == Lane2CaptureLedger.Window.TRANSLUCENT_TAIL
                || (input.window() == Lane2CaptureLedger.Window.ENTITIES && input.translucent());
    }

    @Test
    void handInputsGoToTheHandWindowOnly() {
        for (boolean translucent : new boolean[]{false, true}) {
            Lane2CaptureLedger.Input hand = input(Lane2CaptureLedger.InputKind.HAND, translucent);
            assertTrue(PackLane2Windows.isHandInput(hand),
                    "a hand input is a hand-window input (translucent=" + translucent + ")");
            assertFalse(PackLane2Windows.isTailInput(hand),
                    "a hand input never rides the tail window (translucent=" + translucent + ")");
        }
    }

    @Test
    void theTwoPredicatesPartitionTheOldTailFamily() {
        for (Lane2CaptureLedger.InputKind kind : Lane2CaptureLedger.InputKind.values()) {
            for (boolean translucent : new boolean[]{false, true}) {
                Lane2CaptureLedger.Input input = input(kind, translucent);
                boolean tail = PackLane2Windows.isTailInput(input);
                boolean hand = PackLane2Windows.isHandInput(input);
                assertFalse(tail && hand,
                        "no input is consumed by both windows: " + kind + "/" + translucent);
                assertEquals(oldTail(input), tail || hand,
                        "the split neither gains nor loses tail-family inputs: "
                                + kind + "/" + translucent);
            }
        }
    }

    @Test
    void nonHandTailKindsStayInTheTail() {
        for (Lane2CaptureLedger.InputKind kind : new Lane2CaptureLedger.InputKind[]{
                Lane2CaptureLedger.InputKind.PARTICLE, Lane2CaptureLedger.InputKind.CLOUD,
                Lane2CaptureLedger.InputKind.WEATHER, Lane2CaptureLedger.InputKind.WATER}) {
            for (boolean translucent : new boolean[]{false, true}) {
                assertTrue(PackLane2Windows.isTailInput(input(kind, translucent)),
                        kind + " stays in the tail (translucent=" + translucent + ")");
            }
        }
        assertTrue(PackLane2Windows.isTailInput(
                        input(Lane2CaptureLedger.InputKind.ENTITY, true)),
                "translucent entities stay in the tail");
        assertFalse(PackLane2Windows.isTailInput(
                        input(Lane2CaptureLedger.InputKind.ENTITY, false)),
                "opaque entities stay in the entities window, not the tail");
        assertFalse(PackLane2Windows.isTailInput(
                        input(Lane2CaptureLedger.InputKind.SKY, false)),
                "the sky stays in the sky window, not the tail");
    }
}
