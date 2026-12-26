package org.soutalab.facet.core.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code indexed} and the counts are one fact: the sink branches on
 * {@code indexed} and reads only that half, and the factories zero the
 * unused half. A direct construction carrying the other half's values
 * drew one thing while keying dedupe/census maps as another, so the
 * record refuses it where it is built.
 */
final class DrawCommandUnusedHalfContractTest {

    @Test
    void indexedDrawRefusesVertexHalf() {
        IllegalArgumentException count = assertThrows(IllegalArgumentException.class,
                () -> new DrawCommand(true, 24, 36, 1, 0, 0, 0, 0));
        assertTrue(count.getMessage().contains("24"), count.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> new DrawCommand(true, 0, 36, 1, 3, 0, 0, 0));
    }

    @Test
    void unindexedDrawRefusesIndexHalf() {
        assertThrows(IllegalArgumentException.class,
                () -> new DrawCommand(false, 24, 36, 1, 0, 0, 0, 0));
        assertThrows(IllegalArgumentException.class,
                () -> new DrawCommand(false, 24, 0, 1, 0, 6, 0, 0));
        IllegalArgumentException offset = assertThrows(IllegalArgumentException.class,
                () -> new DrawCommand(false, 24, 0, 1, 0, 0, 2, 0));
        assertTrue(offset.getMessage().contains("2"), offset.getMessage());
    }

    @Test
    void factoryShapesAndZeroInstancesStillBuild() {
        assertEquals(new DrawCommand(false, 24, 0, 1, 3, 0, 0, 0), DrawCommand.draw(24, 3));
        assertEquals(new DrawCommand(true, 0, 36, 1, 0, 6, 2, 0),
                DrawCommand.drawIndexed(36, 6, 2));
        // A negative vertexOffset is a real indexed draw; zero instances
        // is a defined no-op the indirect decoders skip, not a desync.
        assertEquals(-4, DrawCommand.drawIndexedInstanced(36, 0, -4, 0, 0).vertexOffset());
        assertEquals(0, DrawCommand.drawInstanced(24, 0, 0, 0).instanceCount());
    }
}
