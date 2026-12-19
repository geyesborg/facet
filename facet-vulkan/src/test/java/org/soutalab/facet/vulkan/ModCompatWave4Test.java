package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.system.MemoryUtil;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit and contract tests for Mod Wave 4:
 * - Premultiplied TYPE_INT_ARGB_PRE un-premultiplication and TYPE_INT_RGB opaque fast path (#1879).
 * - TextureCaptureStore GL_UNPACK_ROW_LENGTH / SKIP_PIXELS / SKIP_ROWS and mod pixel format support.
 * - Lane2ImmediateRecorder in-pass + out-of-pass foreign-target flush short-circuit.
 */
final class ModCompatWave4Test {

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
    void rgbaOfUnpremultipliesTypeIntArgbPreAndForcesOpaqueOnTypeIntRgb() throws Exception {
        VulkanTextureRegistry registry = TestInstances.allocate(VulkanTextureRegistry.class);
        Method rgbaOf = VulkanTextureRegistry.class.getDeclaredMethod("rgbaOf", BufferedImage.class);
        rgbaOf.setAccessible(true);

        // Premultiplied half-alpha bright red: straight (255, 64, 0, 128) -> premultiplied (128, 32, 0, 128).
        BufferedImage pre = new BufferedImage(1, 1, BufferedImage.TYPE_INT_ARGB_PRE);
        ((DataBufferInt) pre.getRaster().getDataBuffer()).getData()[0] = (128 << 24) | (128 << 16) | (32 << 8) | 0;
        int expectedStraight = pre.getRGB(0, 0);
        ByteBuffer preOut = (ByteBuffer) rgbaOf.invoke(registry, pre);
        assertNotNull(preOut);
        try {
            assertEquals((expectedStraight >>> 16) & 0xFF, preOut.get(0) & 0xFF, "R must be un-premultiplied");
            assertEquals((expectedStraight >>> 8) & 0xFF, preOut.get(1) & 0xFF, "G must be un-premultiplied");
            assertEquals(expectedStraight & 0xFF, preOut.get(2) & 0xFF, "B must be un-premultiplied");
            assertEquals((expectedStraight >>> 24) & 0xFF, preOut.get(3) & 0xFF, "A must be preserved");
            assertTrue((preOut.get(0) & 0xFF) >= 250, "un-premultiplied R should recover near-255, not stay at 128");
        } finally {
            MemoryUtil.memFree(preOut);
        }

        // TYPE_INT_RGB with zero top byte in backing int[] must still output alpha=0xFF.
        BufferedImage rgb = new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB);
        ((DataBufferInt) rgb.getRaster().getDataBuffer()).getData()[0] = 0x00123456;
        ByteBuffer rgbOut = (ByteBuffer) rgbaOf.invoke(registry, rgb);
        assertNotNull(rgbOut);
        try {
            assertEquals(0x12, rgbOut.get(0) & 0xFF);
            assertEquals(0x34, rgbOut.get(1) & 0xFF);
            assertEquals(0x56, rgbOut.get(2) & 0xFF);
            assertEquals(0xFF, rgbOut.get(3) & 0xFF);
        } finally {
            MemoryUtil.memFree(rgbOut);
        }
    }

    @Test
    void captureStoreHonoursUnpackRowLengthAndSkips() {
        TextureCaptureStore store = new TextureCaptureStore();
        StubUploadContext ctx = new StubUploadContext();
        ctx.alignment = 4;
        ctx.rowLength = 4;
        ctx.skipPixels = 1;
        ctx.skipRows = 2;

        // 4x4 RGBA image where pixel (x, y) has (R=x*10, G=y*10, B=x+y, A=255).
        ByteBuffer src = MemoryUtil.memAlloc(4 * 4 * 4);
        try {
            for (int y = 0; y < 4; y++) {
                for (int x = 0; x < 4; x++) {
                    int idx = (y * 4 + x) * 4;
                    src.put(idx, (byte) (x * 10));
                    src.put(idx + 1, (byte) (y * 10));
                    src.put(idx + 2, (byte) (x + y));
                    src.put(idx + 3, (byte) 0xFF);
                }
            }
            ByteBuffer out = store.uploadToRgba8(ctx, 2, 2, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE,
                    MemoryUtil.memAddress(src), GL11.GL_RGBA8);
            assertNotNull(out, "sub-rectangle upload with unpackRowLength/skipPixels/skipRows must succeed");
            // Expected top-left pixel is (1, 2) -> (10, 20, 3, 255); bottom-right is (2, 3) -> (20, 30, 5, 255).
            assertEquals(10, out.get(0) & 0xFF);
            assertEquals(20, out.get(1) & 0xFF);
            assertEquals(3, out.get(2) & 0xFF);
            assertEquals(255, out.get(3) & 0xFF);
            assertEquals(20, out.get(12) & 0xFF);
            assertEquals(30, out.get(13) & 0xFF);
            assertEquals(5, out.get(14) & 0xFF);
            assertEquals(255, out.get(15) & 0xFF);
        } finally {
            MemoryUtil.memFree(src);
        }
    }

    @Test
    void captureStoreConvertsModPixelFormats() {
        TextureCaptureStore store = new TextureCaptureStore();
        StubUploadContext ctx = new StubUploadContext();

        ByteBuffer buf = MemoryUtil.memAlloc(32);
        try {
            long addr = MemoryUtil.memAddress(buf);

            // GL_BGR
            buf.put(0, (byte) 0x11).put(1, (byte) 0x22).put(2, (byte) 0x33);
            ByteBuffer bgr = store.uploadToRgba8(ctx, 1, 1, GL12.GL_BGR, GL11.GL_UNSIGNED_BYTE, addr, GL11.GL_RGB8);
            assertNotNull(bgr);
            assertEquals(0x33, bgr.get(0) & 0xFF);
            assertEquals(0x22, bgr.get(1) & 0xFF);
            assertEquals(0x11, bgr.get(2) & 0xFF);
            assertEquals(0xFF, bgr.get(3) & 0xFF);

            // GL_LUMINANCE
            buf.put(0, (byte) 0x7A);
            ByteBuffer lum = store.uploadToRgba8(ctx, 1, 1, GL11.GL_LUMINANCE, GL11.GL_UNSIGNED_BYTE, addr, GL11.GL_LUMINANCE);
            assertNotNull(lum);
            assertEquals(0x7A, lum.get(0) & 0xFF);
            assertEquals(0x7A, lum.get(1) & 0xFF);
            assertEquals(0x7A, lum.get(2) & 0xFF);
            assertEquals(0xFF, lum.get(3) & 0xFF);

            // GL_LUMINANCE_ALPHA
            buf.put(0, (byte) 0x60).put(1, (byte) 0x90);
            ByteBuffer la = store.uploadToRgba8(ctx, 1, 1, GL11.GL_LUMINANCE_ALPHA, GL11.GL_UNSIGNED_BYTE, addr, GL11.GL_LUMINANCE_ALPHA);
            assertNotNull(la);
            assertEquals(0x60, la.get(0) & 0xFF);
            assertEquals(0x60, la.get(1) & 0xFF);
            assertEquals(0x60, la.get(2) & 0xFF);
            assertEquals(0x90, la.get(3) & 0xFF);

            // GL_ALPHA
            buf.put(0, (byte) 0xA5);
            ByteBuffer alpha = store.uploadToRgba8(ctx, 1, 1, GL11.GL_ALPHA, GL11.GL_UNSIGNED_BYTE, addr, GL11.GL_ALPHA);
            assertNotNull(alpha);
            assertEquals(0x00, alpha.get(0) & 0xFF);
            assertEquals(0x00, alpha.get(1) & 0xFF);
            assertEquals(0x00, alpha.get(2) & 0xFF);
            assertEquals(0xA5, alpha.get(3) & 0xFF);

            // GL_RED
            buf.put(0, (byte) 0xC4);
            ByteBuffer red = store.uploadToRgba8(ctx, 1, 1, GL11.GL_RED, GL11.GL_UNSIGNED_BYTE, addr, 0x8229);
            assertNotNull(red);
            assertEquals(0xC4, red.get(0) & 0xFF);
            assertEquals(0x00, red.get(1) & 0xFF);
            assertEquals(0x00, red.get(2) & 0xFF);
            assertEquals(0xFF, red.get(3) & 0xFF);

            // GL_RGBA / GL_FLOAT
            MemoryUtil.memPutFloat(addr, 1.0f);
            MemoryUtil.memPutFloat(addr + 4L, 0.5f);
            MemoryUtil.memPutFloat(addr + 8L, 0.0f);
            MemoryUtil.memPutFloat(addr + 12L, 0.25f);
            ByteBuffer flt = store.uploadToRgba8(ctx, 1, 1, GL11.GL_RGBA, GL11.GL_FLOAT, addr, GL11.GL_RGBA8);
            assertNotNull(flt);
            assertEquals(255, flt.get(0) & 0xFF);
            assertEquals(128, flt.get(1) & 0xFF);
            assertEquals(0, flt.get(2) & 0xFF);
            assertEquals(64, flt.get(3) & 0xFF);
        } finally {
            MemoryUtil.memFree(buf);
        }
    }

    @Test
    void flushPendingBeforeGlDrawShortCircuitsInPassAndOutOfPassForeignTargets() throws Exception {
        String src = Files.readString(Path.of(
                "src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"));
        int fnStart = src.indexOf("this.flushBeforeGlDrawWithGroups++;"); int anchor = src.indexOf("facet$dropPackWindowMainGroups();", fnStart);
        assertTrue(anchor >= 0);
        String body = src.substring(anchor, Math.min(src.length(), anchor + 2200));
        assertTrue(body.contains("this.deferredMainPreClear == null")
                        && body.contains("facet$queuedForTarget(this.activeImmediateTarget)"),
                "in-pass flushPendingBeforeGlDraw must skip when no groups are queued for activeImmediateTarget");
        assertTrue(body.contains("boolean queuedForCurrent = facet$queuedForTarget(currentIdentity);")
                        && body.contains("&& !queuedForCurrent"),
                "out-of-pass flushPendingBeforeGlDraw must skip when no groups are queued for currentIdentity");
    }

    @Test
    void slabPoolDeferredReleaseAndCollectAreThreadSafe() throws Exception {
        org.soutalab.facet.vulkan.hal.SlabPool pool =
                new org.soutalab.facet.vulkan.hal.SlabPool(1024L * 1024L, 4096, 8);
        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread producer = new Thread(() -> {
            try {
                for (int i = 1; i <= 2000; i++) {
                    org.soutalab.facet.vulkan.hal.SlabPool.Allocation a = pool.allocate(4096, 256);
                    pool.freeDeferred(a, i);
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        Thread collector = new Thread(() -> {
            try {
                for (int i = 1; i <= 2000; i++) {
                    pool.collectCompleted(i);
                }
            } catch (Throwable t) {
                failure.compareAndSet(null, t);
            }
        });
        producer.start();
        collector.start();
        producer.join(5000);
        collector.join(5000);
        if (failure.get() != null) {
            throw new AssertionError("Concurrent SlabPool failed", failure.get());
        }
        pool.collectCompleted(Long.MAX_VALUE);
        assertEquals(0, pool.pendingDeferredCount());
        assertEquals(0, pool.liveAllocationCount());
    }
}
