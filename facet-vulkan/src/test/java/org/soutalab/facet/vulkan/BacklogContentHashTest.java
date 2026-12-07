package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The filed content hash the mirror's backlog skip compares against: a name for the write sequence that
 * builds a level - the base record, then the backlog patches in serial order, each folded with its own
 * pixels and geometry.
 * <p>
 * The case the hash exists for is a resource reload (F3+T): the store forgets the atlas's records and every
 * sprite is filed again under new serials, so the serial gate cannot see that nothing changed. These cases
 * pin the three properties the skip's soundness rests on - an identical re-file reproduces the hash while
 * its serials move, any changed byte or moved patch changes it, and the fold a mirror builds from the
 * pending-patch snapshot agrees with the store's own answer.
 */
final class BacklogContentHashTest {

    /** A level past the capture budget (8192x4096 RGBA8 is 128 MiB of pixels), so its patches take the backlog. */
    private static final int ATLAS = 777;
    private static final int ATLAS_W = 8192;
    private static final int ATLAS_H = 4096;

    private static TextureCaptureStore newStore() {
        TextureCaptureStore store = new TextureCaptureStore();
        store.clear();
        store.texLevels().put(TextureCaptureStore.texLevelKey(ATLAS, 0),
                new int[] { ATLAS_W, ATLAS_H, 0x1908 });
        return store;
    }

    /** A patch buffer the store takes ownership of, filled with one byte value. Not freed: the capture holds it. */
    private static ByteBuffer patch(int width, int height, int fill) {
        ByteBuffer buffer = MemoryUtil.memAlloc(width * height * 4);
        MemoryUtil.memSet(MemoryUtil.memAddress(buffer), fill, (long) width * height * 4L);
        return buffer;
    }

    private static void fileAtlas(TextureCaptureStore store, TextureUploadContext stub, int fillB) {
        store.fileTexturePatch(stub, ATLAS, 0, 0, 0, 16, 16, patch(16, 16, 0x11));
        store.fileTexturePatch(stub, ATLAS, 0, 16, 0, 16, 16, patch(16, 16, fillB));
    }

    @Test
    void nothingFiledAnswersUnknown() {
        TextureCaptureStore store = newStore();
        assertEquals(Long.MIN_VALUE, store.textureFiledContentHash(ATLAS, 0),
                "no record and no backlog: the hash must refuse rather than name an empty level");
        assertEquals(TextureCaptureStore.CONTENT_HASH_SEED, store.textureBaseContentHash(ATLAS, 0),
                "with no record the base fold is the seed itself");
    }

    @Test
    void anIdenticalRefileAfterForgetReproducesTheHashUnderNewSerials() {
        TextureCaptureStore store = newStore();
        TextureUploadContext stub = new MinimalContext();
        fileAtlas(store, stub, 0x22);
        long first = store.textureFiledContentHash(ATLAS, 0);
        assertNotEquals(Long.MIN_VALUE, first, "a filed backlog has a hash");
        assertEquals(TextureCaptureStore.CONTENT_HASH_SEED, store.textureBaseContentHash(ATLAS, 0),
                "the atlas has no base record, so its fold starts at the seed");
        long firstSerial = store.textureUploadSerial(ATLAS, 0);

        // The reload: records and backlog are forgotten, the extent stands, every sprite is filed again.
        store.forgetCaptures(ATLAS, 0);
        assertEquals(Long.MIN_VALUE, store.textureFiledContentHash(ATLAS, 0),
                "forgotten is unknown until the re-file lands");
        fileAtlas(store, stub, 0x22);

        assertTrue(store.textureUploadSerial(ATLAS, 0) > firstSerial,
                "the re-file took new serials, which is why the serial gate cannot answer this question");
        assertEquals(first, store.textureFiledContentHash(ATLAS, 0),
                "the same sprites at the same positions are the same filed content, so the skip may fire");
    }

