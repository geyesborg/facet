package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TileRef expansion inputs: a null properties directory or assets root
 * froze into every slot as the literal path segment {@code "null/..."},
 * a tile no pack file has, so the rule silently never matched; a null
 * token table or element died unnamed in the trim. Refuse each by name
 * where the table is built; ordinary expansion is unchanged.
 */
class TileRefFrozenEntryContractTest {

    @Test
    void nullDirectoriesAreRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> TileRef.expand(List.of("glass"), null, "assets/minecraft"));
        assertTrue(e.getMessage().contains("propertiesDir"), e.getMessage());
        e = assertThrows(NullPointerException.class,
                () -> TileRef.expand(List.of("glass"),
                        "assets/minecraft/optifine/ctm/glass", null));
        assertTrue(e.getMessage().contains("assetsRoot"), e.getMessage());
    }

    @Test
    void nullTokenTableAndElementAreRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> TileRef.expand(null, "assets/minecraft/optifine/ctm/glass",
                        "assets/minecraft"));
        assertTrue(e.getMessage().contains("tokens"), e.getMessage());
        e = assertThrows(NullPointerException.class,
                () -> TileRef.expandedSlotCount(Arrays.asList("glass", null)));
        assertTrue(e.getMessage().contains("tokens element"), e.getMessage());
        assertThrows(NullPointerException.class,
                () -> TileRef.budgetRefusal(null, List.of("glass")));
    }

    @Test
    void ordinaryExpansionIsUnchanged() {
        List<TileRef> refs = TileRef.expand(
                List.of("<skip>", "0-1", "glass"),
                "assets/minecraft/optifine/ctm/glass", "assets/minecraft");
        assertEquals(TileRef.SKIP_REF, refs.get(0));
        assertEquals("assets/minecraft/optifine/ctm/glass/0.png", refs.get(1).path());
        assertEquals("assets/minecraft/optifine/ctm/glass/1.png", refs.get(2).path());
        assertEquals("assets/minecraft/optifine/ctm/glass/glass.png", refs.get(3).path());
        assertEquals(4L, TileRef.expandedSlotCount(List.of("<skip>", "0-1", "glass")));
        assertNull(TileRef.budgetRefusal("tiles", List.of("glass")));
    }
}
