package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.DisplayListManager;
import org.soutalab.facet.glcompat.GLSMBlend;
import org.soutalab.facet.glcompat.GLSMFramebuffer;
import org.soutalab.facet.glcompat.recording.CommandBuffer;
import org.soutalab.facet.glcompat.recording.CommandBufferProcessor;
import org.soutalab.facet.glcompat.recording.GLCommand;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferByte;
import java.awt.image.DataBufferInt;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

/**
 * Unit tests for Mod Wave 5:
 * - Display list recording & CommandBufferProcessor stream fidelity for BLEND_EQUATION, READ_BUFFER,
 *   DRAW_BUFFER, and DRAW_BUFFERS.
 * - TextureCaptureStore packed 16-bit, GL_UNSIGNED_SHORT, GL_INTENSITY, and extended GL_FLOAT uploads.
 * - VulkanTextureRegistry.rgbaOf zero-alloc fast paths for TYPE_BYTE_GRAY and TYPE_INT_BGR.
 */
final class ModCompatWave5Test {

    private static final class StubUploadContext implements TextureUploadContext {
        int alignment = 1;
        int rowLength = 0;
        int skipPixels = 0;
        int skipRows = 0;

        @Override public void recordExtent(int target, int level, int internal, int width, int height) {}
        @Override public int uploadTargetName(int target) { return 0; }
        @Override public long putTexLevelKey(int name, int level) { return ((long) name << 32) | (level & 0xFFFFFFFFL); }
        @Override public int pixelUnpackBuffer() { return 0; }
        @Override public void pixelUnpackBuffer(int name) {}
        @Override public ByteBuffer pixelUnpackStorage() { return null; }
        @Override public int unpackAlignment() { return alignment; }
        @Override public int unpackRowLength() { return rowLength; }
        @Override public int unpackSkipPixels() { return skipPixels; }
        @Override public int unpackSkipRows() { return skipRows; }
        @Override public int logicalSizeOf(int bufferName, int capacity) { return capacity; }
        @Override public boolean countPboUploadLog() { return false; }
        @Override public boolean countPixelBufferRefusal() { return false; }
        @Override public void forgetTextureRecords(int name) {}
        @Override public void deleteTextureRecords(int name) {}
    }

    @Test
    void commandBufferProcessorPreservesBlendEquationReadBufferAndDrawBuffers() {
        CommandBuffer raw = new CommandBuffer();
        raw.writeBlendEquation(GL14.GL_FUNC_REVERSE_SUBTRACT, GL14.GL_MAX);
        raw.writeReadBuffer(GL30.GL_COLOR_ATTACHMENT1);
        raw.writeDrawBuffer(GL30.GL_COLOR_ATTACHMENT0);
        raw.writeDrawBuffers(2, IntBuffer.wrap(new int[] { GL30.GL_COLOR_ATTACHMENT0, GL30.GL_COLOR_ATTACHMENT2 }));
        raw.writeBlendEquation(GL14.GL_FUNC_ADD, GL14.GL_FUNC_ADD);

        raw.resetRead();
        CommandBuffer out = new CommandBuffer();
        while (raw.hasRemaining()) {
            CommandBufferProcessor.copyCommand(raw, out);
        }

        out.resetRead();
        assertEquals(GLCommand.BLEND_EQUATION, out.readInt());
        assertEquals(GL14.GL_FUNC_REVERSE_SUBTRACT, out.readInt());
        assertEquals(GL14.GL_MAX, out.readInt());

        assertEquals(GLCommand.READ_BUFFER, out.readInt());
        assertEquals(GL30.GL_COLOR_ATTACHMENT1, out.readInt());

        assertEquals(GLCommand.DRAW_BUFFER, out.readInt());
        assertEquals(GL30.GL_COLOR_ATTACHMENT0, out.readInt());

        assertEquals(GLCommand.DRAW_BUFFERS, out.readInt());
        assertEquals(2, out.readInt());
        assertEquals(GL30.GL_COLOR_ATTACHMENT0, out.readInt());
        assertEquals(GL30.GL_COLOR_ATTACHMENT2, out.readInt());
        for (int i = 2; i < 8; i++) {
            assertEquals(0, out.readInt());
        }

        assertEquals(GLCommand.BLEND_EQUATION, out.readInt());
        assertEquals(GL14.GL_FUNC_ADD, out.readInt());
        assertEquals(GL14.GL_FUNC_ADD, out.readInt());
        assertEquals(false, out.hasRemaining());
    }

