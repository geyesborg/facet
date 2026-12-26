package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A null token list or a null token element is a programming error, not
 * pack input: it used to die as an unnamed NPE inside the expansion
 * walk. It is now refused by name at the entry points, while garbled
 * but present tokens keep degrading to SKIP exactly as before.
 */
class TileRangeFrozenEntryContractTest {

    @Test
    void nullTokenListRefusedByName() {
        NullPointerException expand = assertThrows(NullPointerException.class,
                () -> TileRange.expand(null));
        assertTrue(expand.getMessage().contains("tokens"), expand.getMessage());
        NullPointerException count = assertThrows(NullPointerException.class,
                () -> TileRange.expandedSlotCount(null));
        assertTrue(count.getMessage().contains("tokens"), count.getMessage());
        NullPointerException weights = assertThrows(NullPointerException.class,
                () -> TileRange.weights(null, 3));
        assertTrue(weights.getMessage().contains("tokens"), weights.getMessage());
    }

    @Test
    void nullTokenElementRefusedByName() {
        NullPointerException expand = assertThrows(NullPointerException.class,
                () -> TileRange.expand(Arrays.asList("0", null)));
        assertTrue(expand.getMessage().contains("token"), expand.getMessage());
        NullPointerException weights = assertThrows(NullPointerException.class,
                () -> TileRange.weights(Arrays.asList("2", null), 2));
        assertTrue(weights.getMessage().contains("token"), weights.getMessage());
    }

    @Test
    void presentTokensKeepTheirGrammar() {
        assertEquals(List.of(0, 1, 2, TileRange.SKIP, TileRange.SKIP, 5),
                TileRange.expand(List.of("0-2", "<skip>", "", "5")));
        assertEquals(6L, TileRange.expandedSlotCount(List.of("0-2", "<skip>", "", "5")));
        assertArrayEquals(new int[] {2, 4, 3}, TileRange.weights(List.of("2", "4"), 3));
    }
}
