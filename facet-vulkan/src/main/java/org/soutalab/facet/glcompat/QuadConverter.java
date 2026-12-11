package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Actinium's GLSM (Angelica lineage).
 * Original: com.gtnewhorizons.angelica.glsm, Actinium-Dev/Actinium @ ce77eed9.
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.debug.DrawDiagnostics;
import org.soutalab.facet.glcompat.debug.PerfSampler;
import org.soutalab.facet.glcompat.ffp.VAOManager;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL15;

import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;

import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAddress0;
import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAlloc;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memFree;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetByte;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetShort;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutShort;

/**
 * Shared quad-to-triangle EBO for core profile GL_QUADS emulation.
 *
 * <p>Maintains a single growable element buffer with pre-computed indices mapping
 * GL_QUADS vertex order to GL_TRIANGLES: {@code (3,0,1, 3,1,2)} per quad.
 * The sink executes with Vulkan's default FIRST provoking-vertex convention
 * and offers no LAST state, so each triangle is rotated to lead with v3:
 * under FIRST both emitted triangles then provoke from v3, which reproduces
 * GL's {@code GL_LAST_VERTEX_CONVENTION} semantics (the quad's fourth vertex
 * supplies the flat attributes) by construction. The rotation is a cyclic
 * permutation of Mesa {@code do_quad}'s LAST-path triangles
 * {@code (0,1,3), (1,2,3)}, so the b→d diagonal, coverage and winding are
 * unchanged.
 *
 * <p>Coupling warning: this rotation is only correct while the sink stays on
 * FIRST. If the sink ever gains provoking-vertex state and is switched to
 * LAST (e.g. via {@code VK_EXT_provoking_vertex}), the rotated form provokes
 * from the wrong vertex and breaks. This rotation and the matching one in
 * {@code DirectGlDrawAssembler.quadIndices} must then be unwound in the same
 * change - the two seats cannot be decided independently
 * (DIAG-SA-ADJACENT-2026-12-02).
 */
public final class QuadConverter {
    public static final int INDEX_TYPE = GL11.GL_UNSIGNED_INT;

    private static int eboId;
    private static int maxQuads;
    // The provoking convention the shared EBO's index form was built for
    // (q-1193): LAST builds the v3-lead rotation, FIRST the v0-lead natural
    // form. A mode change rebuilds the buffer in place.
    private static int builtProvokingMode = 0x8E4E;

    /** Scratch EBO for converted quad-element draws (drawQuadElementsAsTriangles). */
    private static int scratchEboId;
    private static int scratchEboCapacity; // in bytes

    private QuadConverter() {}

    /** q-1193: the guest's glProvokingVertex convention, read at conversion time. */
    private static boolean provokingFirst() {
        return GLStateManager.ctx().provokingVertexMode == 0x8E4D;
    }

    private static void ensureCapacity(int quadCount) {
        int mode = GLStateManager.ctx().provokingVertexMode;
        if (quadCount <= maxQuads && mode == builtProvokingMode) return;
        boolean first = mode == 0x8E4D; // GL_FIRST_VERTEX_CONVENTION

        // Round up to power of 2 for amortized growth
        int newMaxQuads = Math.max(256, maxQuads);
        while (newMaxQuads < quadCount) {
            newMaxQuads *= 2;
        }

        if (eboId == 0) {
            eboId = EXECUTOR.genBuffers();
        }

        // Generate index data: 6 ints per quad
        final ByteBuffer indexData = memAlloc(newMaxQuads * 6 * 4);
        long ptr = memAddress0(indexData);
        for (int i = 0; i < newMaxQuads; i++) {
            final int base = i * 4;
            // LAST: rotated so v3 leads both triangles (sink FIRST then
            // provokes from v3, reproducing GL_LAST semantics). FIRST: v0
            // leads both, the vertex GL_FIRST names for the whole quad.
            int lead = first ? base : base + 3;
            memPutInt(ptr, lead);
            memPutInt(ptr + 4, first ? base + 1 : base);
            memPutInt(ptr + 8, first ? base + 2 : base + 1);
            memPutInt(ptr + 12, lead);
            memPutInt(ptr + 16, first ? base + 2 : base + 1);
            memPutInt(ptr + 20, first ? base + 3 : base + 2);
            ptr += 24;
        }

        // EBO binds must update GLStateManager too; otherwise drawElements can treat a non-zero
        // index offset as a client pointer when the real EBO binding is stale.
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
        EXECUTOR.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, indexData, GL15.GL_STATIC_DRAW);
        builtProvokingMode = mode;

