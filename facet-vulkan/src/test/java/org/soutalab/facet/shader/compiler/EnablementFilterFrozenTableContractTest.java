package org.soutalab.facet.shader.compiler;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link FacetPackCompiler.EnablementFilter} is the pack's evaluated
 * program enablement for one dimension folder, consulted throughout a
 * compile, but it filed the producer's set as handed in: the producer
 * passes a fresh mutable {@link LinkedHashSet} copy of the pack's
 * disabled list, and the record accessor handed that same live set
 * back out, so a holder writing through it could enable or disable
 * programs mid-compile. The table is now a frozen snapshot; contents,
 * spelling and the qualified-or-bare matching are unchanged.
 */
class EnablementFilterFrozenTableContractTest {

    @Test
    void producerWritesAfterConstructionDoNotMoveTheFilter() {
        var disabled = new LinkedHashSet<>(Set.of("world0/composite2", "composite3"));
        var filter = new FacetPackCompiler.EnablementFilter(disabled, "world0");

        assertTrue(filter.disabled("composite2"), "folder-qualified entry disables");
        assertTrue(filter.disabled("composite3"), "bare entry disables");
        assertFalse(filter.disabled("composite"));

        disabled.clear();
        disabled.add("world0/composite");

        assertTrue(filter.disabled("composite2"),
                "clearing the producer's set must not re-enable a program");
        assertTrue(filter.disabled("composite3"));
        assertFalse(filter.disabled("composite"),
                "adding to the producer's set must not disable a program");
        assertEquals(Set.of("world0/composite2", "composite3"), filter.disabledPrograms());
    }

    @Test
    void handedOutTableRefusesWrites() {
        var filter = new FacetPackCompiler.EnablementFilter(
                new LinkedHashSet<>(Set.of("world0/composite2")), "world0");

        assertThrows(UnsupportedOperationException.class,
                () -> filter.disabledPrograms().add("world0/composite"));
        assertThrows(UnsupportedOperationException.class,
                () -> filter.disabledPrograms().clear());
        assertTrue(filter.disabled("composite2"));
        assertFalse(filter.disabled("composite"));
    }

    @Test
    void emptyTableAndNullProgramStayUndisabled() {
        var empty = new FacetPackCompiler.EnablementFilter(new LinkedHashSet<>(), "world0");
        assertFalse(empty.disabled("composite"));
        assertFalse(empty.disabled(null));
        assertEquals(Set.of(), empty.disabledPrograms());

        var bareFolder = new FacetPackCompiler.EnablementFilter(Set.of("composite"), "");
        assertTrue(bareFolder.disabled("composite"));
        assertFalse(bareFolder.disabled("composite1"));
    }
}
