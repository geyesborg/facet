package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The layout key freezes four parallel tables, one row per attribute.
 * They must agree: a shorter locations table used to freeze trailing
 * entries that counted in equals/hashCode but never reached an offset,
 * the stride or the bind, and a longer one died mid-walk with an unnamed
 * ArrayIndexOutOfBoundsException.
 */
class AttribLayoutKeyTableContractTest {

    @Test
    void mismatchedTablesAreRefusedInsteadOfFreezingATrailingRow() {
        // locations shorter: the trailing size/type/normalized row would
        // split the batch group without any draw reading it.
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0, 1}, new int[] {3, 2, 4},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true}));
        // locations longer: used to be an unnamed AIOOBE in the offset walk.
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0, 1, 2}, new int[] {3, 2},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true}));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0}, new int[] {3},
                new int[] {GL11.GL_FLOAT}, new boolean[] {false, true}));
    }

    @Test
    void nullTablesAreRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                null, new int[0], new int[0], new boolean[0]));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[0], null, new int[0], new boolean[0]));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[0], new int[0], null, new boolean[0]));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[0], new int[0], new int[0], null));
    }

    @Test
    void aWellFormedLayoutPacksExactlyAsBefore() {
        AttribLayoutKey packed = new AttribLayoutKey(
                new int[] {0, 1, 2}, new int[] {3, 2, 4},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true});
        assertEquals(0, packed.offset(0));
        assertEquals(12, packed.offset(1));
        assertEquals(20, packed.offset(2));
        assertEquals(24, packed.stride());
        assertEquals(packed, new AttribLayoutKey(
                new int[] {0, 1, 2}, new int[] {3, 2, 4},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true}));
        assertEquals(packed.hashCode(), new AttribLayoutKey(
                new int[] {0, 1, 2}, new int[] {3, 2, 4},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true}).hashCode());
    }
}
