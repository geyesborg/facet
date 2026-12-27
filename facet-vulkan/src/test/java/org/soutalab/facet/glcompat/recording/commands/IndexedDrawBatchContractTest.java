package org.soutalab.facet.glcompat.recording.commands;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

/**
 * {@code IndexedDrawBatch} froze its layout and shared buffer names
 * unchecked. {@code bind()} dereferences the layout only after generating
 * and binding a VAO and binding the VBO, so a null layout died mid-bind
 * with the fresh VAO left bound and unnamed; a zero or negative buffer
 * name is the reserved no-buffer name (or no name at all), so
 * {@code bind()} would point the attrib arrays at no buffer and
 * {@code delete()} would silently skip freeing it. The sole production
 * producer passes the group's layout key and fresh {@code glGenBuffers}
 * names, so no real batch changes.
 */
class IndexedDrawBatchContractTest {

    private static AttribLayoutKey layout() {
        return new AttribLayoutKey(new int[] {0}, new int[] {3},
                new int[] {GL11.GL_FLOAT}, new boolean[] {false});
    }

    @Test
    void nullLayoutRefusedByName() {
        NullPointerException e = assertThrows(NullPointerException.class,
                () -> new IndexedDrawBatch(null, 11, 22));
        assertTrue(e.getMessage().contains("layout"), e.getMessage());
    }

    @Test
    void zeroBufferNamesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new IndexedDrawBatch(layout(), 0, 22));
        assertThrows(IllegalArgumentException.class,
                () -> new IndexedDrawBatch(layout(), 11, 0));
    }

    @Test
    void negativeBufferNamesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new IndexedDrawBatch(layout(), -1, 22));
        assertThrows(IllegalArgumentException.class,
                () -> new IndexedDrawBatch(layout(), 11, -1));
    }

    @Test
    void realTripleKeepsItsNames() {
        IndexedDrawBatch batch = new IndexedDrawBatch(layout(), 11, 22);
        assertEquals(11, batch.getSharedVBO());
        assertEquals(22, batch.getSharedEBO());
    }
}
