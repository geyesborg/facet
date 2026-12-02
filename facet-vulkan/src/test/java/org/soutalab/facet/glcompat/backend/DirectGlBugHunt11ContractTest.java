package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.IndexSpan;

/**
 * BugMaxxing round 11 (DirectGL converter command semantics), the P2 fix contracts:
 * BH11-1 a UBYTE element buffer rode the canonical span as UINT16, so the sink read the
 * byte indices back as uint16 pairs; BH11-2 a served instanced elements draw silently
 * dropped divisor attributes from the vertex layout while the arrays side refused
 * instanced draws with a census note; BH11-3 the UNPACK pixel-store state was recorded
 * but never applied, so uploads were read as tightly packed (corrupt even at the
 * default alignment of 4 for rows not a multiple of 4 bytes); BH11-4 the copyTexImage
 * family recorded dimensions and copied nothing; BH11-8 the clear-buffer family ignored
 * its fill pattern and always zero-filled.
 */
final class DirectGlBugHunt11ContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_RGB = 0x1907;
    private static final int GL_DEPTH_COMPONENT = 0x1902;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_UNPACK_ROW_LENGTH = 0x0CF2;
    private static final int GL_UNPACK_SKIP_ROWS = 0x0CF3;
    private static final int GL_UNPACK_SKIP_PIXELS = 0x0CF4;
    private static final int GL_UNPACK_ALIGNMENT = 0x0CF5;

    // -- BH11-1 ---------------------------------------------------------------------

    @Test
    void ubyteElementIndicesAreWidenedInsteadOfReadAsUint16Pairs() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        // 256 vertices so the largest byte index (255) is in range.
        executor.bufferData(GL_ARRAY_BUFFER,
                ByteBuffer.allocateDirect(256 * 8).order(ByteOrder.nativeOrder()), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        byte[] indices = {1, (byte) 200, 3, 0, (byte) 255, 7};
        ByteBuffer elementBytes = ByteBuffer.allocateDirect(indices.length)
                .order(ByteOrder.nativeOrder());
        elementBytes.put(indices).flip();
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, elementBytes, GL_STATIC_DRAW);

        executor.drawElements(GL_TRIANGLES, indices.length, GL_UNSIGNED_BYTE, 0L);

        assertEquals(0, executor.droppedDraws(), "the UBYTE draw must be served");
        assertEquals(1, sink.draws.size());
        IndexSpan span = sink.draws.get(0).indices();
        assertEquals(IndexSpan.IndexType.UINT16, span.indexType(),
                "the span declares the widened type it actually carries");
        assertEquals(indices.length, span.indexCount());
        ByteBuffer streamed = sink.bufferBytes.get(span.bufferHandle());
        for (int i = 0; i < indices.length; i++) {
            assertEquals(indices[i] & 0xFF, streamed.getShort(i * 2) & 0xFFFF,
                    "widened index " + i + " keeps the byte value (as uint16 pairs the "
                            + "bytes would read back as 51201, 3, 2047)");
        }
    }

    // -- BH11-2 ---------------------------------------------------------------------

    @Test
    void instancedElementsDrawWithDivisorAttribIsRefusedAndCounted() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindTwoAttribArray(executor, true);
        long reasonBefore = DirectGlDropCensus.count(
                DirectGlDropCensus.Reason.INSTANCED_DRAW_REFUSED);
        int droppedBefore = executor.droppedDraws();

        executor.drawElementsInstanced(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L, 4);

        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the corrupting shape is dropped, not drawn with a missing attribute");
        assertEquals(reasonBefore + 1, DirectGlDropCensus.count(
                        DirectGlDropCensus.Reason.INSTANCED_DRAW_REFUSED),
                "the refusal is counted under the same reason as the arrays side");
        assertTrue(sink.draws.isEmpty(), "no draw reaches the sink");
    }

    @Test
    void instancedElementsDrawWithoutDivisorAttribStillDraws() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindTwoAttribArray(executor, false);
        int droppedBefore = executor.droppedDraws();

        executor.drawElementsInstanced(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L, 4);

        assertEquals(droppedBefore, executor.droppedDraws(),
                "the servable instanced subset keeps drawing");
        assertEquals(1, sink.draws.size());
        assertEquals(4, sink.draws.get(0).command().instanceCount(),
                "the instance count rides the command as before");
    }

    @Test
    void nonInstancedElementsDrawWithDivisorAttribStillDraws() {
        // With instanceCount == 1 a divisor attribute supplies element 0 constantly
        // in GL; the repack materializes exactly that as a broadcast column (the
        // value-level pin lives in DirectGlDivisorBroadcastContractTest). Only the
        // multi-instance shape - where per-instance stepping cannot be expressed -
        // is refused.
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = executorWithProgram(sink);
        bindTwoAttribArray(executor, true);

        executor.drawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);

        assertEquals(1, sink.draws.size());
    }

    /** Attrib 0 from one buffer, attrib 1 from another; optionally divisor 1 on attrib 1. */
    private static void bindTwoAttribArray(DirectGlExecutor executor, boolean divisor) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int first = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, first);
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 8).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {0f, 0f, 1f, 0f, 1f, 1f, 0f, 1f});
        executor.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        int second = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, second);
        executor.bufferData(GL_ARRAY_BUFFER,
                ByteBuffer.allocateDirect(4 * 8).order(ByteOrder.nativeOrder()), GL_STATIC_DRAW);
        executor.vertexAttribPointer(1, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(1);
        if (divisor) {
            executor.vertexAttribDivisor(1, 1);
        }
        int elements = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder());
        indices.asShortBuffer().put(new short[] {0, 1, 2});
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);
    }

    // -- BH11-3 ---------------------------------------------------------------------

    @Test
    void unpackAlignmentDefaultsToFourAndUnskewsRows() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        // RGB 3x2 with no pixelStorei call at all: rows are 9 bytes, the default
        // alignment of 4 pads each source row to 12. The old read took row 2 from
        // offset 9 - the padding - skewing the whole second row.
        byte[] source = {
                1, 2, 3, 4, 5, 6, 7, 8, 9, 99, 99, 99,
                10, 11, 12, 13, 14, 15, 16, 17, 18, 99, 99, 99};
        ByteBuffer out = runtime.resourceStore.toRgba(3, 2, GL_RGB, GL_UNSIGNED_BYTE,
                directBytes(source));
        assertEquals(3 * 2 * 4, out.remaining());
        assertPixel(out, 0, 1, 2, 3);
        assertPixel(out, 3, 10, 11, 12);
        assertPixel(out, 5, 16, 17, 18);
    }

    @Test
    void unpackRowLengthAndSkipsCutTheSubImage() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.stateTracker.pixelStorei(GL_UNPACK_ROW_LENGTH, 5);
        runtime.stateTracker.pixelStorei(GL_UNPACK_SKIP_ROWS, 1);
        runtime.stateTracker.pixelStorei(GL_UNPACK_SKIP_PIXELS, 1);
        runtime.stateTracker.pixelStorei(GL_UNPACK_ALIGNMENT, 1);
        // A 5x3 RGBA image whose every channel carries the pixel index.
        ByteBuffer source = ByteBuffer.allocateDirect(5 * 3 * 4).order(ByteOrder.nativeOrder());
        for (int p = 0; p < 15; p++) {
            source.put((byte) p).put((byte) p).put((byte) p).put((byte) 0xFF);
        }
        source.flip();
        ByteBuffer out = runtime.resourceStore.toRgba(2, 2, GL_RGBA, GL_UNSIGNED_BYTE, source);
        assertPixel(out, 0, 6, 6, 6);
        assertPixel(out, 1, 7, 7, 7);
        assertPixel(out, 2, 11, 11, 11);
        assertPixel(out, 3, 12, 12, 12);
    }

    @Test
    void tightRgbaUploadPassesThroughUnchanged() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        byte[] source = {9, 8, 7, 6, 5, 4, 3, 2};
        ByteBuffer out = runtime.resourceStore.toRgba(2, 1, GL_RGBA, GL_UNSIGNED_BYTE,
                directBytes(source));
        assertEquals(source.length, out.remaining());
        for (int i = 0; i < source.length; i++) {
            assertEquals(source[i], out.get(i), "byte " + i + " is untouched");
        }
    }

    private static void assertPixel(ByteBuffer rgba, int pixel, int r, int g, int b) {
        assertEquals((byte) r, rgba.get(pixel * 4), "pixel " + pixel + " red");
        assertEquals((byte) g, rgba.get(pixel * 4 + 1), "pixel " + pixel + " green");
        assertEquals((byte) b, rgba.get(pixel * 4 + 2), "pixel " + pixel + " blue");
        assertEquals((byte) 0xFF, rgba.get(pixel * 4 + 3), "pixel " + pixel + " alpha");
    }

    private static ByteBuffer directBytes(byte[] bytes) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(bytes.length).order(ByteOrder.nativeOrder());
        buffer.put(bytes).flip();
        return buffer;
    }

    // -- BH11-4 ---------------------------------------------------------------------

    @Test
    void copyTexSubImageBlitsFromTheReadFramebuffer() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                (ByteBuffer) null);

        executor.copyTexSubImage2D(GL_TEXTURE_2D, 0, 4, 5, 10, 20, 8, 6);

        assertEquals(1, sink.blits.size(), "the copy reaches the sink as a blit");
        DirectGlExecutorTest.FakeSink.Blit blit = sink.blits.get(0);
        assertEquals(0L, blit.source(), "the default read framebuffer is the main target");
        assertTrue(blit.destination() != 0L, "the destination wraps the texture");
        assertEquals(10, blit.region().srcX0());
        assertEquals(20, blit.region().srcY0());
        assertEquals(18, blit.region().srcX1());
        assertEquals(26, blit.region().srcY1());
        assertEquals(4, blit.region().dstX0());
        assertEquals(5, blit.region().dstY0());
        assertEquals(12, blit.region().dstX1());
        assertEquals(11, blit.region().dstY1());
        assertEquals(DirectGlVulkanSink.COLOR_ASPECT, blit.region().aspectMask());
    }

    @Test
    void copyTexImageDefinesTheImageAndBlitsIntoIt() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);

        executor.copyTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 0, 0, 32, 32, 0);

        assertEquals(1, sink.blits.size());
        DirectGlExecutorTest.FakeSink.Blit blit = sink.blits.get(0);
        assertEquals(0, blit.region().dstX0());
        assertEquals(0, blit.region().dstY0());
        assertEquals(32, blit.region().dstX1());
        assertEquals(32, blit.region().dstY1());
        assertTrue(sink.textureSizes.values().stream()
                        .anyMatch(size -> size[0] == 32 && size[1] == 32),
                "the sink texture is created at the copied dimensions");
    }

    @Test
    void copyTextureSubImageDsaFormBlitsToo() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                (ByteBuffer) null);

        executor.copyTextureSubImage2D(texture, GL_TEXTURE_2D, 0, 1, 2, 3, 4, 5, 6);

        assertEquals(1, sink.blits.size());
        assertEquals(3, sink.blits.get(0).region().srcX0());
        assertEquals(1, sink.blits.get(0).region().dstX0());
    }

    @Test
    void copyTexImageIntoAMipLevelIsRefusedAndCounted() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                (ByteBuffer) null);
        long before = DirectGlRefusalCensus.count(
                DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE);

        executor.copyTexImage2D(GL_TEXTURE_2D, 1, GL_RGBA, 0, 0, 32, 32, 0);

        assertEquals(before + 1, DirectGlRefusalCensus.count(
                        DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE),
                "a copy with nowhere to land is counted, not silent");
        assertTrue(sink.blits.isEmpty(), "and no blit is issued for it");
    }

    @Test
    void copyTexImageOfDepthContentIsRefusedAndCounted() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        long before = DirectGlRefusalCensus.count(
                DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE);

        executor.copyTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT, 0, 0, 32, 32, 0);

        assertEquals(before + 1, DirectGlRefusalCensus.count(
                DirectGlRefusalCensus.Reason.TARGET_INCOMPATIBLE));
        assertTrue(sink.blits.isEmpty());
    }

    // -- BH11-8 ---------------------------------------------------------------------

    @Test
    void clearBufferDataRepeatsTheFillPattern() {
        DirectGlExecutor executor = executorWithBuffer((byte) 0);
        ByteBuffer pattern = directBytes(new byte[] {10, 20, 30, 40});

        executor.clearBufferData(GL_ARRAY_BUFFER, GL_RGBA, GL_RGBA, GL_UNSIGNED_BYTE, pattern);

        ByteBuffer out = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, out);
        for (int i = 0; i < 16; i++) {
            assertEquals((byte) (10 + (i % 4) * 10), out.get(i),
                    "byte " + i + " carries the pattern, not a zero fill");
        }
    }

    @Test
    void clearBufferSubDataFillsOnlyItsRangeWithThePattern() {
        DirectGlExecutor executor = executorWithBuffer((byte) 0x7F);
        ByteBuffer pattern = directBytes(new byte[] {1, 2, 3, 4});

        executor.clearBufferSubData(GL_ARRAY_BUFFER, GL_RGBA, 4, 8, GL_RGBA,
                GL_UNSIGNED_BYTE, pattern);

        ByteBuffer out = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, out);
        for (int i = 0; i < 16; i++) {
            byte expected = i >= 4 && i < 12 ? (byte) (1 + (i - 4) % 4) : (byte) 0x7F;
            assertEquals(expected, out.get(i), "byte " + i);
        }
    }

    @Test
    void clearBufferDataWithNullDataStillZeroFills() {
        DirectGlExecutor executor = executorWithBuffer((byte) 0x7F);

        executor.clearBufferData(GL_ARRAY_BUFFER, GL_RGBA, GL_RGBA, GL_UNSIGNED_BYTE, null);

        ByteBuffer out = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_ARRAY_BUFFER, 0, out);
        for (int i = 0; i < 16; i++) {
            assertEquals((byte) 0, out.get(i), "byte " + i + " is the spec's zero fill");
        }
    }

    /** An executor (no sink needed: the shadow is the seat) with one 16-byte buffer bound. */
    private static DirectGlExecutor executorWithBuffer(byte fill) {
        DirectGlExecutor executor = new DirectGlExecutor();
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer data = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        while (data.hasRemaining()) {
            data.put(fill);
        }
        data.flip();
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        return executor;
    }

    // -- helpers ----------------------------------------------------------------------

    private static DirectGlExecutor executorWithProgram(DirectGlExecutorTest.FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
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
        return executor;
    }
}
