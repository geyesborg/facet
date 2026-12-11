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

    static final int EBO_DATA_TYPE = GL11.GL_UNSIGNED_SHORT;
    static final int EBO_DATA_SIZE = 2; // short
    /** Quad corner offsets in emission order: triangles (0,1,2) and (2,3,0). */
    private static final int[] QUAD_TRIANGLE_OFFSETS = {0, 1, 2, 2, 3, 0};
    private int id;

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
        upload(data);
        memFree(data);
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
     * Allocates a buffer that contains the needed indices to map GL_QUADS into GL_TRIANGLES.
     * <p>
     * Buffer must be freed via {@link org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities#memFree(ByteBuffer)} afterwards.
     */
    private static ByteBuffer createQuadEBOBuffer(int start, int end) {
        final int quadCount = (end - start) / 4;
        final ByteBuffer data = memAlloc(quadCount * 6 * EBO_DATA_SIZE);
        long ptr = memAddress0(data);
        for (int i = 0; i < quadCount; i++) {
            final int base = start + i * 4;
            for (int k = 0; k < QUAD_TRIANGLE_OFFSETS.length; k++) {
                memPutShort(ptr + k * EBO_DATA_SIZE, (short) (base + QUAD_TRIANGLE_OFFSETS[k]));
            }
            ptr += QUAD_TRIANGLE_OFFSETS.length * EBO_DATA_SIZE;
        }
        return data;
    }

    public static IndexBuffer convertQuadsToTrigs(int vertexCount) {
        return convertQuadsToTrigs(0, vertexCount);
    }

    public static IndexBuffer convertQuadsToTrigs(int start, int end) {
        final IndexBuffer ebo = new IndexBuffer();

        final ByteBuffer data = createQuadEBOBuffer(start, end);
        ebo.allocateImmutable(data);

        memFree(data);

        return ebo;
    }
}