    @Test
    void aChangedOrMovedSpriteChangesTheHash() {
        TextureCaptureStore store = newStore();
        TextureUploadContext stub = new MinimalContext();
        fileAtlas(store, stub, 0x22);
        long first = store.textureFiledContentHash(ATLAS, 0);

        store.forgetCaptures(ATLAS, 0);
        fileAtlas(store, stub, 0x23);
        assertNotEquals(first, store.textureFiledContentHash(ATLAS, 0),
                "one sprite's bytes differ, so the filed content is not what a mirror already holds");

        store.forgetCaptures(ATLAS, 0);
        store.fileTexturePatch(stub, ATLAS, 0, 0, 0, 16, 16, patch(16, 16, 0x11));
        store.fileTexturePatch(stub, ATLAS, 0, 32, 0, 16, 16, patch(16, 16, 0x22));
        assertNotEquals(first, store.textureFiledContentHash(ATLAS, 0),
                "the same pixels at a different position are a different write, so geometry is part of the hash");
    }

    @Test
    void theMirrorFoldOverTheSnapshotAgreesWithTheStore() {
        TextureCaptureStore store = newStore();
        TextureUploadContext stub = new MinimalContext();
        fileAtlas(store, stub, 0x22);

        // What uploadFromGlTexture's backlog application folds as it applies: the base, then each snapshot
        // patch's own hash in order. The skip is only sound if this equals the store's filed hash.
        long fold = store.textureBaseContentHash(ATLAS, 0);
        List<TextureCaptureStore.PendingPatch> pending = store.texturePendingPatches(ATLAS, 0);
        assertEquals(2, pending.size(), "both sprites are waiting in the backlog");
        for (TextureCaptureStore.PendingPatch patch : pending) {
            assertTrue(patch.contentHashKnown, "a patch filed by the backlog path carries its hash");
            fold = TextureCaptureStore.mixContentHash(fold, patch.contentHash);
        }
        assertEquals(store.textureFiledContentHash(ATLAS, 0), fold,
                "the mirror's fold of the applied sequence and the store's filed hash are one value");
    }

    @Test
    void aRecordFoldsAsTheBaseAndAnUndefinedRecordAnswersUnknown() {
        TextureCaptureStore store = newStore();
        TextureUploadContext stub = new MinimalContext();
        int texture = 4242;

        ByteBuffer pixels = MemoryUtil.memAlloc(8 * 8 * 4);
        try {
            MemoryUtil.memSet(MemoryUtil.memAddress(pixels), 0x41, 8 * 8 * 4L);
            store.texImagePixels(stub, "glTexImage2D", 0x0DE1, 0, 0x8058, 8, 8, 0, 0x1908, 0x1401,
                    MemoryUtil.memAddress(pixels));
        } finally {
            MemoryUtil.memFree(pixels);
        }
        long recordHash = TextureCaptureStore.patchContentHash(
                store.textureUploadRgba8(texture, 0, new int[2]), 0, 0, 8, 8);
        assertEquals(TextureCaptureStore.mixContentHash(TextureCaptureStore.CONTENT_HASH_SEED, recordHash),
                store.textureBaseContentHash(texture, 0),
                "a whole record folds as the base: seed, then the record's own hash");
        assertEquals(store.textureBaseContentHash(texture, 0), store.textureFiledContentHash(texture, 0),
                "with no backlog the filed hash is the base fold alone");

        store.undefinedLevel(stub, texture, 0, 8, 8, 1);
        assertEquals(Long.MIN_VALUE, store.textureBaseContentHash(texture, 0),
                "a record with no game pixels is refused by the mirror path, so no fold may claim it");
        assertEquals(Long.MIN_VALUE, store.textureFiledContentHash(texture, 0),
                "and the filed hash built on it is unknown as well");
    }

    private static final class MinimalContext implements TextureUploadContext {
        @Override public void recordExtent(int target, int level, int internal, int width, int height) {}
        @Override public int uploadTargetName(int target) { return 4242; }
        @Override public long putTexLevelKey(int name, int level) { return TextureCaptureStore.texLevelKey(name, level); }
        @Override public int pixelUnpackBuffer() { return 0; }
        @Override public void pixelUnpackBuffer(int buffer) {}
        @Override public java.nio.ByteBuffer pixelUnpackStorage() { return null; }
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
