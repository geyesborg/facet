package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.TerrainPassKind;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822 (Fly/upload tail): {@code PackRenderWorker} used to construct a fresh
 * {@link SnapshotPackTerrainDriver} for every pack frame, re-allocating its
 * 71-double shadow sweep scratch (568B) and its 256-int packed scratch
 * (1,024B) - and discarding any grown packed capacity - on a default-ON path.
 * The worker now keeps one driver and {@link SnapshotPackTerrainDriver#rebind
 * rebinds} it to each frame's snapshot. These tests execute the production
 * driver and judge by observable state: scratch identity must survive a
 * rebind (including grown capacity), the snapshot must actually switch, and
 * no draw state from the previous snapshot may leak into the next frame.
 */
class SnapshotPackTerrainDriverReuseContractTest {

    private static Object field(SnapshotPackTerrainDriver driver, String name) throws Exception {
        Field f = SnapshotPackTerrainDriver.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(driver);
    }

    private static FrustumPlanes allPassFrustum() {
        return FrustumPlanes.of(new float[]{
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000
        });
    }

    /** Snapshot whose main view sees {@code sections} solid sections of 1 axis quad each. */
    private static PackTerrainSnapshot snapshotWithSections(long frameId, int sections) {
        SectionDesc[] descs = new SectionDesc[sections];
        TerrainSectionStore.LayerRange[][] layers = new TerrainSectionStore.LayerRange[sections][];
        int[][] faceCounts = new int[sections][];
        float[][] centroids = new float[sections][];
        boolean[] coplanar = new boolean[sections];
        int[] coords = new int[sections * 3];
        int[] active = new int[sections];
        TerrainSectionStore.LayerRange empty = new TerrainSectionStore.LayerRange(0, 0, 0, 0);
        for (int i = 0; i < sections; i++) {
            descs[i] = new SectionDesc(i, 0, 0, 0, 0L, 0L, 1, 0, 0, -1, -1, -1);
            layers[i] = new TerrainSectionStore.LayerRange[]{
                    new TerrainSectionStore.LayerRange(i, 1, 0, 0), empty, empty};
            faceCounts[i] = new int[12];
            active[i] = i;
        }
        TerrainSectionStore.SlotTableSnapshot table = new TerrainSectionStore.SlotTableSnapshot(
                100L + frameId, 0L, 0L, descs, layers, faceCounts, centroids, coplanar, coords,
                active, sections, new int[0], 0, sections);
        CameraPose pose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        PackTerrainSnapshot.ViewSnapshot main =
                new PackTerrainSnapshot.ViewSnapshot(pose, allPassFrustum(), 0.0f, frameId);
        return new PackTerrainSnapshot(frameId, 0, table, main, null, null, -1.0f, null, null);
    }

    private static PackTerrainSnapshot emptySnapshot(long frameId) {
        CameraPose pose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        PackTerrainSnapshot.ViewSnapshot main =
                new PackTerrainSnapshot.ViewSnapshot(pose, allPassFrustum(), 0.0f, frameId);
        return new PackTerrainSnapshot(frameId, 0,
                TerrainSectionStore.SlotTableSnapshot.EMPTY, main, null, null, -1.0f, null, null);
    }

    @Test
    @DisplayName("rebind keeps both scratch instances, including grown packed capacity")
    void rebindKeepsScratchInstances() throws Exception {
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(
                snapshotWithSections(1L, 100), (cmd, kind, packed, offset, count) -> { });
        double[] sweepScratch = (double[]) field(driver, "shadowPlaneSweepScratch");
        // 100 draws exceed the initial 256-int packed scratch (64 draws), so
        // the pass must grow it; the grown array is what reuse has to keep.
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        assertEquals(100, driver.lastEmittedDrawCount());
        int[] packedScratch = (int[]) field(driver, "packedScratch");
        assertTrue(packedScratch.length > 256, "packed scratch should have grown past 256 ints");

        driver.rebind(snapshotWithSections(2L, 2));
        assertSame(sweepScratch, field(driver, "shadowPlaneSweepScratch"),
                "sweep scratch instance must survive rebind");
        assertSame(packedScratch, field(driver, "packedScratch"),
                "grown packed scratch instance must survive rebind");
    }

    @Test
    @DisplayName("rebind switches the snapshot and resets per-frame draw state")
    void rebindSwitchesSnapshotAndResetsState() {
        PackTerrainSnapshot first = snapshotWithSections(1L, 3);
        PackTerrainSnapshot second = snapshotWithSections(2L, 1);
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(
                first, (cmd, kind, packed, offset, count) -> { });
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        assertEquals(3, driver.lastEmittedDrawCount());

        driver.rebind(second);
        assertSame(second, driver.snapshot(), "driver must read the rebound snapshot");
        assertEquals(second.residencyGeneration(), driver.terrainResidencyGeneration());
        assertEquals(0, driver.lastEmittedDrawCount(),
                "previous frame's draw count must not leak across a rebind");
    }

    @Test
    @DisplayName("no draws from the previous snapshot leak into the next frame")
    void noDrawLeakAcrossRebind() {
        List<int[]> emitted = new ArrayList<>();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(
                snapshotWithSections(1L, 3),
                (cmd, kind, packed, offset, count) ->
                        emitted.add(Arrays.copyOfRange(packed, offset * 4, (offset + count) * 4)));
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        assertEquals(1, emitted.size());
        assertEquals(3, driver.lastEmittedDrawCount());

        emitted.clear();
        driver.rebind(emptySnapshot(2L));
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        assertEquals(0, driver.lastEmittedDrawCount());
        assertTrue(emitted.isEmpty(),
                "an empty next snapshot must emit nothing, regardless of stale scratch contents");

        // Rebinding back must reproduce the first snapshot's draws exactly:
        // reused scratch is rewritten before it is read.
        driver.rebind(snapshotWithSections(3L, 3));
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        assertEquals(3, driver.lastEmittedDrawCount());
        assertEquals(1, emitted.size());
        assertEquals(6, emitted.get(0)[0], "first section: 1 axis quad -> indexCount 6");
        assertEquals(0, emitted.get(0)[2], "first section: slot 0");
    }
}
