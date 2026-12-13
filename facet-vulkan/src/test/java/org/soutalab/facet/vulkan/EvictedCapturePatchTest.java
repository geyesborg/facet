package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A patch that arrives after the store dropped its level's capture to save memory.
 * <p>
 * The mirror still holds the level's whole image, so the patch must reach it as a region write. Laying a zeroed
 * extent-sized surface and pasting the patch into it, as for a level that was never uploaded, hands the mirror a
 * whole record of zeros: JourneyMap's 512x512 region tile went transparent except for its 16x16 chunk updates.
 * <p>
 * Every case drives the production upload, eviction and patch paths of {@link TextureCaptureStore}.
 */
final class EvictedCapturePatchTest {

    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA8 = 0x8058;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_UNSIGNED_BYTE = 0x1401;

    /** The map tile's GL name and edge. */
    private static final int TILE = 5;
    private static final int TILE_SIZE = 512;

    private final Context context = new Context();
    private final TextureCaptureStore store = new TextureCaptureStore();

    @Test
    void aPatchAfterEvictionIsARegionWriteAndNotAZeroedLevel() {
        uploadTileAndSupplyIt();
        evictTheTile();

        patchTile(32, 48, 0x55);

        assertNull(this.store.textureUploadRgba8(TILE, 0, new int[2]),
                "a whole record here is the zeroed surface that overwrites the mirror's image");
        List<TextureCaptureStore.PendingPatch> pending = this.store.texturePendingPatches(TILE, 0);
        assertEquals(1, pending.size(), "the patch itself still has to reach the mirror");
        TextureCaptureStore.PendingPatch patch = pending.get(0);
        assertEquals(32, patch.x);
        assertEquals(48, patch.y);
        assertEquals(16, patch.width);
        assertEquals(16, patch.height);
        assertEquals((byte) 0x55, patch.pixels.get(0));
        assertEquals(TextureCaptureStore.SUPPLY_NOW, this.store.facet$supplyDecision(TILE, 0),
                "the pending patch is content to supply");
    }

    @Test
    void aPatchAfterASettledReleaseIsARegionWriteToo() {
        uploadTileAndSupplyIt();
        assertEquals(1L, this.store.releaseSettledTextureCaptures()[0], "the supplied tile is settled");

        patchTile(32, 48, 0x55);

        assertNull(this.store.textureUploadRgba8(TILE, 0, new int[2]), "no zeroed whole record");
        assertEquals(1, this.store.texturePendingPatches(TILE, 0).size());
    }

    @Test
    void aRegionPatchedAgainBeforeTheMirrorReadsItWaitsOnce() {
        uploadTileAndSupplyIt();
        evictTheTile();

        for (int tick = 0; tick < 100; tick++) {
            patchTile(0, 0, tick);
        }
        patchTile(16, 0, 0x55);

        List<TextureCaptureStore.PendingPatch> pending = this.store.texturePendingPatches(TILE, 0);
        assertEquals(2, pending.size(), "one waiting patch per region");
        assertEquals((byte) 99, pending.get(0).pixels.get(0), "the newest write of the region is the one kept");
    }

    @Test
    void aMipLevelIsNotSentToABacklogTheMirrorNeverReplays() {
        upload(TILE, 1, TILE_SIZE / 2, 0x44);
        assertNotNull(this.store.textureUploadRgba8(TILE, 1, new int[2]));
        evictTheTile();

        patch(1, 0, 0, 0x55);

        assertFalse(this.store.textureHasPendingPatches(TILE, 1));
        assertNotNull(this.store.textureUploadRgba8(TILE, 1, new int[2]));
    }

    @Test
    void aWholeUploadAfterEvictionReplacesTheWaitingPatches() {
        uploadTileAndSupplyIt();
        evictTheTile();
        patchTile(0, 0, 0x55);

        uploadTile(0x66);

        assertFalse(this.store.textureHasPendingPatches(TILE, 0),
                "a patch older than the whole image must not be replayed over it");
        assertEquals((byte) 0x66, this.store.textureUploadRgba8(TILE, 0, new int[2]).get(0));
        patchTile(16, 0, 0x77);
        assertFalse(this.store.textureHasPendingPatches(TILE, 0), "the level has a capture again, so patches paste");
        ByteBuffer whole = this.store.textureUploadRgba8(TILE, 0, new int[2]);
        assertEquals((byte) 0x66, whole.get(0));
        assertEquals((byte) 0x77, whole.get(16 * 4));
    }

    @Test
    void aReusedNameDoesNotInheritTheEviction() {
        uploadTileAndSupplyIt();
        evictTheTile();
        this.store.forgetCaptures(TILE, 0);

        patchTile(0, 0, 0x55);

        assertNotNull(this.store.textureUploadRgba8(TILE, 0, new int[2]),
                "the new texture has no mirrored image behind it, so its patch lays an undefined surface");
        assertFalse(this.store.textureHasPendingPatches(TILE, 0));
    }

    private void uploadTileAndSupplyIt() {
        uploadTile(0x44);
        assertNotNull(this.store.textureUploadRgba8(TILE, 0, new int[2]), "the mirror takes the whole image");
    }

    private void uploadTile(int fill) {
        upload(TILE, 0, TILE_SIZE, fill);
    }

    /** Uploads other textures past the byte budget, which evicts the oldest supplied capture. */
    private void evictTheTile() {
        int size = 2048;
        long bytes = (long) size * size * 4L;
        for (int i = 0; i <= TextureCaptureStore.MAX_TOTAL_CAPTURE_BYTES / bytes; i++) {
            upload(100 + i, 0, size, 0x22);
        }
        assertTrue(this.store.evictedCaptures() > 0L, "the uploads must exceed the byte budget");
        assertNull(this.store.textureUploadRgba8(TILE, 0, new int[2]), "the tile's capture was evicted");
    }

    private void upload(int name, int level, int size, int fill) {
        ByteBuffer pixels = filled(size, size, fill);
        try {
            this.store.texImageForName(this.context, name, GL_TEXTURE_2D, level, GL_RGBA8, size, size, 0, GL_RGBA,
                    GL_UNSIGNED_BYTE, MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    private void patchTile(int x, int y, int fill) {
        patch(0, x, y, fill);
    }

    private void patch(int level, int x, int y, int fill) {
        ByteBuffer pixels = filled(16, 16, fill);
        try {
            this.store.texSubImageForName(this.context, TILE, level, x, y, 16, 16, GL_RGBA, GL_UNSIGNED_BYTE,
                    MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
    }

    private static ByteBuffer filled(int width, int height, int fill) {
        ByteBuffer pixels = MemoryUtil.memAlloc(width * height * 4);
        MemoryUtil.memSet(MemoryUtil.memAddress(pixels), fill, pixels.capacity());
        return pixels;
    }

    /** Records extents the way the live entrance does and otherwise answers GL's default pixel-store state. */
    private final class Context implements TextureUploadContext {
        @Override public void recordExtent(int target, int level, int internal, int width, int height) {}
        @Override public void recordExtentForName(int name, int level, int internal, int width, int height) {
            EvictedCapturePatchTest.this.store.texLevels().put(putTexLevelKey(name, level),
                    new int[] { width, height, internal });
        }
        @Override public int uploadTargetName(int target) { return TILE; }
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
