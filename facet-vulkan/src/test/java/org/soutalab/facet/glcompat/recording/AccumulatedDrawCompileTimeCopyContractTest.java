package org.soutalab.facet.glcompat.recording;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The display-list compile-time vertex copy (rewrite-regression audit, 0.3-era row 23,
 * carrying the pre-0.2 U2 display-list family; original fix #394).
 *
 * <p>{@code GL_COMPILE} semantics are that the list owns the vertex payload as it stood at
 * compile time: the pointer the caller handed over is read once, then, and never again.
 * The descendant form is {@link AccumulatedDraw} snapshotting the tessellator through
 * {@link DirectTessellator#allocateBufferCopy()} - a fresh allocation the draw's bytes are
 * copied into. If that snapshot ever regressed to a view of the tessellator's reusable
 * buffer, the next draw emitted into the same tessellator would silently rewrite every
 * already-compiled list (the #394 failure shape). The audit found the copy alive but no
 * detector on it; this pins it behaviourally: accumulate, reuse the tessellator for
 * different geometry, and the accumulated bytes must not move.
 */
class AccumulatedDrawCompileTimeCopyContractTest {

    @Test
    void anAccumulatedDrawKeepsItsBytesWhenTheTessellatorIsReused() {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            drawQuad(tessellator, 1f, 2f, 3f, 0.25, 0.5, 255, 0, 0);
            AccumulatedDraw accumulated = new AccumulatedDraw(tessellator, 0, 0, false);
            try {
                ByteBuffer copy = accumulated.drawBuffers.get(0);
                byte[] atCapture = bytes(copy);
                assertEquals(4 * accumulated.format.getVertexSize(), atCapture.length,
                        "the snapshot holds exactly the four emitted vertices");
                assertEquals(1f, copy.getFloat(0), "corner 0 x is the first packed float");
                assertEquals(2f, copy.getFloat(4), "corner 0 y");
                assertEquals(3f, copy.getFloat(8), "corner 0 z");

                tessellator.reset();
                drawQuad(tessellator, 101f, 102f, 103f, 0.75, 0.125, 0, 255, 0);

                assertArrayEquals(atCapture, bytes(copy),
                        "reusing the tessellator must not rewrite a compiled draw's payload:"
                                + " the snapshot is a copy taken at compile time, not a view");
            } finally {
                for (ByteBuffer buffer : accumulated.drawBuffers) {
                    MemoryUtilities.memFree(buffer);
                }
            }
        } finally {
            tessellator.delete();
        }
    }

    @Test
    void mergedDrawsEachKeepTheirOwnSnapshot() {
        DirectTessellator tessellator = new DirectTessellator(8192);
        try {
            drawQuad(tessellator, 4f, 5f, 6f, 0.0, 0.0, 0, 0, 255);
            AccumulatedDraw accumulated = new AccumulatedDraw(tessellator, 0, 0, false);
            try {
                byte[] first = bytes(accumulated.drawBuffers.get(0));

                tessellator.reset();
                drawQuad(tessellator, 40f, 50f, 60f, 1.0, 1.0, 255, 255, 0);
                accumulated.mergeDraw(tessellator, false);
                byte[] second = bytes(accumulated.drawBuffers.get(1));

                tessellator.reset();
                drawQuad(tessellator, 90f, 91f, 92f, 0.5, 0.5, 0, 255, 255);

                assertEquals(2, accumulated.drawBuffers.size(), "one snapshot per merged draw");
                assertArrayEquals(first, bytes(accumulated.drawBuffers.get(0)),
                        "the first snapshot survives later draws and the merge");
                assertArrayEquals(second, bytes(accumulated.drawBuffers.get(1)),
                        "the merged snapshot holds the second draw's bytes, not the third's");
                assertEquals(40f, accumulated.drawBuffers.get(1).getFloat(0),
                        "the second snapshot starts at the second draw's first corner");
            } finally {
                for (ByteBuffer buffer : accumulated.drawBuffers) {
                    MemoryUtilities.memFree(buffer);
                }
            }
        } finally {
            tessellator.delete();
        }
    }

    /** Emits one quad with texture and colour, so the packed format carries both. */
    private static void drawQuad(DirectTessellator tessellator, float x, float y, float z,
                                 double u, double v, int red, int green, int blue) {
        tessellator.startDrawing(GL11.GL_QUADS);
        tessellator.setColorRGBA(red, green, blue, 255);
        tessellator.addVertexWithUV(x, y, z, u, v);
        tessellator.addVertexWithUV(x + 1f, y, z, u, v);
        tessellator.addVertexWithUV(x + 1f, y + 1f, z, u, v);
        tessellator.addVertexWithUV(x, y + 1f, z, u, v);
        tessellator.draw();
    }

    private static byte[] bytes(ByteBuffer buffer) {
        ByteBuffer view = buffer.duplicate();
        view.rewind();
        byte[] out = new byte[view.remaining()];
        view.get(out);
        return out;
    }
}
