package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * Sky biome canonicalisation lowercases ASCII only: {@code
 * Character.toLowerCase} also folds the Kelvin sign (U+212A) to
 * {@code k}, so a {@code biomes=} token spelled with it matched the
 * camera biome instead of staying a differing name like other
 * Unicode spellings.
 */
class SkyBiomeKelvinSignFoldContractTest {

    @Test
    void kelvinSignBiomeStaysADifferingName() {
        assertEquals("dar\u212Aforest", SkyLayer.normalizeBiomeName("dar\u212Aforest"));
        assertNotEquals(SkyLayer.normalizeBiomeName("Dark Forest"),
                SkyLayer.normalizeBiomeName("dar\u212Aforest"));
        assertEquals("\u212A", SkyLayer.normalizeBiomeName("\u212A"));
    }

    @Test
    void plainBiomeSpellingsAreUnchanged() {
        assertEquals("darkforest", SkyLayer.normalizeBiomeName("Dark Forest"));
        assertEquals("darkforest", SkyLayer.normalizeBiomeName("minecraft:dark_forest"));
        assertEquals("extremehills", SkyLayer.normalizeBiomeName("Extreme Hills"));
        assertEquals("extremehills", SkyLayer.normalizeBiomeName("minecraft:extreme-hills"));
        assertEquals("hell", SkyLayer.normalizeBiomeName("the_nether"));
        assertEquals("plains", SkyLayer.normalizeBiomeName("PLAINS"));
        assertNull(SkyLayer.normalizeBiomeName(null));
        assertNull(SkyLayer.normalizeBiomeName(""));
        assertNull(SkyLayer.normalizeBiomeName("minecraft:"));
    }
}
