package org.soutalab.facet.vulkan;

import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * C-07 entry coverage: the DSA spellings of the texture uploads must reach the same capture the bound
 * spellings reach. The core DSA sub-image and the EXT direct-state-access image sat in the stub table's
 * no-op list (and the EXT name had no transformer route at all), so a texture written only through them
 * kept a stale - or no - mirror while the identical bound call refreshed it.
 */
class NamedTextureUploadCoverageTest {
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_TEXTURE_WIDTH = 0x1000;
    private static final int GL_TEXTURE_HEIGHT = 0x1001;
    private static final int GL_COMPRESSED_RGBA_S3TC_DXT1 = 0x83F1;

    private static Object install() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        var installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        Object previous = installed.get(null);
        installed.set(null, ctor.newInstance());
        return previous;
    }

    private static void restore(Object previous) throws Exception {
        var installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, previous);
    }

    @Test
    void extDsaImageFilesItsPixelsUnderTheNamedTexture() throws Exception {
        Object previous = install();
        try {
            int texture = 901;
            ByteBuffer pixels = MemoryUtil.memAlloc(4 * 4 * 4);
            try {
                MemoryUtil.memSet(MemoryUtil.memAddress(pixels), 0x2A, 4 * 4 * 4L);
                // (texture, target, level, internal, width, height, border, format, type, pixels): no bind
                // precedes it - the name in slot 0 is the whole addressing.
                call("glTextureImage2DEXT", texture, GL_TEXTURE_2D, 0, GL_RGBA8, 4, 4, 0, GL_RGBA,
                        GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
            } finally {
                MemoryUtil.memFree(pixels);
            }
            assertEquals(4, VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0, GL_TEXTURE_WIDTH),
                    "the EXT image's extent is recorded under its name");
            assertEquals(4, VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0, GL_TEXTURE_HEIGHT));
            assertNotNull(VulkanTextureRegistry.captureStore().textureUploadRgba8(texture, 0, new int[2]),
                    "the EXT image's pixels are captured, not dropped with the old no-op row");
            assertTrue(VulkanTextureRegistry.captureStore().textureLevelHasGamePixels(texture, 0),
                    "and they are game content, so a mirror can be built from them");
        } finally {
            restore(previous);
        }
    }

    @Test
    void dsaSubImagePatchesTheNamedTexture() throws Exception {
        Object previous = install();
        try {
            int texture = 902;
            ByteBuffer full = MemoryUtil.memAlloc(4 * 4 * 4);
            ByteBuffer patch = MemoryUtil.memAlloc(4);
            try {
                MemoryUtil.memSet(MemoryUtil.memAddress(full), 0x11, 4 * 4 * 4L);
                MemoryUtil.memSet(MemoryUtil.memAddress(patch), 0xAB, 4L);
                call("glTextureImage2DEXT", texture, GL_TEXTURE_2D, 0, GL_RGBA8, 4, 4, 0, GL_RGBA,
                        GL_UNSIGNED_BYTE, MemoryUtil.memAddress(full));
                long before = VulkanTextureRegistry.captureStore().textureUploadSerial(texture, 0);
                // The stub table's DSA row: (texture, level, x, y, width, height, format, type, pixels).
                call("glTextureSubImage2D", texture, 0, 1, 1, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE,
                        MemoryUtil.memAddress(patch));
                assertTrue(VulkanTextureRegistry.captureStore().textureUploadSerial(texture, 0) > before,
                        "a DSA patch is a write to the level, so its serial moves");
                ByteBuffer rgba = VulkanTextureRegistry.captureStore().textureUploadRgba8(texture, 0, new int[2]);
                assertNotNull(rgba);
                assertEquals((byte) 0xAB, rgba.get((1 * 4 + 1) * 4),
                        "the patch lands at its own offset in the named texture's capture");
                assertEquals((byte) 0x11, rgba.get(0), "and the rest of the image is the full upload's");
            } finally {
                MemoryUtil.memFree(full);
                MemoryUtil.memFree(patch);
            }
        } finally {
            restore(previous);
        }
    }

    @Test
    void compressedTexImageRecordsTheExtentItCannotConvert() throws Exception {
        Object previous = install();
        try {
            int texture = 903;
            call("glBindTexture", GL_TEXTURE_2D, texture);
            ByteBuffer blocks = MemoryUtil.memAlloc(32);
            try {
                MemoryUtil.memSet(MemoryUtil.memAddress(blocks), 0x7E, 32L);
                // The receiver the transformer's raw route lands in: extent recorded, payload counted
                // unconverted - the store does not pretend to hold BC bytes it never decoded.
                VulkanTextureRegistry.captureStore().compressedTexImage(CaptureUploadContext.current(),
                        GL_TEXTURE_2D, 0, GL_COMPRESSED_RGBA_S3TC_DXT1, 8, 8, 0, 32,
                        MemoryUtil.memAddress(blocks));
            } finally {
                MemoryUtil.memFree(blocks);
            }
            assertEquals(8, VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0, GL_TEXTURE_WIDTH),
                    "a compressed level's extent is on record even though its payload is not converted");
            assertEquals(8, VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0, GL_TEXTURE_HEIGHT));
        } finally {
            restore(previous);
        }
    }

    private static void call(String name, long... args) throws Exception {
        DirectGlCaptureEntry stub = (DirectGlCaptureEntry) installedInstance();
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        Map<String, Integer> ids = DirectGlCaptureEntry.ids();
        long[] c = new long[16];
        System.arraycopy(args, 0, c, 0, args.length);
        dispatch.invoke(stub, DirectGlCaptureEntry.row(ids.get(name)), c);
    }

    private static Object installedInstance() throws Exception {
        var installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        return installed.get(null);
    }
}
