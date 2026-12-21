package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Executes {@link FacetCem#inertWarnOnce} — the dedupe behind the reload-time
 * inert/unsupported CEM warning (#2745). A part scale the renderer never
 * applies is named once per JVM; a changed summary still warns.
 */
class FacetCemInertWarnOnceContractTest {

    @Test
    void eachInertSummaryWarnsOnceAcrossReloads() {
        List<String> entries = List.of(
                "warnonceinert (scale is never applied (head.sx))");

        List<String> first = FacetCem.inertWarnOnce(entries);
        assertEquals(1, first.size());
        assertTrue(first.get(0).contains("head.sx"), first.get(0));

        assertTrue(FacetCem.inertWarnOnce(entries).isEmpty(),
                "the same summary must not warn again on the next reload");

        List<String> other = FacetCem.inertWarnOnce(List.of(
                "warnonceinert (scale is never applied (head.sy))"));
        assertEquals(1, other.size(), "a changed summary still warns once");
    }
}
