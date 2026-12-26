package org.soutalab.facet.forge.terrain;

import java.lang.management.ManagementFactory;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The mesh workers ask one sprite rectangle per general quad, and the render thread asks the
 * index's size and sprites every frame. Those lookups must answer what the uploaded table holds,
 * without copying that table and without waiting for a thread that holds the index.
 */
class AtlasSpriteIndexLookupContractTest {

    private static final int SPRITES = 3000;

    private static TextureAtlasSprite sprite(int n) {
        float minU = (n % 64) / 64.0f;
        float minV = (n / 64) / 64.0f;
        return new TextureAtlasSprite("test:s" + n) {
            @Override
            public float getMinU() {
                return minU;
            }

            @Override
            public float getMinV() {
                return minV;
            }

            @Override
            public float getMaxU() {
                return minU + 0.015625f;
            }

            @Override
            public float getMaxV() {
                return minV + 0.03125f;
            }
        };
    }

    private static AtlasSpriteIndex filled(TextureAtlasSprite[] sprites) {
        AtlasSpriteIndex index = new AtlasSpriteIndex();
        index.setAtlasSize(1024, 512);
        for (int i = 0; i < sprites.length; i++) {
            sprites[i] = sprite(i);
            assertEquals(i + 1, index.indexFor(sprites[i]));
        }
        return index;
    }

    @Test
    void everyEntryMatchesTheUploadedTable() {
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[200];
        AtlasSpriteIndex index = filled(sprites);
        float[] table = index.rectTable();
        assertEquals((sprites.length + 1) * 4, table.length);
        float[] out = new float[4];
        for (int i = 0; i <= sprites.length; i++) {
            index.rectInto(i, out);
            assertArrayEquals(java.util.Arrays.copyOfRange(table, i * 4, i * 4 + 4), out, 0.0f, "entry " + i);
            assertSame(i == 0 ? null : sprites[i - 1], index.spriteAt(i));
        }
        assertEquals(sprites.length, index.size());
    }

    @Test
    void anIndexOutsideTheTableAnswersTheFallbackEntry() {
        AtlasSpriteIndex index = filled(new TextureAtlasSprite[3]);
        float[] fallback = {0.0f, 0.0f, 16.0f / 1024.0f, 16.0f / 512.0f};
        for (int outside : new int[] {-1, 0, 4, Integer.MAX_VALUE, Integer.MIN_VALUE}) {
            float[] out = {9.0f, 9.0f, 9.0f, 9.0f};
            index.rectInto(outside, out);
            assertArrayEquals(fallback, out, 0.0f, "index " + outside);
            assertNull(index.spriteAt(outside));
        }
        float[] out = new float[4];
        new AtlasSpriteIndex().rectInto(1, out);
        assertArrayEquals(new float[] {0.0f, 0.0f, 1.0f, 1.0f}, out, 0.0f);
    }

    @Test
    void aFacesRectangleDoesNotCopyTheTable() throws Exception {
        AtlasSpriteIndex index = filled(new TextureAtlasSprite[SPRITES]);
        ForgeBlockFaceData faces = TestInstances.allocate(ForgeBlockFaceData.class);
        java.lang.reflect.Field field = ForgeBlockFaceData.class.getDeclaredField("sprites");
        field.setAccessible(true);
        field.set(faces, index);
        var threads = (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long self = Thread.currentThread().threadId();
        float[] out = new float[4];
        faces.spriteRect(SPRITES, out);
        long before = threads.getThreadAllocatedBytes(self);
        for (int i = 0; i < 1000; i++) {
            faces.spriteRect(1 + i, out);
        }
        long allocated = threads.getThreadAllocatedBytes(self) - before;
        // One table of 3001 entries is 48 kB, so 1000 copies would be about 48 MB.
        assertTrue(allocated < 1_000_000L, "1000 lookups allocated " + allocated + " bytes");
        assertEquals(sprite(999).getMinU(), out[0], 0.0f);
    }

    @Test
    void lookupsDoNotWaitForAThreadHoldingTheIndex() throws Exception {
        TextureAtlasSprite[] sprites = new TextureAtlasSprite[10];
        AtlasSpriteIndex index = filled(sprites);
        synchronized (index) {
            CompletableFuture<Void> lookups = CompletableFuture.runAsync(() -> {
                assertEquals(10, index.size());
                assertSame(sprites[4], index.spriteAt(5));
                index.rectInto(5, new float[4]);
            });
            lookups.get(10, TimeUnit.SECONDS);
        }
    }
}
