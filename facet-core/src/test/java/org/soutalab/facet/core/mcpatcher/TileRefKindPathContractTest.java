package org.soutalab.facet.core.mcpatcher;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TileRef kind/path agreement: a SPRITE slot is only its path (consumers
 * dereference {@code path()} once kind is SPRITE), while SKIP and DEFAULT
 * carry no path. A desynced pair must be refused where it is built, not
 * frozen into a rule table to NPE at stitch time or key dedupe maps
 * differently from {@code SKIP_REF}/{@code DEFAULT_REF}.
 */
class TileRefKindPathContractTest {

    @Test
    void spriteWithoutPathIsRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TileRef(TileRef.Kind.SPRITE, null));
        assertTrue(e.getMessage().contains("SPRITE"), e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TileRef.sprite(null));
        assertThrows(IllegalArgumentException.class, () -> TileRef.sprite(""));
        assertThrows(IllegalArgumentException.class, () -> TileRef.sprite("  "));
    }

    @Test
    void skipAndDefaultWithPathAreRefused() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new TileRef(TileRef.Kind.SKIP, "ctm/glass.png"));
        assertTrue(e.getMessage().contains("SKIP"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new TileRef(TileRef.Kind.DEFAULT, "ctm/glass.png"));
    }

    @Test
    void nullKindIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new TileRef(null, "ctm/glass.png"));
        assertThrows(IllegalArgumentException.class, () -> new TileRef(null, null));
    }

    @Test
    void agreedPairsAndExpansionAreUnchanged() {
        assertEquals("ctm/glass.png", TileRef.sprite("ctm/glass.png").path());
        assertNull(TileRef.SKIP_REF.path());
        assertNull(TileRef.DEFAULT_REF.path());
        List<TileRef> refs = TileRef.expand(
                List.of("<skip>", "0", "<default>", "glass"),
                "assets/minecraft/optifine/ctm/glass", "assets/minecraft");
        assertEquals(TileRef.SKIP_REF, refs.get(0));
        assertEquals("assets/minecraft/optifine/ctm/glass/0.png", refs.get(1).path());
        assertEquals(TileRef.DEFAULT_REF, refs.get(2));
        assertEquals("assets/minecraft/optifine/ctm/glass/glass.png", refs.get(3).path());
    }
}
