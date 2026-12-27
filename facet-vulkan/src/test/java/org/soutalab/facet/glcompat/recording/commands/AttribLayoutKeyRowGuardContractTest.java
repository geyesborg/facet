package org.soutalab.facet.glcompat.recording.commands;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Every row of the layout key must be a row a draw can bind: the offset
 * walk trusted sizes blindly, so a zero or negative size froze
 * overlapping offsets and stride, a size past 4 packed bytes no
 * glVertexAttribPointer accepts, a negative location froze a bind
 * target that does not exist, and a repeated location froze two rows
 * for one attribute, the first packed but never read.
 */
class AttribLayoutKeyRowGuardContractTest {

    @Test
    void anImpossibleSizeIsRefusedInsteadOfFreezingOverlappingOffsets() {
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0, 1}, new int[] {3, 0},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT},
                new boolean[] {false, false}));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0, 1}, new int[] {3, -2},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT},
                new boolean[] {false, false}));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0}, new int[] {5},
                new int[] {GL11.GL_FLOAT},
                new boolean[] {false}));
    }

    @Test
    void aNegativeOrRepeatedLocationIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {-1}, new int[] {3},
                new int[] {GL11.GL_FLOAT},
                new boolean[] {false}));
        assertThrows(IllegalArgumentException.class, () -> new AttribLayoutKey(
                new int[] {0, 2, 0}, new int[] {3, 2, 4},
                new int[] {GL11.GL_FLOAT, GL11.GL_FLOAT, GL11.GL_UNSIGNED_BYTE},
                new boolean[] {false, false, true}));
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
        // The size bounds themselves are legal rows.
        AttribLayoutKey bounds = new AttribLayoutKey(
                new int[] {5, 9}, new int[] {1, 4},
                new int[] {GL11.GL_UNSIGNED_BYTE, GL11.GL_FLOAT},
                new boolean[] {true, false});
        assertEquals(0, bounds.offset(0));
        assertEquals(4, bounds.offset(1));
        assertEquals(20, bounds.stride());
    }
}
