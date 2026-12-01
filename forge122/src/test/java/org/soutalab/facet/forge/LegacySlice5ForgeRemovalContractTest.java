package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * The forge122 half of slice 5 of the legacy-zero refactor lane
 * (REFACTOR-LEGACY-ZERO-2026-12-01 §8): EmptyBlockAccess and FluidStateStorage had
 * zero references anywhere in the tree on main 721186432 - no production caller, no
 * test, no resource or string mention - so they are removed, and the live impl
 * neighbour stays resolvable.
 */
final class LegacySlice5ForgeRemovalContractTest {

    private static final List<String> REMOVED = List.of(
            "org.soutalab.facet.impl.util.EmptyBlockAccess",
            "org.soutalab.facet.impl.compat.fluidlogged.FluidStateStorage");

    private static final List<String> SURVIVORS = List.of(
            "org.soutalab.facet.impl.util.ServerShutdownAwaiter");

    @Test
    void removedClassesDoNotResolve() {
        for (String name : REMOVED) {
            assertThrows(ClassNotFoundException.class, () -> Class.forName(name),
                    name + " must stay removed");
        }
    }

    @Test
    void survivingNeighboursStillResolve() {
        for (String name : SURVIVORS) {
            try {
                Class.forName(name);
            } catch (ClassNotFoundException e) {
                fail(name + " is live and must still resolve", e);
            }
        }
    }

    @Test
    void removedAndSurvivingSetsAreDisjoint() {
        for (String name : REMOVED) {
            assertTrue(!SURVIVORS.contains(name), name + " is in both sets");
        }
    }
}
