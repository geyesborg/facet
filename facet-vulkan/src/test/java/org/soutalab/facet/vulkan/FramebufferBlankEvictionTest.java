package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Framebuffer attachments allocated with no data must not push uploaded pixels out of the capture store (#3517).
 * <p>
 * Four 3840x2160 attachments and two 1366x768 ones hold 134.6 MiB of zeros against a 128 MiB cap. Eviction skipped
 * every attachment, so the store stayed over its cap and each new upload evicted every other texture's only copy.
 * Xaero uploads its map tiles once, a few frames before it draws them, so no tile ever got an image.
 * <p>
 * Every case drives the production allocation, upload, eviction and patch paths of {@link TextureCaptureStore}.
 */
final class FramebufferBlankEvictionTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;

    private static final int FIRST_ATTACHMENT = 91000;
    private static final int FIRST_TILE = 92000;
    private static final int TILE_COUNT = 24;
    private static final int[][] ATTACHMENT_SIZES = {
            {1366, 768}, {1366, 768}, {3840, 2160}, {3840, 2160}, {3840, 2160}, {3840, 2160}};

    private final Context context = new Context();
    private final TextureCaptureStore store = new TextureCaptureStore();

    @AfterEach
    void forgetTheFramebuffers() {
        for (int i = 0; i < ATTACHMENT_SIZES.length; i++) {
            FramebufferAttachmentTable.current().framebufferDeleted(FIRST_ATTACHMENT + i);
        }
    }

    @Test
    void uploadedTilesOutliveTheBlankAttachments() {
        allocateTheAttachments();

        uploadTheTiles();

        for (int i = 0; i < TILE_COUNT; i++) {
            ByteBuffer pixels = this.store.textureUploadRgba8(FIRST_TILE + i, 0, new int[2]);
            assertNotNull(pixels, "tile " + i + " was uploaded, never read, and is the only copy of its pixels");
            assertEquals((byte) (i + 1), pixels.get(0));
        }
        assertTrue(this.store.textureCaptureBytes() <= TextureCaptureStore.MAX_TOTAL_CAPTURE_BYTES);
    }

    @Test
    void aDroppedBlankStillWaitsForItsFramebuffer() {
        allocateTheAttachments();
        uploadTheTiles();

        assertNull(this.store.textureUploadRgba8(FIRST_ATTACHMENT, 0, new int[2]), "the oldest blank is the one dropped");
        assertEquals(TextureCaptureStore.SUPPLY_WAIT_FRAMEBUFFER, this.store.facet$supplyDecision(FIRST_ATTACHMENT, 0));
    }

    @Test
    void aPatchIntoADroppedBlankLaysTheBlankAgain() {
        allocateTheAttachments();
        uploadTheTiles();

        patch(FIRST_ATTACHMENT, 32, 48, 0x55);

        assertFalse(this.store.textureHasPendingPatches(FIRST_ATTACHMENT, 0),
                "no mirror holds this level's image, so the patch must not wait as a region write");
        int[] extent = new int[2];
        ByteBuffer whole = this.store.textureUploadRgba8(FIRST_ATTACHMENT, 0, extent);
        assertNotNull(whole);
        assertEquals(1366, extent[0]);
        assertEquals(768, extent[1]);
        assertEquals((byte) 0, whole.get(0));
        assertEquals((byte) 0x55, whole.get((48 * 1366 + 32) * 4));
    }

    @Test
    void anAttachmentTheGameUploadedIntoKeepsItsPixels() {
        allocateTheAttachments();
        patch(FIRST_ATTACHMENT, 0, 0, 0x66);

        uploadTheTiles();

        ByteBuffer pixels = this.store.textureUploadRgba8(FIRST_ATTACHMENT, 0, new int[2]);
        assertNotNull(pixels, "only a blank is free to drop");
        assertEquals((byte) 0x66, pixels.get(0));
    }

    private void allocateTheAttachments() {
        for (int i = 0; i < ATTACHMENT_SIZES.length; i++) {
            int[] size = ATTACHMENT_SIZES[i];
            this.store.texImageForName(this.context, FIRST_ATTACHMENT + i, GL_TEXTURE_2D, 0, GL_RGBA8, size[0], size[1],
                    0, GL_RGBA, GL_UNSIGNED_BYTE, 0L);
            FramebufferAttachmentTable.current().attachColor(FIRST_ATTACHMENT + i, 0, FIRST_ATTACHMENT + i);
        }
    }

    private void uploadTheTiles() {
        for (int i = 0; i < TILE_COUNT; i++) {
            ByteBuffer pixels = filled(64, i + 1);
            try {
                this.store.texImageForName(this.context, FIRST_TILE + i, GL_TEXTURE_2D, 0, GL_RGBA8, 64, 64, 0, GL_RGBA,
                        GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
            } finally {
                MemoryUtil.memFree(pixels);
            }
        }
    }

    private void patch(int name, int x, int y, int fill) {
        ByteBuffer pixels = filled(16, fill);
        try {
            this.store.texSubImageForName(this.context, name, 0, x, y, 16, 16, GL_RGBA, GL_UNSIGNED_BYTE,
                    MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    private static ByteBuffer filled(int edge, int fill) {
        ByteBuffer pixels = MemoryUtil.memAlloc(edge * edge * 4);
        MemoryUtil.memSet(MemoryUtil.memAddress(pixels), fill, pixels.capacity());
        return pixels;
    }

    /** Records extents the way the live entrance does and otherwise answers GL's default pixel-store state. */
    private final class Context implements TextureUploadContext {
        @Override public void recordExtent(int target, int level, int internal, int width, int height) {}
        @Override public void recordExtentForName(int name, int level, int internal, int width, int height) {
            FramebufferBlankEvictionTest.this.store.texLevels().put(putTexLevelKey(name, level),
                    new int[] { width, height, internal });
        }
        @Override public int uploadTargetName(int target) { return 0; }
        @Override public long putTexLevelKey(int name, int level) { return TextureCaptureStore.texLevelKey(name, level); }
        @Override public int pixelUnpackBuffer() { return 0; }
        @Override public void pixelUnpackBuffer(int buffer) {}
        @Override public ByteBuffer pixelUnpackStorage() { return null; }
        @Override public int unpackAlignment() { return 4; }
        @Override public int unpackRowLength() { return 0; }
        @Override public int unpackSkipPixels() { return 0; }
        @Override public int unpackSkipRows() { return 0; }
        @Override public int logicalSizeOf(int bufferName, int capacity) { return capacity; }
        @Override public boolean countPboUploadLog() { return false; }
        @Override public boolean countPixelBufferRefusal() { return false; }
        @Override public void forgetTextureRecords(int name) {}
        @Override public void deleteTextureRecords(int name) {}
    }
}
