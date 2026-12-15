package org.soutalab.facet.glcompat.gtnh.client.renderer.vertex;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.gtnh.client.renderer.DirectTessellator;

/**
 * The per-vertex tessellator writer ({@code VertexFormat.writeToBuffer0(long, DirectTessellator,
 * float, float, float)}) and its reader ({@code readFromBuffer0}) run once per live glVertex call,
 * per array vertex replayed through ImmediateModeRecorder, and per vertex re-packed by
 * fixBufferFormat. They used to build a float[3] and a sub-list view plus iterators per vertex.
 * The contract: a vertex packs as position triple then the remaining elements at the format
 * stride, a late-attribute re-pack keeps every emitted position, and emitting vertices does not
 * allocate per vertex. Every assertion drives the production DirectTessellator (device-free).
 */
class VertexFormatPerVertexWriteTest {

    private static ByteBuffer written(DirectTessellator t) {
        // duplicate() resets byte order to big-endian; memPut* writes native order.
        return t.getWriteBuffer().duplicate().order(ByteOrder.nativeOrder());
    }

    @Test
    void liveVerticesPackPositionThenAttributesAtTheFormatStride() {
        DirectTessellator t = new DirectTessellator(8192);
        try {
            t.startDrawing(GL11.GL_QUADS);
            t.setColorRGBA(255, 0, 0, 255);
            t.addVertex(1.0, 2.0, 3.0);
            t.setColorRGBA(0, 255, 0, 128);
            t.addVertex(-4.5, 5.25, -6.0);
            int stride = t.getVertexFormat().getVertexSize();
            assertEquals(16, stride, "position (12) + packed colour (4)");
            ByteBuffer out = written(t);
            assertEquals(2 * stride, out.limit());
            assertEquals(1.0f, out.getFloat(0));
            assertEquals(2.0f, out.getFloat(4));
            assertEquals(3.0f, out.getFloat(8));
            assertEquals(0xFF0000FF, out.getInt(12), "colour follows the position triple");
            assertEquals(-4.5f, out.getFloat(stride));
            assertEquals(5.25f, out.getFloat(stride + 4));
            assertEquals(-6.0f, out.getFloat(stride + 8));
            assertEquals(0x8000FF00, out.getInt(stride + 12));
        } finally {
            t.delete();
        }
    }

    @Test
    void lateAttributeRepackKeepsEveryEmittedPosition() {
        DirectTessellator t = new DirectTessellator(8192);
        try {
            t.startDrawing(GL11.GL_TRIANGLES);
            t.addVertex(1, 2, 3);
            t.addVertex(4, 5, 6);
            assertEquals(12, t.getVertexFormat().getVertexSize(), "position-only before the late attribute");
            t.setBrightness(0x00F000F0); // first brightness after vertices: fixBufferFormat re-packs
            t.addVertex(7, 8, 9);
            int stride = t.getVertexFormat().getVertexSize();
            assertEquals(16, stride, "position (12) + lightmap (4)");
            ByteBuffer out = written(t);
            assertEquals(3 * stride, out.limit());
            for (int v = 0; v < 3; v++) {
                assertEquals(1 + 3 * v, out.getFloat(v * stride), "x of vertex " + v);
                assertEquals(2 + 3 * v, out.getFloat(v * stride + 4), "y of vertex " + v);
                assertEquals(3 + 3 * v, out.getFloat(v * stride + 8), "z of vertex " + v);
            }
            assertEquals(0x00F000F0, out.getInt(2 * stride + 12));
        } finally {
            t.delete();
        }
    }

    @Test
    void emittingVerticesDoesNotAllocatePerVertex() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        DirectTessellator t = new DirectTessellator(8192);
        try {
            int vertices = 200_064; // 1563 full batches of 128
            long thread = Thread.currentThread().threadId();
            long before = accounting.getThreadAllocatedBytes(thread);
            for (int i = 0; i < vertices; i++) {
                // 128 vertices x 32 B stays inside the 8 KiB base buffer: no growth, no re-pack.
                if ((i & 127) == 0) {
                    t.reset();
                    t.startDrawing(GL11.GL_QUADS);
                }
                t.setTextureUV(i * 0.001, 0.5);
                t.setColorRGBA(i & 255, 0, 0, 255);
                t.setNormal(0f, 1f, 0f);
                t.setBrightness(i);
                t.addVertex(i, -i, 0.5 * i);
            }
            long allocated = accounting.getThreadAllocatedBytes(thread) - before;

            assertEquals(128, t.getVertexCount());
            int stride = t.getVertexFormat().getVertexSize();
            assertEquals(32, stride, "position, uv, colour, normal, lightmap");
            ByteBuffer out = written(t);
            int last = vertices - 1;
            assertEquals((float) last, out.getFloat(127 * stride), "last vertex x landed");
            // Before the change each vertex allocated a float[3], a sub-list view and three
            // iterators: megabytes over these vertices before (and unless) C2 removed them.
            assertTrue(allocated < 64 * 1024,
                    "vertex emission allocated " + allocated + " bytes over " + vertices + " vertices");
        } finally {
            t.delete();
        }
    }
}
