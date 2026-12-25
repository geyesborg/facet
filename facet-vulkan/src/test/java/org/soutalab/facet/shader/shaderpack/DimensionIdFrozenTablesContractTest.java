package org.soutalab.facet.shader.shaderpack;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The spelling tables behind {@link DimensionId} are built once from the
 * enum constants and only read after class load, so they are frozen:
 * no write may rebind a spelling or a legacy numeric id onto another
 * dimension for every later pack folder lookup.
 */
class DimensionIdFrozenTablesContractTest {

    @SuppressWarnings("unchecked")
    private static <K> Map<K, DimensionId> table(String field) throws Exception {
        Field declared = DimensionId.class.getDeclaredField(field);
        declared.setAccessible(true);
        return (Map<K, DimensionId>) declared.get(null);
    }

    @Test
    void spellingTableIsExactAndFrozen() throws Exception {
        Map<String, DimensionId> byName = table("BY_NAME");
        assertEquals(Map.ofEntries(
                Map.entry("minecraft:overworld", DimensionId.OVERWORLD),
                Map.entry("overworld", DimensionId.OVERWORLD),
                Map.entry("minecraft:the_nether", DimensionId.NETHER),
                Map.entry("nether", DimensionId.NETHER),
                Map.entry("the_nether", DimensionId.NETHER),
                Map.entry("minecraft:nether", DimensionId.NETHER),
                Map.entry("minecraft:the_end", DimensionId.END),
                Map.entry("the end", DimensionId.END),
                Map.entry("the_end", DimensionId.END),
                Map.entry("end", DimensionId.END),
                Map.entry("minecraft:end", DimensionId.END)), byName);
        assertThrows(UnsupportedOperationException.class,
                () -> byName.put("nether", DimensionId.END));
        assertThrows(UnsupportedOperationException.class, () -> byName.remove("nether"));
        assertThrows(UnsupportedOperationException.class, byName::clear);
    }

    @Test
    void numericTableIsExactAndFrozen() throws Exception {
        Map<Integer, DimensionId> byNumericId = table("BY_NUMERIC_ID");
        assertEquals(Map.of(
                0, DimensionId.OVERWORLD,
                -1, DimensionId.NETHER,
                1, DimensionId.END), byNumericId);
        assertThrows(UnsupportedOperationException.class,
                () -> byNumericId.put(-1, DimensionId.END));
        assertThrows(UnsupportedOperationException.class, () -> byNumericId.remove(-1));
        assertThrows(UnsupportedOperationException.class, byNumericId::clear);
    }

    @Test
    void rulingsAreUnchanged() {
        assertEquals("minecraft:the_nether", DimensionId.canonicalize("Nether"));
        assertEquals("minecraft:the_end", DimensionId.canonicalize("The End"));
        assertEquals("minecraft:overworld", DimensionId.canonicalize("overworld"));
        // Custom names pass through untouched, substring lookalikes included.
        assertEquals("legend", DimensionId.canonicalize("legend"));
        assertEquals("the_nether_realm", DimensionId.canonicalize("the_nether_realm"));
        // Blank names still take the legacy numeric fallback.
        assertEquals("minecraft:the_nether", DimensionId.canonicalize(null, -1));
        assertEquals("legacy:dimension_7", DimensionId.canonicalize("", 7));
    }
}
