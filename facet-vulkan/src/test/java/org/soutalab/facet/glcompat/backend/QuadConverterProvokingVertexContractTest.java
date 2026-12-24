package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAddress0;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAlloc;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memFree;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetInt;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memGetShort;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutByte;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutInt;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memPutShort;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMVertexInput;
import org.soutalab.facet.glcompat.QuadConverter;

/**
 * The provoking-vertex contract for {@link QuadConverter} (GLSM/FFP quad
 * emulation), the adjacent seat of R-287 S-A diagnosed in
 * DIAG-SA-ADJACENT-2026-12-02. The converter used to emit Mesa's
 * {@code do_quad} LAST-path triangles {@code (a,b,d), (b,c,d)} on the claim
 * that {@code GL_LAST_VERTEX_CONVENTION} makes both triangles share v3 as
 * provoking vertex. The sink offers no provoking-vertex state, so Vulkan's
 * default FIRST convention actually provoked from {@code a} (triangle 1) and
 * {@code b} (triangle 2) - not the {@code d} GL semantics require, and not
 * even the same vertex for both halves of one quad.
 *
 * <p>The pinned shape: every entrance emits the rotation
 * {@code (d,a,b), (d,b,c)} - a cyclic permutation of the Mesa form, so the
 * b-d diagonal, coverage and winding are unchanged, and under FIRST both
 * triangles lead with (and therefore provoke from) the quad's fourth vertex,
 * reproducing GL_LAST semantics by construction, in the same form as the
 * {@code DirectGlDrawAssembler.quadIndices} rotation pinned by
 * {@link DirectGlQuadProvokingVertexContractTest}.
 *
 * <p>The draw entrances are observed through the executor's buffer shadows:
 * the converted index stream each variant uploads to the scratch EBO (and
 * the shared EBO's pre-computed pattern) is read back with
 * {@code getBufferSubData}, which answers from the shadow.
 *
 * <p>Like the S-A pin, this shape holds only while the sink stays on FIRST:
 * switching the sink to LAST via {@code VK_EXT_provoking_vertex} requires
 * unwinding this rotation together with the {@code quadIndices} rotation
 * (see the {@link QuadConverter} class javadoc).
 */
final class QuadConverterProvokingVertexContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** One quad whose four index values are pairwise distinct and non-positional. */
    private static final int[] QUAD = {10, 11, 12, 13};
    private static final int[] QUAD_ROTATION = {13, 10, 11, 13, 11, 12};

    private DirectGlExecutor executor;

    @BeforeEach
    void connectSink() {
        executor = DirectGlExecutor.EXECUTOR;
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        linkProgram();
        int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
    }

    @AfterEach
    void disconnectSink() {
        // Same hand-back as DirectGlStreamingDrawUvContractTest: the GLSM
        // context is process-wide in this JVM.
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
        executor.setSink(null);
    }

    // -- shared EBO pattern ------------------------------------------------------

    @Test
    void sharedEboPatternLeadsBothTrianglesWithTheFourthVertex() {
        QuadConverter.attachSharedEboToCurrentVao();

        int[] pattern = readBoundEboInts(12);
        int[] expected = {3, 0, 1, 3, 1, 2, 7, 4, 5, 7, 5, 6};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], pattern[i], "shared EBO index " + i);
        }
    }

    // -- drawQuadElementsAsTriangles variants ------------------------------------

    @Test
    void elementBufferVariantLeadsBothTrianglesWithTheFourthVertex() throws Exception {
        int source = executor.genBuffers();
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, source);
        ByteBuffer indices = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(QUAD);
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);

        QuadConverter.drawQuadElementsAsTriangles(4, GL_UNSIGNED_INT, 0L);

        assertScratchInts(QUAD_ROTATION);
    }

    @Test
    void intBufferVariantLeadsBothTrianglesWithTheFourthVertex() throws Exception {
        IntBuffer indices = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder()).asIntBuffer();
        indices.put(QUAD);
        indices.flip();

        QuadConverter.drawQuadElementsAsTriangles(indices);

        assertScratchInts(QUAD_ROTATION);
    }

    @Test
    void shortBufferVariantLeadsBothTrianglesWithTheFourthVertex() throws Exception {
        ShortBuffer indices = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int v : QUAD) {
            indices.put((short) v);
        }
        indices.flip();

        QuadConverter.drawQuadElementsAsTriangles(indices);

        int scratch = scratchEboId();
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, scratch);
        ByteBuffer out = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ELEMENT_ARRAY_BUFFER, 0L, out);
        for (int i = 0; i < QUAD_ROTATION.length; i++) {
            assertEquals(QUAD_ROTATION[i], out.getShort(i * 2) & 0xFFFF, "scratch index " + i);
        }
    }

    @Test
    void byteBufferVariantLeadsBothTrianglesWithTheFourthVertex() throws Exception {
        ByteBuffer indices = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        indices.asIntBuffer().put(QUAD);

        QuadConverter.drawQuadElementsAsTriangles(4, GL_UNSIGNED_INT, indices);

        assertScratchInts(QUAD_ROTATION);
    }

    @Test
    void intBufferVariantRotatesEveryQuadOfAMultiQuadDraw() throws Exception {
        // Perf seat 48 (#1822): the provoking mode is snapshotted once per
        // draw instead of re-read per quad; every quad of the draw must
        // still get the same rotation the per-quad read produced.
        int[] quads = {10, 11, 12, 13, 20, 21, 22, 23, 30, 31, 32, 33};
        IntBuffer indices = ByteBuffer.allocateDirect(quads.length * 4)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
        indices.put(quads);
        indices.flip();

        QuadConverter.drawQuadElementsAsTriangles(indices);

        assertScratchInts(new int[] {13, 10, 11, 13, 11, 12,
                23, 20, 21, 23, 21, 22, 33, 30, 31, 33, 31, 32});
    }

    @Test
    void shortBufferVariantRotatesEveryQuadOfAMultiQuadDraw() throws Exception {
        int[] quads = {10, 11, 12, 13, 20, 21, 22, 23};
        ShortBuffer indices = ByteBuffer.allocateDirect(quads.length * 2)
                .order(ByteOrder.nativeOrder()).asShortBuffer();
        for (int v : quads) {
            indices.put((short) v);
        }
        indices.flip();

        QuadConverter.drawQuadElementsAsTriangles(indices);

        int scratch = scratchEboId();
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, scratch);
        ByteBuffer out = ByteBuffer.allocateDirect(24).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ELEMENT_ARRAY_BUFFER, 0L, out);
        int[] expected = {13, 10, 11, 13, 11, 12, 23, 20, 21, 23, 21, 22};
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], out.getShort(i * 2) & 0xFFFF, "scratch index " + i);
        }
    }

    // -- triangulateQuads ----------------------------------------------------------

    @Test
    void triangulateQuadsLeadsBothTrianglesWithTheFourthVertex() {
        int[] quads = {10, 11, 12, 13, 20, 21, 22, 23};
        ByteBuffer src = memAlloc(quads.length * 4);
        ByteBuffer dst = memAlloc(quads.length * 6 * 4);
        try {
            long srcAddr = memAddress0(src);
            for (int i = 0; i < quads.length; i++) {
                memPutInt(srcAddr + i * 4L, quads[i]);
            }
            QuadConverter.triangulateQuads(srcAddr, GL_UNSIGNED_INT,
                    memAddress0(dst), GL_UNSIGNED_INT, 2);
            long dstAddr = memAddress0(dst);
            int[] expected = {13, 10, 11, 13, 11, 12, 23, 20, 21, 23, 21, 22};
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], memGetInt(dstAddr + i * 4L), "triangulated index " + i);
            }
        } finally {
            memFree(src);
            memFree(dst);
        }
    }

    @Test
    void triangulateQuadsConvertsAcrossIndexTypes() {
        // BYTE source -> SHORT destination.
        ByteBuffer src = memAlloc(4);
        ByteBuffer dst = memAlloc(6 * 2);
        try {
            long srcAddr = memAddress0(src);
            for (int i = 0; i < 4; i++) {
                memPutByte(srcAddr + i, (byte) (5 + i));
            }
            QuadConverter.triangulateQuads(srcAddr, GL_UNSIGNED_BYTE,
                    memAddress0(dst), GL_UNSIGNED_SHORT, 1);
            long dstAddr = memAddress0(dst);
            int[] expected = {8, 5, 6, 8, 6, 7};
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], memGetShort(dstAddr + i * 2L) & 0xFFFF,
                        "triangulated index " + i);
            }
        } finally {
            memFree(src);
            memFree(dst);
        }
    }

    @Test
    void triangulateQuadsRebaseSubtractsMinVtxFromTheRotatedForm() {
        ByteBuffer src = memAlloc(16);
        ByteBuffer dst = memAlloc(24);
        try {
            long srcAddr = memAddress0(src);
            for (int i = 0; i < 4; i++) {
                memPutInt(srcAddr + i * 4L, QUAD[i]);
            }
            QuadConverter.triangulateQuads(srcAddr, GL_UNSIGNED_INT,
                    memAddress0(dst), GL_UNSIGNED_INT, 1, 10);
            long dstAddr = memAddress0(dst);
            int[] expected = {3, 0, 1, 3, 1, 2};
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], memGetInt(dstAddr + i * 4L), "rebased index " + i);
            }
        } finally {
            memFree(src);
            memFree(dst);
        }
    }

    @Test
    void triangulateQuadsPreservesWinding() {
        // One CCW quad: a=(0,0), b=(1,0), c=(1,1), d=(0,1).
        double[][] pos = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        ByteBuffer src = memAlloc(16);
        ByteBuffer dst = memAlloc(24);
        try {
            long srcAddr = memAddress0(src);
            for (int i = 0; i < 4; i++) {
                memPutInt(srcAddr + i * 4L, i);
            }
            QuadConverter.triangulateQuads(srcAddr, GL_UNSIGNED_INT,
                    memAddress0(dst), GL_UNSIGNED_INT, 1);
            long dstAddr = memAddress0(dst);
            int[] emitted = new int[6];
            for (int i = 0; i < 6; i++) {
                emitted[i] = memGetInt(dstAddr + i * 4L);
            }
            // The Mesa LAST-path triangles over the same diagonal, for area comparison.
            double mesa1 = signedArea(pos, 0, 1, 3);
            double mesa2 = signedArea(pos, 1, 2, 3);
            double emitted1 = signedArea(pos, emitted[0], emitted[1], emitted[2]);
            double emitted2 = signedArea(pos, emitted[3], emitted[4], emitted[5]);
            assertTrue(mesa1 > 0 && mesa2 > 0, "the fixture quad is CCW");
            assertEquals(mesa1, emitted1, 0.0, "first triangle keeps the Mesa triangle's area and sign");
            assertEquals(mesa2, emitted2, 0.0, "second triangle keeps the Mesa triangle's area and sign");
        } finally {
            memFree(src);
            memFree(dst);
        }
    }


    // -- widenIndices / scanMinMaxIndex / type validation ---------------------
    // Perf seat 53 hoisted the per-index readIndex/writeIndex type dispatch
    // in triangulateQuads, widenIndices and scanMinMaxIndex to once per
    // call/quad. These cases pin the exactness that hoist must keep: every
    // source/destination pair, rebasing, the unsigned scan (including the
    // > 2^31 rejection), unsupported types throwing src-before-dst before
    // any write, and empty calls staying silent as before.

    @Test
    void widenIndicesCopiesAcrossTypesWithRebase() {
        ByteBuffer src = memAlloc(8);
        ByteBuffer dst = memAlloc(16);
        try {
            long srcAddr = memAddress0(src);
            long dstAddr = memAddress0(dst);
            for (int i = 0; i < 4; i++) {
                memPutShort(srcAddr + i * 2L, (short) (100 + i * 7));
            }
            QuadConverter.widenIndices(srcAddr, GL_UNSIGNED_SHORT, dstAddr, GL_UNSIGNED_INT, 4, 100);
            int[] expected = {0, 7, 14, 21};
            for (int i = 0; i < expected.length; i++) {
                assertEquals(expected[i], memGetInt(dstAddr + i * 4L), "widened index " + i);
            }
            // INT source -> SHORT destination truncates exactly as writeIndex did.
            for (int i = 0; i < 4; i++) {
                memPutInt(dstAddr + i * 4L, 0x1_0000 + i);
            }
            QuadConverter.widenIndices(dstAddr, GL_UNSIGNED_INT, srcAddr, GL_UNSIGNED_SHORT, 4);
            for (int i = 0; i < 4; i++) {
                assertEquals(i, memGetShort(srcAddr + i * 2L) & 0xFFFF, "narrowed index " + i);
            }
        } finally {
            memFree(src);
            memFree(dst);
        }
    }

    @Test
    void scanMinMaxIndexReadsEachTypeUnsigned() {
        ByteBuffer buf = memAlloc(16);
        try {
            long addr = memAddress0(buf);
            memPutByte(addr, (byte) 200);
            memPutByte(addr + 1, (byte) 3);
            memPutByte(addr + 2, (byte) 255);
            assertEquals((255L << 32) | 3L,
                    QuadConverter.scanMinMaxIndex(addr, GL_UNSIGNED_BYTE, 3));
            memPutShort(addr, (short) 60_000);
            memPutShort(addr + 2, (short) 5);
            assertEquals((60_000L << 32) | 5L,
                    QuadConverter.scanMinMaxIndex(addr, GL_UNSIGNED_SHORT, 2));
            memPutInt(addr, 7);
            memPutInt(addr + 4, Integer.MAX_VALUE);
            assertEquals(((long) Integer.MAX_VALUE << 32) | 7L,
                    QuadConverter.scanMinMaxIndex(addr, GL_UNSIGNED_INT, 2));
            // Above 2^31-1 the scan still rejects rather than going negative.
            memPutInt(addr + 4, Integer.MIN_VALUE);
            assertEquals(-1L, QuadConverter.scanMinMaxIndex(addr, GL_UNSIGNED_INT, 2));
            assertEquals(-1L, QuadConverter.scanMinMaxIndex(addr, GL_UNSIGNED_INT, 0));
            assertEquals(-1L, QuadConverter.scanMinMaxIndex(addr, 0x1400, 2));
        } finally {
            memFree(buf);
        }
    }

    @Test
    void unsupportedIndexTypesThrowSrcBeforeDstAndWriteNothing() {
        ByteBuffer src = memAlloc(16);
        ByteBuffer dst = memAlloc(24);
        try {
            long srcAddr = memAddress0(src);
            long dstAddr = memAddress0(dst);
            for (int i = 0; i < 4; i++) {
                memPutInt(srcAddr + i * 4L, 10 + i);
            }
            for (int i = 0; i < 6; i++) {
                memPutInt(dstAddr + i * 4L, -77);
            }
            IllegalArgumentException both = assertThrows(IllegalArgumentException.class,
                    () -> QuadConverter.triangulateQuads(srcAddr, 0x1400, dstAddr, GL_UNSIGNED_BYTE, 1));
            assertTrue(both.getMessage().contains("0x1400"), "src type named first: " + both.getMessage());
            assertThrows(IllegalArgumentException.class,
                    () -> QuadConverter.triangulateQuads(srcAddr, GL_UNSIGNED_INT, dstAddr, GL_UNSIGNED_BYTE, 1));
            assertThrows(IllegalArgumentException.class,
                    () -> QuadConverter.widenIndices(srcAddr, GL_UNSIGNED_INT, dstAddr, GL_UNSIGNED_BYTE, 4));
            for (int i = 0; i < 6; i++) {
                assertEquals(-77, memGetInt(dstAddr + i * 4L), "nothing written at " + i);
            }
            // Empty calls never dispatched before and still do not throw.
            QuadConverter.triangulateQuads(srcAddr, 0x1400, dstAddr, GL_UNSIGNED_BYTE, 0);
            QuadConverter.widenIndices(srcAddr, 0x1400, dstAddr, GL_UNSIGNED_BYTE, 0);
        } finally {
            memFree(src);
            memFree(dst);
        }
    }

    // -- helpers -------------------------------------------------------------------

    private static double signedArea(double[][] pos, int i, int j, int k) {
        return (pos[j][0] - pos[i][0]) * (pos[k][1] - pos[i][1])
                - (pos[j][1] - pos[i][1]) * (pos[k][0] - pos[i][0]);
    }

    private void assertScratchInts(int[] expected) throws Exception {
        int scratch = scratchEboId();
        assertTrue(scratch != 0, "the variant created the scratch EBO");
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, scratch);
        int[] actual = readBoundEboInts(expected.length);
        for (int i = 0; i < expected.length; i++) {
            assertEquals(expected[i], actual[i], "scratch index " + i);
        }
    }

    private int[] readBoundEboInts(int count) {
        ByteBuffer out = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ELEMENT_ARRAY_BUFFER, 0L, out);
        int[] values = new int[count];
        for (int i = 0; i < count; i++) {
            values[i] = out.getInt(i * 4);
        }
        return values;
    }

    private static int scratchEboId() throws Exception {
        Field field = QuadConverter.class.getDeclaredField("scratchEboId");
        field.setAccessible(true);
        return field.getInt(null);
    }

    private void linkProgram() {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec3 position;
                void main() { gl_Position = vec4(position, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);
    }
}