    @Test
    void displayListRecordsBlendEquationAndReadBufferWithoutThrowing() {
        DisplayListManager.abortIfLeaked();
        int list = 5001;
        DisplayListManager.glNewList(list, GL11.GL_COMPILE);
        try {
            GLSMBlend.glBlendEquation(GL14.GL_FUNC_SUBTRACT);
            GLSMBlend.glBlendEquationSeparate(GL14.GL_MIN, GL14.GL_MAX);
            GLSMFramebuffer.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
        } finally {
            DisplayListManager.glEndList();
            DisplayListManager.glDeleteLists(list, 1);
        }
    }

    @Test
    void textureCaptureSupportsPacked16BitAndIntensity() throws Exception {
        TextureCaptureStore store = new TextureCaptureStore();
        Method convert = TextureCaptureStore.class.getDeclaredMethod(
                "convertUploadToRgba8", TextureUploadContext.class, int.class, int.class, int.class, int.class, long.class);
        convert.setAccessible(true);
        StubUploadContext stub = new StubUploadContext();

        // 1) GL_UNSIGNED_BYTE + GL_INTENSITY (0x8049) -> (I,I,I,I)
        ByteBuffer intensitySrc = MemoryUtil.memAlloc(2);
        try {
            intensitySrc.put(0, (byte) 0x40);
            intensitySrc.put(1, (byte) 0xC8);
            ByteBuffer out = (ByteBuffer) convert.invoke(
                    store, stub, 2, 1, 0x8049, GL11.GL_UNSIGNED_BYTE, MemoryUtil.memAddress(intensitySrc));
            assertNotNull(out);
            assertEquals(0x40404040, MemoryUtil.memGetInt(MemoryUtil.memAddress(out)));
            assertEquals(0xC8C8C8C8, MemoryUtil.memGetInt(MemoryUtil.memAddress(out) + 4L));
        } finally {
            MemoryUtil.memFree(intensitySrc);
        }

        // 2) GL_UNSIGNED_SHORT_5_6_5 (0x8363) & 5_6_5_REV (0x8364)
        ByteBuffer rgb565 = MemoryUtil.memAlloc(2);
        try {
            // R=31 (255), G=0 (0), B=16 (132) -> (31 << 11) | (0 << 5) | 16
            MemoryUtil.memPutShort(MemoryUtil.memAddress(rgb565), (short) ((31 << 11) | 16));
            ByteBuffer out = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL11.GL_RGB, 0x8363, MemoryUtil.memAddress(rgb565));
            assertNotNull(out);
            int p = MemoryUtil.memGetInt(MemoryUtil.memAddress(out));
            assertEquals(255, p & 0xFF);
            assertEquals(0, (p >>> 8) & 0xFF);
            assertEquals((16 << 3) | (16 >>> 2), (p >>> 16) & 0xFF);
            assertEquals(255, (p >>> 24) & 0xFF);

            ByteBuffer outRev = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL11.GL_RGB, 0x8364, MemoryUtil.memAddress(rgb565));
            assertNotNull(outRev);
            int pr = MemoryUtil.memGetInt(MemoryUtil.memAddress(outRev));
            assertEquals((16 << 3) | (16 >>> 2), pr & 0xFF);
            assertEquals(0, (pr >>> 8) & 0xFF);
            assertEquals(255, (pr >>> 16) & 0xFF);
            assertEquals(255, (pr >>> 24) & 0xFF);
        } finally {
            MemoryUtil.memFree(rgb565);
        }

        // 3) GL_UNSIGNED_SHORT_4_4_4_4 (0x8033) & 4_4_4_4_REV (0x8365) with GL_BGRA
        ByteBuffer p4444 = MemoryUtil.memAlloc(2);
        try {
            // 0x1234 -> 4_4_4_4: c0=1, c1=2, c2=3, c3=4; BGRA swaps c0(B) and c2(R)
            MemoryUtil.memPutShort(MemoryUtil.memAddress(p4444), (short) 0x1234);
            ByteBuffer out = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL12.GL_BGRA, 0x8033, MemoryUtil.memAddress(p4444));
            assertNotNull(out);
            assertEquals(0x44112233, MemoryUtil.memGetInt(MemoryUtil.memAddress(out)));

            ByteBuffer outRev = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL11.GL_RGBA, 0x8365, MemoryUtil.memAddress(p4444));
            assertNotNull(outRev);
            // 4_4_4_4_REV: c0=4, c1=3, c2=2, c3=1
            assertEquals(0x11223344, MemoryUtil.memGetInt(MemoryUtil.memAddress(outRev)));
        } finally {
            MemoryUtil.memFree(p4444);
        }

        // 4) GL_UNSIGNED_SHORT_5_5_5_1 (0x8034) & 1_5_5_5_REV (0x8366)
        ByteBuffer p5551 = MemoryUtil.memAlloc(2);
        try {
            // 5_5_5_1: c0=31, c1=0, c2=15, c3=1
            MemoryUtil.memPutShort(MemoryUtil.memAddress(p5551), (short) ((31 << 11) | (15 << 1) | 1));
            ByteBuffer out = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL11.GL_RGBA, 0x8034, MemoryUtil.memAddress(p5551));
            assertNotNull(out);
            int p = MemoryUtil.memGetInt(MemoryUtil.memAddress(out));
            assertEquals(255, p & 0xFF);
            assertEquals(0, (p >>> 8) & 0xFF);
            assertEquals((15 << 3) | (15 >>> 2), (p >>> 16) & 0xFF);
            assertEquals(255, (p >>> 24) & 0xFF);

            // 1_5_5_5_REV: a=0, c2=31, c1=0, c0=15 -> (31 << 10) | 15
            MemoryUtil.memPutShort(MemoryUtil.memAddress(p5551), (short) ((31 << 10) | 15));
            ByteBuffer outRev = (ByteBuffer) convert.invoke(
                    store, stub, 1, 1, GL11.GL_RGBA, 0x8366, MemoryUtil.memAddress(p5551));
            assertNotNull(outRev);
            int pr = MemoryUtil.memGetInt(MemoryUtil.memAddress(outRev));
            assertEquals((15 << 3) | (15 >>> 2), pr & 0xFF);
            assertEquals(0, (pr >>> 8) & 0xFF);
            assertEquals(255, (pr >>> 16) & 0xFF);
            assertEquals(0, (pr >>> 24) & 0xFF);
        } finally {
            MemoryUtil.memFree(p5551);
        }
    }

    @Test
    void textureCaptureSupportsUnsignedShortAndExtendedFloatFormats() throws Exception {
        TextureCaptureStore store = new TextureCaptureStore();
        Method convert = TextureCaptureStore.class.getDeclaredMethod(
                "convertUploadToRgba8", TextureUploadContext.class, int.class, int.class, int.class, int.class, long.class);
        convert.setAccessible(true);
        StubUploadContext stub = new StubUploadContext();

        // GL_UNSIGNED_SHORT (0x1403) + GL_RGBA with rowLength=2, skipPixels=1, skipRows=1
        ByteBuffer u16 = MemoryUtil.memAlloc(4 * 8);
        try {
            long base = MemoryUtil.memAddress(u16);
            // Put target pixel at (row=1, col=1) -> index 3 -> byte offset 24
            long px = base + 3L * 8L;
            MemoryUtil.memPutShort(px, (short) 0xFFFF);      // R = 255
            MemoryUtil.memPutShort(px + 2L, (short) 0x8000); // G = 128
            MemoryUtil.memPutShort(px + 4L, (short) 0x0000); // B = 0
            MemoryUtil.memPutShort(px + 6L, (short) 0xFFFF); // A = 255
            stub.rowLength = 2;
            stub.skipPixels = 1;
            stub.skipRows = 1;
            ByteBuffer out = (ByteBuffer) convert.invoke(store, stub, 1, 1, GL11.GL_RGBA, 0x1403, base);
            assertNotNull(out);
            assertEquals(0xFF0080FF, MemoryUtil.memGetInt(MemoryUtil.memAddress(out)));
        } finally {
            MemoryUtil.memFree(u16);
            stub.rowLength = 0;
            stub.skipPixels = 0;
            stub.skipRows = 0;
        }

        // GL_FLOAT (0x1406) + GL_BGRA, GL_RG, GL_LUMINANCE_ALPHA, GL_INTENSITY
        ByteBuffer flt = MemoryUtil.memAlloc(16);
        try {
            long base = MemoryUtil.memAddress(flt);
            MemoryUtil.memPutFloat(base, 0.0f);       // B = 0
            MemoryUtil.memPutFloat(base + 4L, 0.5f);  // G = 128
            MemoryUtil.memPutFloat(base + 8L, 1.0f);  // R = 255
            MemoryUtil.memPutFloat(base + 12L, 1.0f); // A = 255
            ByteBuffer outBgra = (ByteBuffer) convert.invoke(store, stub, 1, 1, GL12.GL_BGRA, 0x1406, base);
            assertNotNull(outBgra);
            assertEquals(0xFF0080FF, MemoryUtil.memGetInt(MemoryUtil.memAddress(outBgra)));

            MemoryUtil.memPutFloat(base, 1.0f);
            MemoryUtil.memPutFloat(base + 4L, 0.5f);
            ByteBuffer outRg = (ByteBuffer) convert.invoke(store, stub, 1, 1, 0x8227, 0x1406, base);
            assertNotNull(outRg);
            assertEquals(0xFF0080FF, MemoryUtil.memGetInt(MemoryUtil.memAddress(outRg)));

            ByteBuffer outLa = (ByteBuffer) convert.invoke(store, stub, 1, 1, 0x190A, 0x1406, base);
            assertNotNull(outLa);
            assertEquals(0x80FFFFFF, MemoryUtil.memGetInt(MemoryUtil.memAddress(outLa)));

            MemoryUtil.memPutFloat(base, 0.5f);
            ByteBuffer outInt = (ByteBuffer) convert.invoke(store, stub, 1, 1, 0x8049, 0x1406, base);
            assertNotNull(outInt);
            assertEquals(0x80808080, MemoryUtil.memGetInt(MemoryUtil.memAddress(outInt)));
        } finally {
            MemoryUtil.memFree(flt);
        }
    }

    @Test
    void rgbaOfMatchesGetRgbBitForBitOnTypeByteGrayAndTypeIntBgr() throws Exception {
        VulkanTextureRegistry registry = TestInstances.allocate(VulkanTextureRegistry.class);
        Method rgbaOf = VulkanTextureRegistry.class.getDeclaredMethod("rgbaOf", BufferedImage.class);
        rgbaOf.setAccessible(true);

        // TYPE_BYTE_GRAY: verify all 256 gray levels match BufferedImage.getRGB() bit-for-bit.
        BufferedImage gray = new BufferedImage(256, 1, BufferedImage.TYPE_BYTE_GRAY);
        byte[] grayBytes = ((DataBufferByte) gray.getRaster().getDataBuffer()).getData();
        for (int i = 0; i < 256; i++) {
            grayBytes[i] = (byte) i;
        }
        int[] expectedGray = new int[256];
        gray.getRGB(0, 0, 256, 1, expectedGray, 0, 256);
        ByteBuffer grayOut = (ByteBuffer) rgbaOf.invoke(registry, gray);
        assertNotNull(grayOut);
        try {
            long addr = MemoryUtil.memAddress(grayOut);
            for (int i = 0; i < 256; i++) {
                int argb = expectedGray[i];
                int expectedRgba = ((argb >>> 16) & 0xFF)
                        | (((argb >>> 8) & 0xFF) << 8)
                        | ((argb & 0xFF) << 16)
                        | 0xFF000000;
                assertEquals(expectedRgba, MemoryUtil.memGetInt(addr + i * 4L), "gray level " + i);
            }
        } finally {
            MemoryUtil.memFree(grayOut);
        }

        // TYPE_INT_BGR: verify varied RGB values match BufferedImage.getRGB() bit-for-bit.
        BufferedImage bgr = new BufferedImage(4, 1, BufferedImage.TYPE_INT_BGR);
        int[] bgrInts = ((DataBufferInt) bgr.getRaster().getDataBuffer()).getData();
        bgrInts[0] = 0x00112233;
        bgrInts[1] = 0x00FF8040;
        bgrInts[2] = 0x00000000;
        bgrInts[3] = 0x00ABCDEF;
        int[] expectedBgr = new int[4];
        bgr.getRGB(0, 0, 4, 1, expectedBgr, 0, 4);
        ByteBuffer bgrOut = (ByteBuffer) rgbaOf.invoke(registry, bgr);
        assertNotNull(bgrOut);
        try {
            long addr = MemoryUtil.memAddress(bgrOut);
            for (int i = 0; i < 4; i++) {
                int argb = expectedBgr[i];
                int expectedRgba = ((argb >>> 16) & 0xFF)
                        | (((argb >>> 8) & 0xFF) << 8)
                        | ((argb & 0xFF) << 16)
                        | 0xFF000000;
                assertEquals(expectedRgba, MemoryUtil.memGetInt(addr + i * 4L), "bgr pixel " + i);
            }
        } finally {
            MemoryUtil.memFree(bgrOut);
        }
    }
}
