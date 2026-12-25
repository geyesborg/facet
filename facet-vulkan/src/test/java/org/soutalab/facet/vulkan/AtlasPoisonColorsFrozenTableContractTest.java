package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The poison colours are the verdict a poisoned wall reports: green names
 * the concrete cell, orange the missingno cell, in the default cells'
 * order. As a bare {@code int[]} any holder could rewrite an entry and
 * silently swap which cell a colour proves; the table is a frozen list
 * in cell order, paired one-to-one with the default poison cells.
 */
class AtlasPoisonColorsFrozenTableContractTest {

    @Test
    void coloursKeepCellOrderAndPairWithTheDefaultCells() {
        assertEquals(List.of(0xFF00FF00, 0xFFFF8000), AtlasWriteJournal.POISON_COLORS);
        assertEquals(AtlasWriteJournal.parsePoisonCells("true").length,
                AtlasWriteJournal.POISON_COLORS.size(),
                "one colour per default poison cell, in order");
    }

    @Test
    void coloursRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> AtlasWriteJournal.POISON_COLORS.add(0xFF0000FF));
        assertThrows(UnsupportedOperationException.class,
                () -> AtlasWriteJournal.POISON_COLORS.set(0, 0xFFFF8000));
        assertThrows(UnsupportedOperationException.class,
                () -> AtlasWriteJournal.POISON_COLORS.remove(0));
        assertThrows(UnsupportedOperationException.class,
                AtlasWriteJournal.POISON_COLORS::clear);
    }
}
