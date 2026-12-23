package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code CitMatcher.normalizeId} lower-cased item ids with
 * {@code String.toLowerCase(Locale.ROOT)}, which also folds the Kelvin
 * sign (U+212A) to ASCII {@code k}. A kelvin-spelled {@code items=}
 * entry therefore matched the plain registry id instead of staying a
 * differing name like other Unicode spellings. ASCII-only lower-casing
 * keeps mixed-case ids canonicalising as before.
 */
class CitItemIdKelvinSignFoldContractTest {

    private static final String KELVIN = "\u212A";

    @Test
    void kelvinSpelledItemIdStaysADifferingName() {
        assertNotEquals("minecraft:book", CitMatcher.normalizeId("minecraft:boo" + KELVIN));
        assertNotEquals("minecraft:book", CitMatcher.normalizeId("boo" + KELVIN));
        assertEquals("minecraft:boo" + KELVIN, CitMatcher.normalizeId("Minecraft:Boo" + KELVIN));
    }

    @Test
    void plainAndMixedCaseNeighboursAreUnchanged() {
        assertEquals("minecraft:book", CitMatcher.normalizeId("Minecraft:Book"));
        assertEquals("minecraft:book", CitMatcher.normalizeId("book"));
        assertEquals("minecraft:book", CitMatcher.normalizeId(" minecraft:book "));
        assertEquals("minecraft:book", CitMatcher.normalizeId("minecraft:book:props"));
        assertEquals("", CitMatcher.normalizeId(null));
        assertNotEquals(CitMatcher.normalizeId("minecraft:book"), CitMatcher.normalizeId("minecraft:dirt"));
    }
}
