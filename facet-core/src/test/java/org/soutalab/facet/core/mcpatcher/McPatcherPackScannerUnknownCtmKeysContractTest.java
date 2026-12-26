package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The unknown-CTM-key check streamed the rule's key set with a nested
 * {@code KNOWN_CTM_KEYS} stream per key for every applied CTM rule on
 * every pack scan, even though the usual rule names only known keys
 * and the answer is empty. {@code unknownCtmKeyNames} walks the same
 * ruling in plain loops and allocates its list only when an unknown
 * key is actually found: ASCII-only known-key match (a kelvin, long-s
 * or dotless-i spelling stays unknown, as the consumers read keys
 * ASCII-only), natural sort, unmodifiable result.
 */
class McPatcherPackScannerUnknownCtmKeysContractTest {

    @Test
    void knownKeysInAnyAsciiCaseAreSilent() {
        assertTrue(McPatcherPackScanner.unknownCtmKeyNames(Set.of()).isEmpty());
        assertTrue(McPatcherPackScanner.unknownCtmKeyNames(Set.of(
                "method", "TILES", "MatchBlocks", "matchTiles", "LINKED",
                "TintBlock", "FACES", "MINHEIGHT", "layer", "metadata")).isEmpty());
    }

    @Test
    void unknownKeysComeBackSorted() {
        // Insertion order is deliberately not sorted order.
        Set<String> keys = new LinkedHashSet<>(List.of(
                "method", "zeta", "tiles", "matchBlock", "Alpha", "biome"));
        assertEquals(List.of("Alpha", "biome", "matchBlock", "zeta"),
                McPatcherPackScanner.unknownCtmKeyNames(keys));
    }

    @Test
    void unicodeFoldSpellingsStayUnknown() {
        assertEquals(List.of("face\u017f", "lin\u212aed", "matchBloc\u212as",
                        "m\u0131nHeight", "tile\u017f", "tintBloc\u212a"),
                McPatcherPackScanner.unknownCtmKeyNames(Set.of(
                        "method", "tiles", "matchBloc\u212as", "lin\u212aed",
                        "tintBloc\u212a", "tile\u017f", "face\u017f",
                        "m\u0131nHeight")));
    }

    @Test
    void resultIsUnmodifiable() {
        List<String> unknown =
                McPatcherPackScanner.unknownCtmKeyNames(Set.of("method", "nope"));
        assertEquals(List.of("nope"), unknown);
        assertThrows(UnsupportedOperationException.class, () -> unknown.add("x"));
        assertThrows(UnsupportedOperationException.class,
                () -> McPatcherPackScanner.unknownCtmKeyNames(Set.of("method"))
                        .add("x"));
    }
}
