package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.lod.LodQuad;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Lookup contract for {@link LodPalette}: {@code entry} resolves only ids this
 * palette registered (0 is the air entry). An unregistered id used to return the
 * air entry silently while the span carrying it kept the bogus id, so a palette /
 * span desync rendered as black/air with no signal. Clearing the palette must
 * retire its old ids the same way, not just reset the count over stale entries.
 */
class LodPaletteEntryContractTest {

    @Test
    void registeredIdsAndAirResolveUnchanged() {
        LodPalette palette = new LodPalette();
        assertEquals(0, palette.entry(LodPalette.AIR_ID).materialId());
        int stone = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        int leaves = palette.registerSynthetic(0x4E7A34, LodQuad.MAX_ALPHA_6,
                ColumnarSpan.FLAG_LEAF, LodQuad.MATERIAL_FOLIAGE, true);
        assertEquals(0x808080, palette.entry(stone).rgb24());
        assertEquals(ColumnarSpan.FLAG_LEAF, palette.entry(leaves).spanFlags());
        assertEquals(leaves, palette.entry(palette.size() - 1).materialId());
    }

    @Test
    void unregisteredIdsAreRefusedInsteadOfAliasingAir() {
        LodPalette palette = new LodPalette();
        palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        IllegalArgumentException pastEnd = assertThrows(IllegalArgumentException.class,
                () -> palette.entry(palette.size()));
        assertTrue(pastEnd.getMessage().contains("materialId = 2"),
                "refusal names the id: " + pastEnd.getMessage());
        assertThrows(IllegalArgumentException.class, () -> palette.entry(999));
        assertThrows(IllegalArgumentException.class,
                () -> palette.entry(LodPalette.MAX_MATERIALS));
        assertThrows(IllegalArgumentException.class, () -> palette.entry(-1));
        assertThrows(IllegalArgumentException.class,
                () -> palette.entry(Integer.MIN_VALUE));
        // A refused lookup registers nothing and disturbs nothing.
        assertEquals(2, palette.size());
        assertEquals(0x808080, palette.entry(1).rgb24());
    }

    @Test
    void emptyPaletteRefusesEveryNonAirId() {
        LodPalette palette = new LodPalette();
        assertEquals(1, palette.size());
        assertThrows(IllegalArgumentException.class, () -> palette.entry(1));
    }

    @Test
    void clearRetiresOldIdsAndReRegistrationStartsClean() {
        LodPalette palette = new LodPalette();
        int stone = palette.registerSynthetic(0x808080, LodQuad.MAX_ALPHA_6, 0,
                LodQuad.MATERIAL_SAND_STONE, false);
        palette.registerSynthetic(0x4E7A34, LodQuad.MAX_ALPHA_6,
                ColumnarSpan.FLAG_LEAF, LodQuad.MATERIAL_FOLIAGE, true);

        palette.clearBlockStates();
        assertEquals(1, palette.size());
        assertEquals(0, palette.entry(LodPalette.AIR_ID).materialId());
        assertThrows(IllegalArgumentException.class, () -> palette.entry(stone),
                "an id from before the clear must not resolve to its stale entry");
        assertEquals(0, palette.snapshotEntries().size());

        int water = palette.registerSynthetic(0x2F66B8, 46,
                ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT,
                LodQuad.MATERIAL_WATER, true);
        assertEquals(1, water);
        assertEquals(0x2F66B8, palette.entry(water).rgb24(),
                "the reused id carries the new entry, not the cleared one");
        assertThrows(IllegalArgumentException.class, () -> palette.entry(2));
    }
}
