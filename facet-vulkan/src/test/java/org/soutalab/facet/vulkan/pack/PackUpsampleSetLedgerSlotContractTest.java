/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The ledger's slot table is frozen at construction and {@code acquire} indexes
 * it by slot, but nothing checked the slot (or the slot count) against that
 * table: a slot past the last one died as a bare array-index error naming
 * neither the slot nor the table size, a zero-slot ledger constructed fine and
 * then failed every acquire the same way, and a negative slot count died as an
 * unnamed array-size error. Refuse all three where the table is built or
 * indexed, moving no state; the sole caller floor-mods its frame slot into
 * range and clamps frames in flight to at least one, so no real acquire
 * changes.
 */
class PackUpsampleSetLedgerSlotContractTest {

    @Test
    void aSlotOutsideTheFrozenTableIsRefusedAndLeavesTheLedgerUntouched() {
        PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(2);
        assertEquals(0, ledger.acquire(1, 7, 7, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());
        assertEquals(0, ledger.acquire(1, 7, 7, 10, 2, 3, 4, 5));
        assertFalse(ledger.needsWrite());

        for (int slot : new int[]{-1, 2, Integer.MAX_VALUE}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> ledger.acquire(slot, 7, 7, 11, 2, 3, 4, 5));
            assertTrue(e.getMessage().contains("slot " + slot), e.getMessage());
            // The refusal moved nothing, needsWrite included.
            assertFalse(ledger.needsWrite());
        }

        // The stored views still resolve without a write, and the other
        // slot still acquires its own first set.
        assertEquals(0, ledger.acquire(1, 7, 7, 10, 2, 3, 4, 5));
        assertFalse(ledger.needsWrite());
        assertEquals(0, ledger.acquire(0, 7, 7, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());
    }

    @Test
    void aLedgerWithNoSlotsIsRefusedAtConstruction() {
        for (int slots : new int[]{0, -1, Integer.MIN_VALUE}) {
            IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                    () -> new PackUpsampleSetLedger(slots));
            assertTrue(e.getMessage().contains("slots"), e.getMessage());
        }
    }

    @Test
    void theEpochOrderRefusalKeepsPrecedenceOverTheSlotRefusal() {
        PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(1);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> ledger.acquire(5, 10, 6, 10, 2, 3, 4, 5));
        assertTrue(e.getMessage().contains("epoch"), e.getMessage());
    }

    @Test
    void firstAndLastSlotsStillAcquire() {
        PackUpsampleSetLedger ledger = new PackUpsampleSetLedger(3);
        assertEquals(0, ledger.acquire(0, 7, 7, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());
        assertEquals(0, ledger.acquire(2, 7, 7, 10, 2, 3, 4, 5));
        assertTrue(ledger.needsWrite());
        assertEquals(0, ledger.acquire(2, 7, 7, 10, 2, 3, 4, 5));
        assertFalse(ledger.needsWrite());
    }
}
