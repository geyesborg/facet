package org.soutalab.facet.glcompat.gtnh.client.renderer.vao;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */


import java.nio.ByteBuffer;

import org.soutalab.facet.glcompat.gtnh.client.opengl.GLCaps;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vbo.IVertexBuffer;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vbo.VertexBuffer;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormat;

/**
 * Builds VAOs around fresh VBOs. Two storage kinds are offered: mutable
 * buffers (glBufferData, reallocatable at any time, suited to changing or
 * unknown-size geometry) and immutable buffers (glBufferStorage, allocated
 * once, usually faster for static data; pass {@code GL_DYNAMIC_STORAGE_BIT}
 * in the flags when later updates are needed, {@code 0} for GPU-only data).
 * Where buffer storage is unsupported the storage factories fall back to
 * mutable allocation. An allocate* factory leaves the buffer allocated, so
 * it cannot be allocated again.
 */
public final class VAOManager {

    private static boolean vaoEnabled;

    private static final boolean vaoUnsupported;
    public static final VaoFunctions VAO;

    // The storage probe is evaluated per call, as before: no caching.
    private static IVertexBuffer createStorageVBO(VertexFormat format, int drawMode, int flags) {
        return GLCaps.bufferStorageSupported()
                ? new VertexBuffer(format, drawMode, flags)
                : new VertexBuffer(format, drawMode);
    }

    private static IVertexBuffer allocateStorageVBO(VertexFormat format, int drawMode, ByteBuffer data, int vertexCount,
            int flags) {
        return GLCaps.bufferStorageSupported()
                ? new VertexBuffer(format, drawMode, data, vertexCount, flags)
                : new VertexBuffer(format, drawMode, data, vertexCount);
    }

    // Factory tail shared by all eight creators. hasEbo is explicit (not a
    // null check) so a caller passing a null ebo keeps the indexed form.
    private static IVertexArrayObject wrap(IVertexBuffer vbo, IndexBuffer ebo, boolean hasEbo) {
        return hasEbo ? vao(vbo, ebo) : vao(vbo);
    }

    public static IVertexArrayObject vao(IVertexBuffer vbo) {
        return vaoEnabled ? new BaseVAO(vbo) : new VertexArrayUnsupported(vbo);
    }

    public static IVertexArrayObject vao(IVertexBuffer vbo, IndexBuffer ebo) {
        // The indexed form deliberately bypasses the vaoEnabled check.
        return new IndexedVAO(vbo, ebo);
    }

    public static IVertexArrayObject createMutableVAO(VertexFormat format, int drawMode) {
        return wrap(new VertexBuffer(format, drawMode), null, false);
    }

    public static IVertexArrayObject createMutableVAO(VertexFormat format, int drawMode, IndexBuffer ebo) {
        return wrap(new VertexBuffer(format, drawMode), ebo, true);
    }

    public static IVertexArrayObject allocateMutableVAO(VertexFormat format, int drawMode, ByteBuffer data,
            int vertexCount) {
        return wrap(new VertexBuffer(format, drawMode, data, vertexCount), null, false);
    }

    public static IVertexArrayObject allocateMutableVAO(VertexFormat format, int drawMode, ByteBuffer data,
            int vertexCount, IndexBuffer ebo) {
        return wrap(new VertexBuffer(format, drawMode, data, vertexCount), ebo, true);
    }

    public static IVertexArrayObject createStorageVAO(VertexFormat format, int drawMode, int flags) {
        return wrap(createStorageVBO(format, drawMode, flags), null, false);
    }

    public static IVertexArrayObject createStorageVAO(VertexFormat format, int drawMode, int flags, IndexBuffer ebo) {
        return wrap(createStorageVBO(format, drawMode, flags), ebo, true);
    }

    public static IVertexArrayObject allocateStorageVAO(VertexFormat format, int drawMode, ByteBuffer data,
            int vertexCount, int flags) {
        return wrap(allocateStorageVBO(format, drawMode, data, vertexCount, flags), null, false);
    }

    public static IVertexArrayObject allocateStorageVAO(VertexFormat format, int drawMode, ByteBuffer data,
            int vertexCount, int flags, IndexBuffer ebo) {
        return wrap(allocateStorageVBO(format, drawMode, data, vertexCount, flags), ebo, true);
    }

    public static boolean isVaoEnabled() {
        return vaoEnabled;
    }

    public static void disableVao() {
        vaoEnabled = false;
    }

    public static void enableVao() {
        vaoEnabled = !vaoUnsupported;
    }

    static {
        VAO = GLCaps.VAO;
        vaoUnsupported = VAO == null;
        vaoEnabled = !vaoUnsupported;
    }
}
