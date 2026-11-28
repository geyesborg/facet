package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The D11-b P1-4 fill contract: {@link WorldSectionSnapshot#fill} no longer pre-clears
 * the cell arrays (the scanner's loop overwrites every cell), so the one partial-write
 * array - {@code fluids}, written only for cells holding a logged fluid - carries the
 * burden of not leaking one fill's fluids into the next. The conditional clear (only
 * after a fill that wrote a fluid) is what this pin guards.
 */
class WorldSectionSnapshotTest {

    @Test
    void loggedFluidsAreClearedByTheNextFill() {
        WorldSectionSnapshot snap = new WorldSectionSnapshot();
        snap.fill(0, 0, 0);
        int cell = WorldSectionSnapshot.index(8, 8, 8);
        snap.setFluid(cell, 7);
        assertEquals(7, snap.fluidAt(cell));
        snap.fill(1, 0, 0);
        assertEquals(0, snap.fluidAt(cell),
                "a fluid written by one fill must not survive into the next section");
        // And the clear re-arms: a later fluid write is cleared again.
        snap.setFluid(cell, 3);
        snap.fill(2, 0, 0);
        assertEquals(0, snap.fluidAt(cell));
    }
}
