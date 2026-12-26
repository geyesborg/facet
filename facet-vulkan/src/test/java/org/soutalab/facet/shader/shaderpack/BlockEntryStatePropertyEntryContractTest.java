package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * {@code BlockEntry} froze its state property table at construction but
 * never checked the entries inside it: a directly built table with a
 * null/empty key or value froze in unchecked, a narrowing no block state
 * can match, though {@code parse} already refuses the empty forms as
 * malformed. The constructor now refuses those entries by name, and a
 * null table (which already died unnamed in the freeze copy) is named.
 * Well-formed and empty tables answer exactly as before.
 */
class BlockEntryStatePropertyEntryContractTest {

    private static BlockEntry entryWith(Map<String, String> stateProperties) {
        return new BlockEntry(new NamespacedId("minecraft", "stone"),
                Collections.emptySet(), stateProperties);
    }

    @Test
    void nullStatePropertyKeyIsRefused() {
        Map<String, String> state = new LinkedHashMap<>();
        state.put(null, "north");
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> entryWith(state));
        assertTrue(e.getMessage().contains("null=north"), e.getMessage());
    }

    @Test
    void nullStatePropertyValueIsRefused() {
        Map<String, String> state = new LinkedHashMap<>();
        state.put("facing", null);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> entryWith(state));
        assertTrue(e.getMessage().contains("facing=null"), e.getMessage());
    }

    @Test
    void emptyStatePropertyKeyOrValueIsRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> entryWith(Map.of("", "north")));
        assertThrows(IllegalArgumentException.class,
                () -> entryWith(Map.of("facing", "")));
    }

    @Test
    void nullStatePropertyTableIsNamed() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> entryWith(null));
        assertTrue(e.getMessage() != null
                && e.getMessage().contains("state property table"),
                String.valueOf(e.getMessage()));
    }

    @Test
    void wellFormedAndEmptyTablesAnswerAsBefore() {
        BlockEntry narrowed = entryWith(Map.of("facing", "north"));
        assertTrue(narrowed.hasStateProperties());
        assertEquals(Map.of("facing", "north"), narrowed.getStateProperties());

        BlockEntry plain = entryWith(Collections.emptyMap());
        assertFalse(plain.hasStateProperties());
        assertEquals(Map.of(), plain.getStateProperties());

        BlockEntry parsed = BlockEntry.parse("minecraft:stone:facing=north");
        assertEquals(Map.of("facing", "north"), parsed.getStateProperties());
    }
}
