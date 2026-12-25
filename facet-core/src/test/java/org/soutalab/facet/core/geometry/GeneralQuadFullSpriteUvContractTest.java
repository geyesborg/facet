package org.soutalab.facet.core.geometry;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import org.junit.jupiter.api.Test;

/**
 * The canonical full-sprite UV table is frozen: it used to be a public array, so
 * one stray write moved the default UVs of every quad built afterwards and of
 * every reader that indexed it, while identity-based full-sprite checks still
 * passed. The shape check below is part of the contract (the table must not be
 * reachable as a mutable array at all); the rest executes the accessors and the
 * default-UV constructor path.
 */
class GeneralQuadFullSpriteUvContractTest {

    @Test
    void canonicalCornersAreUnchanged() {
        assertEquals(GeneralQuad.packUv(0.0f, 0.0f), GeneralQuad.fullSpriteUvPacked(0));
        assertEquals(GeneralQuad.packUv(0.0f, 1.0f), GeneralQuad.fullSpriteUvPacked(1));
        assertEquals(GeneralQuad.packUv(1.0f, 1.0f), GeneralQuad.fullSpriteUvPacked(2));
        assertEquals(GeneralQuad.packUv(1.0f, 0.0f), GeneralQuad.fullSpriteUvPacked(3));
        assertThrows(ArrayIndexOutOfBoundsException.class,
                () -> GeneralQuad.fullSpriteUvPacked(4));
        assertThrows(ArrayIndexOutOfBoundsException.class,
                () -> GeneralQuad.fullSpriteUvPacked(-1));
    }

    @Test
    void mutatingACopyCannotMoveTheTableOrLaterDefaults() {
        int[] copy = GeneralQuad.fullSpriteUvPackedCopy();
        assertArrayEquals(new int[] {
                GeneralQuad.fullSpriteUvPacked(0), GeneralQuad.fullSpriteUvPacked(1),
                GeneralQuad.fullSpriteUvPacked(2), GeneralQuad.fullSpriteUvPacked(3)}, copy);
        copy[0] = 0x7FFF7FFF;
        copy[2] = 0;

        int[] again = GeneralQuad.fullSpriteUvPackedCopy();
        assertNotSame(copy, again);
        assertEquals(GeneralQuad.packUv(0.0f, 0.0f), again[0]);
        assertEquals(GeneralQuad.packUv(1.0f, 1.0f), again[2]);

        GeneralQuad quad = new GeneralQuad(new float[12], 7, 3, 0, 0);
        for (int c = 0; c < 4; c++) {
            assertEquals(GeneralQuad.fullSpriteUvPacked(c), quad.uvPacked(c),
                    "corner " + c + " keeps the canonical full-sprite word");
        }
    }

    @Test
    void tableIsNotReachableAsAMutableArray() throws Exception {
        Field table = GeneralQuad.class.getDeclaredField("FULL_SPRITE_UV_PACKED");
        assertTrue(Modifier.isPrivate(table.getModifiers()),
                "the canonical table stays private; readers use the accessors");
        assertTrue(Modifier.isFinal(table.getModifiers()));
    }
}
