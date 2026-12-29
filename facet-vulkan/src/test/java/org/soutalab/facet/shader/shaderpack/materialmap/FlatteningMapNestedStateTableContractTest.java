package org.soutalab.facet.shader.shaderpack.materialmap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf seat 206 under #1822: every block-state lookup
 * concatenated a {@code "modern|property=value"} key and hashed the
 * whole string to probe the flat state table, once per property (and
 * once per comma alternate) of every block entry at pack load. The
 * table is now nested modern -&gt; property -&gt; value, frozen at
 * every level, and the value map is resolved once per property. The
 * rulings are unchanged, including the awkward ones: separator-shaped
 * names still miss, a null modern name or property still misses, and
 * a null value still throws. The speed proof is the seat bench, since
 * behaviour alone cannot fail on the old shape.
 */
class FlatteningMapNestedStateTableContractTest {

    @Test
    void hitsAlternatesAndDuplicatesKeepTheirOrder() {
        List<BlockEntry> north = FlatteningMap.stateCandidates("furnace", "facing", "north");
        assertEquals(2, north.size());
        assertEquals("furnace", north.get(0).getId().getName());
        assertEquals(Set.of(2), north.get(0).getMetas());
        assertEquals("lit_furnace", north.get(1).getId().getName());
        // Alternates union in order, duplicates included, empty
        // alternates looked up and missed.
        List<BlockEntry> union = FlatteningMap.stateCandidates(
                "snow", "layers", "3,,3,9");
        assertEquals(2, union.size());
        assertEquals(Set.of(2), union.get(0).getMetas());
        assertEquals(Set.of(2), union.get(1).getMetas());
    }

    @Test
    void missesStayMisses() {
        assertNull(FlatteningMap.stateCandidates("no_such_block_xyz", "facing", "north"));
        assertNull(FlatteningMap.stateCandidates("furnace", "bogus", "north"));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", "up"));
        assertNull(FlatteningMap.stateCandidates("FURNACE", "facing", "north"));
        assertNull(FlatteningMap.stateCandidates("furnace", "FACING", "north"));
        assertNull(FlatteningMap.stateCandidates("furnace", "facing", "NORTH"));
        assertNull(FlatteningMap.stateCandidates("", "", ""));
        // Separator-shaped components could never form a registered
        // flat key, and they still miss through the nested table.
        assertNull(FlatteningMap.stateCandidates("snow|layers", "x", "3"));
        assertNull(FlatteningMap.stateCandidates("snow", "layers=3", ""));
        assertNull(FlatteningMap.stateCandidates("sn=ow", "layers", "3"));
        assertNull(FlatteningMap.stateCandidates("snow", "lay|ers", "3"));
    }

    @Test
    void nullRulingsUnchanged() {
        // The flat key "null|facing=north" simply never matched.
        assertNull(FlatteningMap.stateCandidates(null, "facing", "north"));
        assertNull(FlatteningMap.stateCandidates("furnace", null, "north"));
        assertNull(FlatteningMap.stateCandidates(null, null, "north"));
        // A null value still throws, whatever the other components.
        assertThrows(NullPointerException.class,
                () -> FlatteningMap.stateCandidates("furnace", "facing", null));
        assertThrows(NullPointerException.class,
                () -> FlatteningMap.stateCandidates(null, null, null));
    }

    @Test
    void publicRulingsUnchanged() {
        List<BlockEntry> snow = FlatteningMap.toLegacy("snow", Map.of("layers", "3"));
        assertEquals(1, snow.size());
        assertEquals("snow_layer", snow.get(0).getId().getName());
        assertEquals(Set.of(2), snow.get(0).getMetas());
        assertEquals(Map.of("bogus", "1"), FlatteningMap.getUnmappedStateProperties(
                "snow", Map.of("layers", "3", "bogus", "1")));
        assertEquals(Map.of(), FlatteningMap.getUnmappedStateProperties(
                "snow", Map.of("layers", "3")));
    }
}
