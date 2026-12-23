package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the two-park second-slot wiring (q-facet-v040-2587). The 2586 split showed
 * the single park slot was overwritten by the intervening B close, so an A-B-A opening
 * always compared against B and died at the key gate. This test executes the production
 * selection function ({@link GuiAbaMergeGate#selectReopenPark}) over the park sequence an
 * A-B-A alternation produces and judges by its return values; no source scanning.
 */
final class GuiAbaSecondSlotParkContractTest {

    /** One parked group's key, as the recorder parks it on close. */
    private record Park(int formatId, int texture, long stateKey) {
        boolean matches(int formatId, int texture, long stateKey) {
            return GuiAbaMergeGate.keyMatches(this.formatId, this.texture, this.stateKey,
                    formatId, texture, stateKey);
        }
    }

    @Test
    void abaOpeningSelectsThePreviousPark() {
        // A closes and parks; B closes and parks (newest = B, previous = A); A is offered again.
        Park a = new Park(3, 7, 11L);
        Park b = new Park(4, 9, 12L);
        int selected = GuiAbaMergeGate.selectReopenPark(
                b.matches(a.formatId(), a.texture(), a.stateKey()),
                a.matches(a.formatId(), a.texture(), a.stateKey()));
        assertEquals(1, selected, "the A of A-B-A is the previous park, not the just-closed B");
    }

    @Test
    void justClosedParkStillWinsWhenItMatches() {
        Park a = new Park(3, 7, 11L);
        Park b = new Park(4, 9, 12L);
        int selected = GuiAbaMergeGate.selectReopenPark(
                b.matches(b.formatId(), b.texture(), b.stateKey()),
                a.matches(b.formatId(), b.texture(), b.stateKey()));
        assertEquals(0, selected);
    }

    @Test
    void unrelatedOpeningSelectsNoPark() {
        Park a = new Park(3, 7, 11L);
        Park b = new Park(4, 9, 12L);
        int selected = GuiAbaMergeGate.selectReopenPark(
                b.matches(8, 1, 99L), a.matches(8, 1, 99L));
        assertEquals(-1, selected);
    }
}
