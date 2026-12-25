package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.HashSet;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code FrameBudgetTimings.WORLD_PASS_MEMBERS} names the brackets inside
 * {@code worldPass} that the split already accounts for; everything else is
 * worldRest, so the members must stay disjoint — a name listed twice would
 * subtract its mean twice, and a renamed member would silently stop
 * resolving and double-count its bracket. As a bare array any holder of a
 * reference could rename, reorder or duplicate an entry; frozen as a
 * {@code List.of} table it keeps the same names in the same order and
 * refuses writes.
 */
class FrameBudgetTimingsWorldPassMembersFrozenTableContractTest {

    @Test
    void worldPassMembersKeepNamesOrderAndDisjointness() throws Exception {
        List<?> members = table();
        assertEquals(List.of(
                "terrainRefresh", "terrainPrep", "terrainBegin", "terrainRecord", "terrainEnd",
                "setupTerrain", "entities", "particles", "particlesLit", "sky", "flush",
                "clouds", "hand", "weather", "wpCamera", "wpChunks", "wpRenderLast",
                "wpDestroyProgress", "wpWorldBorder",
                "wpFog", "wpAdapter"), members);
        assertEquals(members.size(), new HashSet<>(members).size(),
                "a duplicated member would be subtracted from worldPass twice");
    }

    @Test
    void worldPassMembersRefuseWrites() throws Exception {
        List<?> members = table();
        assertFrozen(members);
        assertEquals("terrainRefresh", members.get(0),
                "a refused write must leave the member names intact");
        assertEquals(21, members.size(),
                "a refused write must leave the member count intact");
    }

    private static List<?> table() throws Exception {
        Field field = FrameBudgetTimings.class.getDeclaredField("WORLD_PASS_MEMBERS");
        field.setAccessible(true);
        Object value = field.get(null);
        if (!(value instanceof List<?> list)) {
            throw new AssertionError("WORLD_PASS_MEMBERS is not a frozen list: " + value);
        }
        return list;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void assertFrozen(List<?> list) {
        List raw = list;
        assertThrows(UnsupportedOperationException.class, () -> raw.add(null),
                "the table must not grow through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.set(0, null),
                "the table order must not be rewritten through a held reference");
        assertThrows(UnsupportedOperationException.class, () -> raw.remove(0),
                "the table must not shrink through a held reference");
    }
}
