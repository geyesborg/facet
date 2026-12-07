package org.soutalab.facet.forge.lod;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.core.lod.LodBudgetLimits;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.vulkan.terrain.lane4.LodTileGeometryRaw;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LodDiskAndSchedulerTest {

    @Test
    void flodDiskStoreRoundTripsCompressedChunkGridWith8KiBHeader(@TempDir Path tmp) throws Exception {
        LodPalette palette = new LodPalette();
        int stone = palette.registerSynthetic(0x7F7F7F, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int water = palette.registerSynthetic(0x2F66B8, 46,
                ColumnarSpan.FLAG_WATER | ColumnarSpan.FLAG_TRANSLUCENT, LodQuad.MATERIAL_WATER, false);

        int w = 8;
        int h = 64;
        int[] mats = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                for (int y = 0; y < 48; y++) {
                    mats[(y * w + z) * w + x] = stone;
                }
                for (int y = 48; y < 60; y++) {
                    mats[(y * w + z) * w + x] = water;
                }
            }
        }
        ColumnarSpan.ColumnGrid original = LodColumnIngester.ingestDenseGrid(w, h, mats, null, null, null, palette);

        LodDiskStore store = new LodDiskStore(tmp);
        store.writeChunk(0, -3, 17, original);

        Path regFile = store.regionFile(0, -3, 17);
        assertTrue(Files.exists(regFile));
        assertTrue(Files.size(regFile) > LodDiskStore.HEADER_BYTES);

        ColumnarSpan.ColumnGrid loaded = store.readChunk(0, -3, 17);
        assertNotNull(loaded);
        assertEquals(original.width, loaded.width);
        assertArrayEquals(original.lengths, loaded.lengths);
        assertArrayEquals(original.spans, loaded.spans);

        // Missing chunk returns null
        assertNull(store.readChunk(0, 99, 99));

        long cleared = store.clearAll();
        assertTrue(cleared > 0L);
        assertNull(store.readChunk(0, -3, 17));
    }

    @Test
    void schedulerPrioritizesAndClampsPerFrameUploads() throws Exception {
        assertTrue(LodBuildScheduler.priorityScore(1, true, 2) < LodBuildScheduler.priorityScore(1, false, 2));
        assertTrue(LodBuildScheduler.priorityScore(1, false, 10) < LodBuildScheduler.priorityScore(2, true, 1));

        LodPalette palette = new LodPalette();
        int stone = palette.registerSynthetic(0x888888, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int w = 32;
        int h = 16;
        int[] mats = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                mats[(0 * w + z) * w + x] = stone;
            }
        }
        ColumnarSpan.ColumnGrid tileGrid = LodColumnIngester.ingestDenseGrid(w, h, mats, null, null, null, palette);

        try (LodBuildScheduler sched = new LodBuildScheduler(2)) {
            for (int i = 0; i < 4; i++) {
                sched.submitMesh(1, i, 0, i * 64, 0, 0, true, i, palette, () -> tileGrid);
            }
            // Wait up to 3s for all 4 background meshes to finish
            long deadline = System.currentTimeMillis() + 3000L;
            while (sched.completedTileCount() < 4 && System.currentTimeMillis() < deadline) {
                Thread.sleep(10L);
            }
            assertEquals(4L, sched.completedTileCount());

            // Drain with UMA RD 32 budget (max 2 tiles/frame)
            LodBudgetLimits uma = LodBudgetLimits.forDevice(true, 32, 8);
            List<LodTileGeometryRaw> batch1 = new ArrayList<>();
            int n1 = sched.drainCompleted(uma, raw -> {
                batch1.add(raw);
                return true;
            });
            assertEquals(2, n1);
            assertEquals(2, batch1.size());
            assertTrue(batch1.get(0).opaqueQuadCount() > 0);
        }
    }

    private static ColumnarSpan.ColumnGrid denseTileGrid(LodPalette palette) {
        int stone = palette.registerSynthetic(0x888888, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int w = 32;
        int h = 16;
        int[] mats = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                mats[(0 * w + z) * w + x] = stone;
            }
        }
        return LodColumnIngester.ingestDenseGrid(w, h, mats, null, null, null, palette);
    }

    private static void awaitCompleted(LodBuildScheduler sched, long count) throws Exception {
        long deadline = System.currentTimeMillis() + 3000L;
        while (sched.completedTileCount() < count && System.currentTimeMillis() < deadline) {
            Thread.sleep(10L);
        }
        assertEquals(count, sched.completedTileCount());
    }

    @Test
    void refusedUploadIsRetriedUntilAcceptedInsteadOfDropped() throws Exception {
        LodPalette palette = new LodPalette();
        ColumnarSpan.ColumnGrid tileGrid = denseTileGrid(palette);
        LodBudgetLimits budget = LodBudgetLimits.forDevice(false, 64, 8);

        // Zero retry delay so the test drains back-to-back; production uses 500 ms.
        try (LodBuildScheduler sched = new LodBuildScheduler(1, 0L, 5)) {
            sched.submitMesh(1, 5, -3, 5 * 64, -3 * 64, 0, true, 0, palette, () -> tileGrid);
            awaitCompleted(sched, 1L);

            // Refuse the first two attempts (fresh drain + first retry), accept the third.
            java.util.concurrent.atomic.AtomicInteger attempts = new java.util.concurrent.atomic.AtomicInteger();
            List<LodTileGeometryRaw> uploaded = new ArrayList<>();
            for (int drain = 0; drain < 10 && uploaded.isEmpty(); drain++) {
                sched.drainCompleted(budget, raw -> {
                    if (attempts.incrementAndGet() < 3) {
                        return false;
                    }
                    uploaded.add(raw);
                    return true;
                });
            }
            assertEquals(3, attempts.get(), "refused uploads must be re-presented, not discarded");
            assertEquals(1, uploaded.size());
            assertEquals(1L, sched.refusedUploadCount());
            assertEquals(0L, sched.droppedUploadCount());
            assertEquals(0, sched.pendingRetryCount());
        }
    }

    @Test
    void uploadDroppedOnlyAfterRetryBudgetExhaustedAndOwnerNotified() throws Exception {
        LodPalette palette = new LodPalette();
        ColumnarSpan.ColumnGrid tileGrid = denseTileGrid(palette);
        LodBudgetLimits budget = LodBudgetLimits.forDevice(false, 64, 8);

        try (LodBuildScheduler sched = new LodBuildScheduler(1, 0L, 3)) {
            sched.submitMesh(1, 5, -3, 5 * 64, -3 * 64, 0, true, 0, palette, () -> tileGrid);
            awaitCompleted(sched, 1L);

            List<Long> droppedKeys = new ArrayList<>();
            for (int drain = 0; drain < 10 && droppedKeys.isEmpty(); drain++) {
                sched.drainCompleted(budget, raw -> false, droppedKeys::add);
            }
            assertEquals(List.of(LodTileGeometryRaw.tileKey(1, 5, -3)), droppedKeys,
                    "the owner must be told which tile was dropped so it can untrack it");
            assertEquals(1L, sched.droppedUploadCount());
            assertEquals(0, sched.pendingRetryCount());
        }
    }

    @Test
    void supersededRetryIsDiscardedSilently() throws Exception {
        LodPalette palette = new LodPalette();
        ColumnarSpan.ColumnGrid tileGrid = denseTileGrid(palette);
        LodBudgetLimits budget = LodBudgetLimits.forDevice(false, 64, 8);

        try (LodBuildScheduler sched = new LodBuildScheduler(1, 0L, 5)) {
            sched.submitMesh(1, 2, 2, 2 * 64, 2 * 64, 0x0001, true, 0, palette, () -> tileGrid);
            awaitCompleted(sched, 1L);
            sched.drainCompleted(budget, raw -> false);
            assertEquals(1, sched.pendingRetryCount());

            // A newer build for the same tile supersedes the pending retry.
            sched.submitMesh(1, 2, 2, 2 * 64, 2 * 64, 0x0007, true, 0, palette, () -> tileGrid);
            awaitCompleted(sched, 2L);
            List<Integer> uploadedMasks = new ArrayList<>();
            List<Long> droppedKeys = new ArrayList<>();
            for (int drain = 0; drain < 10 && uploadedMasks.isEmpty(); drain++) {
                sched.drainCompleted(budget, raw -> {
                    uploadedMasks.add(raw.nearOverlapMask16());
                    return true;
                }, droppedKeys::add);
            }
            assertEquals(List.of(0x0007), uploadedMasks,
                    "only the latest build may upload; the stale retry must not reappear");
            assertTrue(droppedKeys.isEmpty(), "a superseded retry is not an upload drop");
            assertEquals(0L, sched.droppedUploadCount());
            assertEquals(0, sched.pendingRetryCount());
        }
    }

    @Test
    void schedulerCoalescesStaleRebuildsForSameTile() throws Exception {
        LodPalette palette = new LodPalette();
        int stone = palette.registerSynthetic(0x888888, LodQuad.MAX_ALPHA_6, 0, LodQuad.MATERIAL_SAND_STONE, false);
        int w = 32;
        int h = 16;
        int[] mats = new int[w * h * w];
        for (int z = 0; z < w; z++) {
            for (int x = 0; x < w; x++) {
                mats[(0 * w + z) * w + x] = stone;
            }
        }
        ColumnarSpan.ColumnGrid tileGrid = LodColumnIngester.ingestDenseGrid(w, h, mats, null, null, null, palette);

        try (LodBuildScheduler sched = new LodBuildScheduler(1)) {
            // Submit 3 rapid rebuilds for the same tile (1, 0, 0) with different overlap masks.
            sched.submitMesh(1, 0, 0, 0, 0, 0x0001, true, 0, palette, () -> tileGrid);
            sched.submitMesh(1, 0, 0, 0, 0, 0x0003, true, 0, palette, () -> tileGrid);
            sched.submitMesh(1, 0, 0, 0, 0, 0x0007, true, 0, palette, () -> tileGrid);

            long deadline = System.currentTimeMillis() + 3000L;
            List<LodTileGeometryRaw> uploaded = new ArrayList<>();
            LodBudgetLimits budget = LodBudgetLimits.forDevice(false, 64, 8);
            while (uploaded.isEmpty() && System.currentTimeMillis() < deadline) {
                sched.drainCompleted(budget, raw -> {
                    uploaded.add(raw);
                    return true;
                });
                if (uploaded.isEmpty()) {
                    Thread.sleep(10L);
                }
            }
            assertEquals(1, uploaded.size(), "stale partial rebuilds for the same tile must coalesce");
            assertEquals(0x0007, uploaded.get(0).nearOverlapMask16(),
                    "only the latest rebuild should be uploaded");
        }
    }
}
