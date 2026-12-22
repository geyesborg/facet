package org.soutalab.facet.shader.texture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.Test;

/**
 * The companion suffix splices before the extension of the final path
 * segment. A dot in a directory segment is not an extension:
 * {@code textures.v2/stone} used to become {@code textures_n.v2/stone},
 * a companion in a directory no resource pack ships, so the sprite
 * silently lost its normal/specular companion.
 */
class PBRTypeDottedDirectoryContractTest {

    @Test
    void dottedDirectoryIsNotAnExtension() {
        assertEquals("textures.v2/stone_n", PBRType.NORMAL.appendToFileLocation("textures.v2/stone"));
        assertEquals("textures.v2/stone_n.png", PBRType.NORMAL.appendToFileLocation("textures.v2/stone.png"));
        assertEquals("a.b/c.d/stone_s", PBRType.SPECULAR.appendToFileLocation("a.b/c.d/stone"));
        assertEquals(PBRType.NORMAL, PBRType.fromFileLocation("textures.v2/stone_n"));
        assertEquals(PBRType.SPECULAR, PBRType.fromFileLocation("textures.v2/stone_s.png"));
        assertNull(PBRType.fromFileLocation("textures_n.v2/stone"),
                "a suffix in a directory segment does not make the file a companion");
    }

    @Test
    void canonicalLocationsAreUnchanged() {
        assertEquals("stone_n.png", PBRType.NORMAL.appendToFileLocation("stone.png"));
        assertEquals("stone_n", PBRType.NORMAL.appendToFileLocation("stone"));
        assertEquals("textures/block/stone_s.png",
                PBRType.SPECULAR.appendToFileLocation("textures/block/stone.png"));
        assertEquals(PBRType.NORMAL, PBRType.fromFileLocation("stone_n.png"));
        assertNull(PBRType.fromFileLocation("stone.png"));
    }
}
