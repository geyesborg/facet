package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code pairs()} promises a sorted map from base texture to emissive
 * sheet, and builds one in a TreeMap - but returned {@code Map.copyOf}
 * of it, whose iteration order is unspecified, so consumers iterating
 * the index's pairs saw a per-run order instead of the sorted one.
 * The returned map must iterate in sorted base-path order (whatever
 * order the listing arrived in) and stay unmodifiable.
 */
class EmissiveTexturesSortedPairsContractTest {

    @Test
    void pairsIterateInSortedBasePathOrder() {
        List<String> paths = new ArrayList<>();
        List<String> expectedBases = new ArrayList<>();
        // Listing in reverse alphabetical order, sheets before bases.
        for (char c = 'z'; c >= 'a'; c--) {
            paths.add("assets/minecraft/textures/blocks/" + c + "_e.png");
            paths.add("assets/minecraft/textures/blocks/" + c + ".png");
        }
        for (char c = 'a'; c <= 'z'; c++) {
            expectedBases.add("assets/minecraft/textures/blocks/" + c + ".png");
        }
        paths.add("assets/minecraft/textures/blocks/orphan_e.png");

        Map<String, String> pairs = EmissiveTextures.pairs(paths);

        assertEquals(expectedBases, new ArrayList<>(pairs.keySet()));
        List<String> expectedSheets = new ArrayList<>();
        for (String base : expectedBases) {
            expectedSheets.add(base.replace(".png", "_e.png"));
        }
        assertEquals(expectedSheets, new ArrayList<>(pairs.values()));
    }

    @Test
    void customSuffixPairsAreSortedAndUnmodifiable() {
        Map<String, String> pairs = EmissiveTextures.pairs(List.of(
                "a/zeta.png", "a/zeta_glow.png",
                "a/alpha.png", "a/alpha_glow.png",
                "a/mid.png", "a/mid_glow.png"), "_glow");

        assertEquals(List.of("a/alpha.png", "a/mid.png", "a/zeta.png"),
                new ArrayList<>(pairs.keySet()));
        assertEquals("a/mid_glow.png", pairs.get("a/mid.png"));
        assertThrows(UnsupportedOperationException.class,
                () -> pairs.put("a/new.png", "a/new_glow.png"));
        assertThrows(UnsupportedOperationException.class,
                () -> pairs.remove("a/alpha.png"));
    }

    @Test
    void emptyAndInvalidSuffixStayEmpty() {
        assertEquals(Map.of(), EmissiveTextures.pairs(List.of()));
        assertEquals(Map.of(), EmissiveTextures.pairs(
                List.of("a/ore.png", "a/ore_e.png"), "../_e"));
    }
}
