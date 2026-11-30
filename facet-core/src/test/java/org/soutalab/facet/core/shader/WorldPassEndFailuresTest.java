package org.soutalab.facet.core.shader;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The world-pass-end failure registry's contract (Wave 4 smoke pack section
 * 4): noting a failure advances the process-wide count by exactly one and
 * returns the running total the forge seat logs against, and reading never
 * advances it. Assertions are relative to the count at entry - the registry
 * is process state, shared with every other reader in the same JVM.
 */
class WorldPassEndFailuresTest {

    @Test
    void noteAdvancesTheCountByOneAndReturnsIt() {
        long before = WorldPassEndFailures.count();
        long returned = WorldPassEndFailures.note();
        assertEquals(before + 1, returned);
        assertEquals(before + 1, WorldPassEndFailures.count());
    }

    @Test
    void countIsAReadOnlyReading() {
        long before = WorldPassEndFailures.count();
        WorldPassEndFailures.count();
        WorldPassEndFailures.count();
        assertEquals(before, WorldPassEndFailures.count());
    }
}