        memFree(indexData);
        maxQuads = newMaxQuads;
    }

    /**
     * Attach the shared quad index buffer to the currently bound Actinium-owned VAO.
     * The caller must have selected the VAO before invoking this method.
     */
    public static synchronized void attachSharedEboToCurrentVao() {
        ensureCapacity(1);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
    }

    static boolean needsSharedEboBind(int currentEbo, int sharedEbo) {
        return currentEbo != sharedEbo;
    }

    /**
     * Convert a GL_QUADS glDrawArrays call to indexed GL_TRIANGLES.
     * Binds the shared EBO to the current VAO and issues glDrawElements.
     *
     * @param first       first vertex index (must be aligned to quad boundary, i.e. multiple of 4)
     * @param vertexCount number of vertices (must be multiple of 4)
     */
    public static synchronized void drawQuadsAsTriangles(int first, int vertexCount) {
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.QUAD_ARRAYS) : 0L;
        assert first % 4 == 0 : "QuadConverter: first (" + first + ") must be a multiple of 4";
        assert vertexCount % 4 == 0 : "QuadConverter: vertexCount (" + vertexCount + ") must be a multiple of 4";
        final int quadCount = vertexCount / 4;
        final int prevEbo = GLStateManager.getBoundEBO();
        ensureCapacity(first / 4 + quadCount);
        // External native GL code can detach the shared EBO without updating GLStateManager,
        // so rebind unconditionally before every indexed draw.
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
        // Index offset: first vertex / 4 quads * 6 indices * 4 bytes per int
        final long indexOffset = (long) (first / 4) * 6 * 4;
        DrawDiagnostics.logQuadConversion(first, vertexCount, eboId, prevEbo, indexOffset);
        EXECUTOR.drawElements(GL11.GL_TRIANGLES, quadCount * 6, INDEX_TYPE, indexOffset);
        if (prevEbo != eboId) {
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEbo);
        }
        if (perfDebugEnabled) {
            PerfSampler.end(PerfSampler.Stage.QUAD_ARRAYS, perfStart);
        }
    }

    /**
     * Convert an instanced GL_QUADS glDrawArrays call to indexed GL_TRIANGLES.
     */
    public static synchronized void drawQuadsAsTrianglesInstanced(int first, int vertexCount, int primcount) {
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.QUAD_ARRAYS) : 0L;
        assert first % 4 == 0 : "QuadConverter: first (" + first + ") must be a multiple of 4";
        assert vertexCount % 4 == 0 : "QuadConverter: vertexCount (" + vertexCount + ") must be a multiple of 4";
        final int quadCount = vertexCount / 4;
        final int prevEbo = GLStateManager.getBoundEBO();
        ensureCapacity(first / 4 + quadCount);
        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, eboId);
        final long indexOffset = (long) (first / 4) * 6 * 4;
        EXECUTOR.drawElementsInstanced(GL11.GL_TRIANGLES, quadCount * 6, INDEX_TYPE, indexOffset, primcount);
        if (prevEbo != eboId) {
            GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEbo);
        }
        if (perfDebugEnabled) {
            PerfSampler.end(PerfSampler.Stage.QUAD_ARRAYS, perfStart);
        }
    }

    /**
     * Upload converted triangle indices to the scratch EBO and draw.
     * Saves/restores the caller's EBO binding so subsequent indexed draws
     * (or glGetBufferSubData reads) still see the original EBO.
     *
     * @param dst            off-heap buffer with triangle index data (freed by this method)
     * @param triIndexCount  number of triangle indices
     * @param indexType       GL_UNSIGNED_INT or GL_UNSIGNED_SHORT
     * @param bytesPerIndex  bytes per index element
     */
    private static void uploadAndDraw(ByteBuffer dst, int triIndexCount, int indexType, int bytesPerIndex) {
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.QUAD_SCRATCH_UPLOAD_DRAW) : 0L;
        final int needed = triIndexCount * bytesPerIndex;
        final int prevEbo = GLStateManager.getBoundEBO();

        if (scratchEboId == 0) {
            scratchEboId = EXECUTOR.genBuffers();
        }

        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, scratchEboId);

        if (needed > scratchEboCapacity) {
            // Power-of-2 growth — allocate full capacity, upload actual data
            int newCap = Math.max(4096, scratchEboCapacity);
            while (newCap < needed) newCap *= 2;
            EXECUTOR.bufferData(GL15.GL_ELEMENT_ARRAY_BUFFER, newCap, GL15.GL_STREAM_DRAW);
            scratchEboCapacity = newCap;
        }
        EXECUTOR.bufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, 0, dst);

        EXECUTOR.drawElements(GL11.GL_TRIANGLES, triIndexCount, indexType, 0L);

        GLSMBuffers.glBindBuffer(GL15.GL_ELEMENT_ARRAY_BUFFER, prevEbo);
        memFree(dst);
        if (perfDebugEnabled) {
            PerfSampler.end(PerfSampler.Stage.QUAD_SCRATCH_UPLOAD_DRAW, perfStart);
        }
    }

    /**
     * Convert an indexed GL_QUADS draw to GL_TRIANGLES by reading the source EBO,
     * building a triangle index buffer, and issuing the converted draw.
     *
     * @param indexCount number of quad indices (must be multiple of 4)
     * @param type       GL_UNSIGNED_INT, GL_UNSIGNED_SHORT, or GL_UNSIGNED_BYTE
     * @param offset     byte offset into the currently bound EBO
     */
    public static synchronized void drawQuadElementsAsTriangles(int indexCount, int type, long offset) {
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.QUAD_ELEMENTS) : 0L;
        if (indexCount == 0) {
            if (perfDebugEnabled) {
                PerfSampler.end(PerfSampler.Stage.QUAD_ELEMENTS, perfStart);
            }
            return;
        }
        assert indexCount % 4 == 0 : "QuadConverter: indexCount must be multiple of 4";
        final int quadCount = indexCount / 4;
        final int triIndexCount = quadCount * 6;

        final int bytesPerIndex = VAOManager.Attrib.glTypeSizeBytes(type);

        // Read source indices from caller's EBO
        final ByteBuffer src = memAlloc(indexCount * bytesPerIndex);
        EXECUTOR.getBufferSubData(GL15.GL_ELEMENT_ARRAY_BUFFER, offset, src);
        final long srcAddr = memAddress0(src);

        // Allocate output as GL_UNSIGNED_INT
        final ByteBuffer dst = memAlloc(triIndexCount * 4);
        final long dstAddr = memAddress0(dst);

        for (int i = 0; i < quadCount; i++) {
            final int a, b, c, d;
            switch (type) {
                case GL11.GL_UNSIGNED_INT -> {
                    final long p = srcAddr + (long) i * 16;
                    a = memGetInt(p); b = memGetInt(p + 4); c = memGetInt(p + 8); d = memGetInt(p + 12);
                }
                case GL11.GL_UNSIGNED_SHORT -> {
                    final long p = srcAddr + (long) i * 8;
                    a = memGetShort(p) & 0xFFFF; b = memGetShort(p + 2) & 0xFFFF;
                    c = memGetShort(p + 4) & 0xFFFF; d = memGetShort(p + 6) & 0xFFFF;
                }
                default /* GL_UNSIGNED_BYTE */ -> {
                    final long p = srcAddr + (long) i * 4;
                    a = memGetByte(p) & 0xFF; b = memGetByte(p + 1) & 0xFF;
                    c = memGetByte(p + 2) & 0xFF; d = memGetByte(p + 3) & 0xFF;
                }
            }
            // Rotated (d,a,b), (d,b,c): v3 leads both triangles, so under the
            // sink's FIRST provoking convention v3 provokes for both
            // (GL_LAST_VERTEX_CONVENTION semantics; see class javadoc).
            final long o = (long) i * 24;
            boolean first = provokingFirst();
            memPutInt(dstAddr + o, first ? a : d);
            memPutInt(dstAddr + o + 4, first ? b : a);
            memPutInt(dstAddr + o + 8, first ? c : b);
            memPutInt(dstAddr + o + 12, first ? a : d);
            memPutInt(dstAddr + o + 16, first ? c : b);
            memPutInt(dstAddr + o + 20, first ? d : c);
        }

        memFree(src);
        uploadAndDraw(dst, triIndexCount, GL11.GL_UNSIGNED_INT, 4);
        if (perfDebugEnabled) {
            PerfSampler.end(PerfSampler.Stage.QUAD_ELEMENTS, perfStart);
        }
    }

    /**
     * Convert a client-side IntBuffer of quad indices to triangles.
     */
    public static synchronized void drawQuadElementsAsTriangles(IntBuffer indices) {
        final int indexCount = indices.remaining();
        if (indexCount == 0) return;
        assert indexCount % 4 == 0;
        final int quadCount = indexCount / 4;
        final int triIndexCount = quadCount * 6;

        final ByteBuffer dst = memAlloc(triIndexCount * 4);
        final long dstAddr = memAddress0(dst);
        final int basePos = indices.position();

        for (int i = 0; i < quadCount; i++) {
            final int base = basePos + i * 4;
            final int a = indices.get(base), b = indices.get(base + 1), c = indices.get(base + 2), d = indices.get(base + 3);
            final long o = (long) i * 24;
            // Rotated (d,a,b), (d,b,c) — v3 leads; see class javadoc.
            boolean first = provokingFirst();
            memPutInt(dstAddr + o, first ? a : d);     memPutInt(dstAddr + o + 4, first ? b : a);  memPutInt(dstAddr + o + 8, first ? c : b);
            memPutInt(dstAddr + o + 12, first ? a : d); memPutInt(dstAddr + o + 16, first ? c : b); memPutInt(dstAddr + o + 20, first ? d : c);
        }

        uploadAndDraw(dst, triIndexCount, GL11.GL_UNSIGNED_INT, 4);
    }

    /**
     * Convert a client-side ShortBuffer of quad indices to triangles.
     */
    public static synchronized void drawQuadElementsAsTriangles(ShortBuffer indices) {
        final int indexCount = indices.remaining();
        if (indexCount == 0) return;
        assert indexCount % 4 == 0;
        final int quadCount = indexCount / 4;
        final int triIndexCount = quadCount * 6;

        final ByteBuffer dst = memAlloc(triIndexCount * 2);
        final long dstAddr = memAddress0(dst);
        final int basePos = indices.position();

        for (int i = 0; i < quadCount; i++) {
            final int base = basePos + i * 4;
            final short a = indices.get(base), b = indices.get(base + 1), c = indices.get(base + 2), d = indices.get(base + 3);
            final long o = (long) i * 12;
            // Rotated (d,a,b), (d,b,c) — v3 leads; see class javadoc.
            boolean first = provokingFirst();
            memPutShort(dstAddr + o, first ? a : d);     memPutShort(dstAddr + o + 2, first ? b : a);  memPutShort(dstAddr + o + 4, first ? c : b);
            memPutShort(dstAddr + o + 6, first ? a : d); memPutShort(dstAddr + o + 8, first ? c : b);  memPutShort(dstAddr + o + 10, first ? d : c);
        }

        uploadAndDraw(dst, triIndexCount, GL11.GL_UNSIGNED_SHORT, 2);
    }

    /**
     * Convert a client-side ByteBuffer of quad indices (type-agnostic) to triangles.
     */
    public static synchronized void drawQuadElementsAsTriangles(int count, int type, ByteBuffer indices) {
        if (count == 0) return;
        assert count % 4 == 0;
        final int quadCount = count / 4;
        final int triIndexCount = quadCount * 6;
        final long srcAddr = memAddress0(indices) + indices.position();

        final ByteBuffer dst = memAlloc(triIndexCount * 4);
        final long dstAddr = memAddress0(dst);

        for (int i = 0; i < quadCount; i++) {
            final int a, b, c, d;
            switch (type) {
                case GL11.GL_UNSIGNED_INT -> {
                    final long p = srcAddr + (long) i * 16;
                    a = memGetInt(p); b = memGetInt(p + 4); c = memGetInt(p + 8); d = memGetInt(p + 12);
                }
                case GL11.GL_UNSIGNED_SHORT -> {
                    final long p = srcAddr + (long) i * 8;
                    a = memGetShort(p) & 0xFFFF; b = memGetShort(p + 2) & 0xFFFF;
                    c = memGetShort(p + 4) & 0xFFFF; d = memGetShort(p + 6) & 0xFFFF;
                }
                case GL11.GL_UNSIGNED_BYTE -> {
                    final long p = srcAddr + (long) i * 4;
                    a = memGetByte(p) & 0xFF; b = memGetByte(p + 1) & 0xFF;
                    c = memGetByte(p + 2) & 0xFF; d = memGetByte(p + 3) & 0xFF;
                }
                default -> { memFree(dst); return; }
            }
            final long o = (long) i * 24;
            // Rotated (d,a,b), (d,b,c) — v3 leads; see class javadoc.
            boolean first = provokingFirst();
            memPutInt(dstAddr + o, first ? a : d);     memPutInt(dstAddr + o + 4, first ? b : a);  memPutInt(dstAddr + o + 8, first ? c : b);
            memPutInt(dstAddr + o + 12, first ? a : d); memPutInt(dstAddr + o + 16, first ? c : b); memPutInt(dstAddr + o + 20, first ? d : c);
        }

        uploadAndDraw(dst, triIndexCount, GL11.GL_UNSIGNED_INT, 4);
    }

    /**
     * Read one index at {@code srcAddr + i * sizeof(srcType)} and return its
     * zero-extended unsigned value.
     */
    private static int readIndex(long srcAddr, int srcType, int i) {
        return switch (srcType) {
            case GL11.GL_UNSIGNED_BYTE  -> memGetByte(srcAddr + i)          & 0xFF;
            case GL11.GL_UNSIGNED_SHORT -> memGetShort(srcAddr + i * 2L)    & 0xFFFF;
            case GL11.GL_UNSIGNED_INT   -> memGetInt(srcAddr + i * 4L);
            default -> throw new IllegalArgumentException("unsupported index type 0x" + Integer.toHexString(srcType));
        };
    }

    /**
     * Write one index at {@code dstAddr + i * sizeof(dstType)}.
     */
    private static void writeIndex(long dstAddr, int dstType, int i, int value) {
        switch (dstType) {
            case GL11.GL_UNSIGNED_SHORT -> memPutShort(dstAddr + i * 2L, (short) value);
            case GL11.GL_UNSIGNED_INT   -> memPutInt(dstAddr + i * 4L, value);
            default -> throw new IllegalArgumentException("unsupported index type 0x" + Integer.toHexString(dstType));
        }
    }

    /**
     * Read {@code quadCount} quads from {@code srcAddr} and emit 6 triangle indices
     * per quad at {@code dstAddr} as {@code (d,a,b), (d,b,c)}: each triangle is
     * rotated to lead with v3 so that, under the sink's FIRST provoking-vertex
     * convention, v3 provokes for both triangles — reproducing
     * {@code GL_LAST_VERTEX_CONVENTION} semantics by construction. The rotation
     * is a cyclic permutation of Mesa's {@code do_quad} LAST-path triangles
     * {@code (a,b,d), (b,c,d)}; the diagonal still runs b→d and winding is
     * unchanged.
     *
     * <p>Caller allocates dst of size {@code quadCount * 6 * sizeof(dstType)}.
     *
     * <p>Supported src types: {@code GL_UNSIGNED_BYTE} / {@code GL_UNSIGNED_SHORT}
     * / {@code GL_UNSIGNED_INT}. Supported dst types: {@code GL_UNSIGNED_SHORT} /
     * {@code GL_UNSIGNED_INT}. Widening only.
     */
    public static void triangulateQuads(long srcAddr, int srcType, long dstAddr, int dstType, int quadCount) {
        triangulateQuads(srcAddr, srcType, dstAddr, dstType, quadCount, 0);
    }

    /**
     * Same as {@link #triangulateQuads(long, int, long, int, int)} but subtracts
     * {@code minVtx} from every emitted index, rebasing to a 0-based buffer in
     * one pass.
     */
    public static void triangulateQuads(long srcAddr, int srcType, long dstAddr, int dstType, int quadCount, int minVtx) {
        boolean first = provokingFirst();
        for (int i = 0; i < quadCount; i++) {
            final int a = readIndex(srcAddr, srcType, i * 4)     - minVtx;
            final int b = readIndex(srcAddr, srcType, i * 4 + 1) - minVtx;
            final int c = readIndex(srcAddr, srcType, i * 4 + 2) - minVtx;
            final int d = readIndex(srcAddr, srcType, i * 4 + 3) - minVtx;
            final int o = i * 6;
            writeIndex(dstAddr, dstType, o,     first ? a : d);
            writeIndex(dstAddr, dstType, o + 1, first ? b : a);
            writeIndex(dstAddr, dstType, o + 2, first ? c : b);
            writeIndex(dstAddr, dstType, o + 3, first ? a : d);
            writeIndex(dstAddr, dstType, o + 4, first ? c : b);
            writeIndex(dstAddr, dstType, o + 5, first ? d : c);
        }
    }

    /**
     * Copy {@code count} indices from {@code srcAddr} to {@code dstAddr}, converting
     * from {@code srcType} to {@code dstType}.
     *
     * <p>Supported src types: {@code GL_UNSIGNED_BYTE} / {@code GL_UNSIGNED_SHORT} /
     * {@code GL_UNSIGNED_INT}. Supported dst types: {@code GL_UNSIGNED_SHORT} /
     * {@code GL_UNSIGNED_INT}. Widening only; narrowing is rejected by
     * {@link #writeIndex(long, int, int, int) writeIndex}.
     */
    public static void widenIndices(long srcAddr, int srcType, long dstAddr, int dstType, int count) {
        widenIndices(srcAddr, srcType, dstAddr, dstType, count, 0);
    }

    /**
     * Same as {@link #widenIndices(long, int, long, int, int)} but subtracts
     * {@code minVtx} from every written index in one pass.
     */
    public static void widenIndices(long srcAddr, int srcType, long dstAddr, int dstType, int count, int minVtx) {
        for (int i = 0; i < count; i++) {
            writeIndex(dstAddr, dstType, i, readIndex(srcAddr, srcType, i) - minVtx);
        }
    }

    /**
     * Scan {@code count} indices at {@code srcAddr} of {@code srcType}. Returns
     * {@code (max << 32) | (min & 0xFFFFFFFFL)} or {@code -1L} for an unsupported
     * type or empty range.
     */
    public static long scanMinMaxIndex(long srcAddr, int srcType, int count) {
        if (count <= 0) return -1L;
        long min = Long.MAX_VALUE;
        long max = Long.MIN_VALUE;
        switch (srcType) {
            case GL11.GL_UNSIGNED_BYTE -> {
                for (int i = 0; i < count; i++) {
                    final int v = memGetByte(srcAddr + i) & 0xFF;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
            }
            case GL11.GL_UNSIGNED_SHORT -> {
                for (int i = 0; i < count; i++) {
                    final int v = memGetShort(srcAddr + i * 2L) & 0xFFFF;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
            }
            case GL11.GL_UNSIGNED_INT -> {
                for (int i = 0; i < count; i++) {
                    final long v = memGetInt(srcAddr + i * 4L) & 0xFFFFFFFFL;
                    if (v < min) min = v;
                    if (v > max) max = v;
                }
                // readIndex / writeIndex / rebase all route UINT through signed int.
                // Reject the > 2^31 slice so the caller bails rather than silently
                // emitting negative indices. MC never hits this in practice.
                if (max > Integer.MAX_VALUE) return -1L;
            }
            default -> {
                return -1L;
            }
        }
        return (max << 32) | (min & 0xFFFFFFFFL);
    }

    /**
     * Clean up the shared EBO.
     */
    public static synchronized void destroy() {
        if (eboId != 0) {
            GLSMBuffers.glDeleteBuffers(eboId);
            eboId = 0;
            maxQuads = 0;
        }
        if (scratchEboId != 0) {
            GLSMBuffers.glDeleteBuffers(scratchEboId);
            scratchEboId = 0;
            scratchEboCapacity = 0;
        }
    }
}
