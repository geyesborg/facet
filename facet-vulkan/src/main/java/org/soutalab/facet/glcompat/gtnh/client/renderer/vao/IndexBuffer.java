package org.soutalab.facet.glcompat.gtnh.client.renderer.vao;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.*;

import java.nio.ByteBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL44;

import org.soutalab.facet.glcompat.gtnh.client.opengl.GLCaps;

public final class IndexBuffer {

    /** Quad corner offsets in emission order: triangles (0,1,2) and (2,3,0). */
    private static final int[] QUAD_TRIANGLE_OFFSETS = {0, 1, 2, 2, 3, 0};
    /** Highest vertex index a GL_UNSIGNED_SHORT index can name. */
    private static final int MAX_SHORT_INDEX = 0xFFFF;
    private int id;
    // The element type of the indices this buffer holds. Quad indices are
    // built as GL_UNSIGNED_SHORT while every vertex index fits and widen to
    // GL_UNSIGNED_INT past that: a display-list format group accumulates its
    // start across draws, so a large list crosses 65536 vertices and the
    // short cast silently wrapped its later indices onto the first vertices.
    // The draw reads the type from the buffer that holds the indices, so the
    // two can never disagree. Raw ByteBuffer uploads keep the current type.
    private int indexType = GL11.GL_UNSIGNED_SHORT;
    private int indexSize = 2;

    /** The GL element type of the indices currently held. */
    int indexType() {
        return indexType;
    }

    /** Bytes per index of the type currently held. */
    int indexSize() {
        return indexSize;
    }

    public IndexBuffer() {
        id = GL15.glGenBuffers();
    }

    public void bind() {
        bindElementBuffer(id);
    }

    public void unbind() {
        bindElementBuffer(0);
    }

    private static void bindElementBuffer(int id) {
        GL15.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, id);
    }

    /** Binds, stores, unbinds. No try/finally (kept as-is). */
    private void store(ByteBuffer data, Runnable storeCall) {
        bind();
        storeCall.run();
        unbind();
    }

    public void delete() {
        if (id > 0) {
            GL15.glDeleteBuffers(id);
            id = -1;
        }
    }

    public void allocateImmutable(ByteBuffer data) {
        if (GLCaps.bufferStorageSupported()) {
            store(data, () -> GL44.glBufferStorage(GL15.GL_ELEMENT_ARRAY_BUFFER, data, 0));
            return;
        }

        upload(data);
    }

    public void upload(ByteBuffer data) {
        store(data, () -> GL15.glBufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, data, GL15.GL_STATIC_DRAW));
    }

    public void upload(int vertexCount) {
        upload(0, vertexCount);
    }

    public void upload(int start, int end) {
        final ByteBuffer data = createQuadEBOBuffer(start, end);
        try {
            upload(data);
        } finally {
            memFree(data);
        }
        // Only once the upload landed: a failed upload leaves the old
        // indices in place, and the type must keep describing those.
        indexType = indexTypeFor(start, end);
        indexSize = indexType == GL11.GL_UNSIGNED_INT ? 4 : 2;
    }

    public int getId() {
        return this.id;
    }

    /**
     * Allocates a buffer that contains the needed indices to map GL_QUADS into GL_TRIANGLES.
     * <p>
     * Buffer must be freed via {@link org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities#memFree(ByteBuffer)} afterwards.
     */
    private static ByteBuffer createQuadEBOBuffer(int vertexCount) {
        return createQuadEBOBuffer(0, vertexCount);
    }

    /**
     * The element type quad indices for vertices {@code [start, end)} need:
     * GL_UNSIGNED_SHORT while the highest emitted index fits, GL_UNSIGNED_INT
     * once it would wrap. Only whole quads emit indices, so a trailing
     * partial quad does not widen the buffer.
     */
    static int indexTypeFor(int start, int end) {
        checkRange(start, end);
        final long quadCount = (end - start) / 4;
        final long highest = quadCount == 0 ? -1 : start + quadCount * 4 - 1;
        return highest > MAX_SHORT_INDEX ? GL11.GL_UNSIGNED_INT : GL11.GL_UNSIGNED_SHORT;
    }

    private static void checkRange(int start, int end) {
        if (start < 0 || end < start) {
            throw new IllegalArgumentException(
                    "quad vertex range must satisfy 0 <= start <= end: " + start + ".." + end);
        }
    }

    /**
     * Allocates a buffer that contains the needed indices to map GL_QUADS into GL_TRIANGLES.
     * <p>
     * Buffer must be freed via {@link org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities#memFree(ByteBuffer)} afterwards.
     */
    static ByteBuffer createQuadEBOBuffer(int start, int end) {
        checkRange(start, end);
        final int quadCount = (end - start) / 4;
        final boolean wide = indexTypeFor(start, end) == GL11.GL_UNSIGNED_INT;
        final int indexSize = wide ? 4 : 2;
        final long bytes = (long) quadCount * QUAD_TRIANGLE_OFFSETS.length * indexSize;
        if (bytes > Integer.MAX_VALUE) {
            throw new IllegalArgumentException(
                    "quad index buffer too large: " + quadCount + " quads need " + bytes + " bytes");
        }
        final ByteBuffer data = memAlloc((int) bytes);
        long ptr = memAddress0(data);
        for (int i = 0; i < quadCount; i++) {
            final int base = start + i * 4;
            for (int k = 0; k < QUAD_TRIANGLE_OFFSETS.length; k++) {
                if (wide) {
                    memPutInt(ptr + (long) k * indexSize, base + QUAD_TRIANGLE_OFFSETS[k]);
                } else {
                    memPutShort(ptr + (long) k * indexSize, (short) (base + QUAD_TRIANGLE_OFFSETS[k]));
                }
            }
            ptr += (long) QUAD_TRIANGLE_OFFSETS.length * indexSize;
        }
        return data;
    }

    public static IndexBuffer convertQuadsToTrigs(int vertexCount) {
        return convertQuadsToTrigs(0, vertexCount);
    }

    public static IndexBuffer convertQuadsToTrigs(int start, int end) {
        // Build (and validate) before generating a buffer name, so a refused
        // range leaves no orphaned GL buffer behind.
        final ByteBuffer data = createQuadEBOBuffer(start, end);
        final IndexBuffer ebo = new IndexBuffer();
        try {
            ebo.allocateImmutable(data);
        } finally {
            memFree(data);
        }
        ebo.indexType = indexTypeFor(start, end);
        ebo.indexSize = ebo.indexType == GL11.GL_UNSIGNED_INT ? 4 : 2;
        return ebo;
    }
}
