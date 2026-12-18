package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next34 bundle: the remaining census seats on main
 * {@code 9d9f5a6a5} (after PR #2004 landed), each premise-checked for
 * retention before conversion.
 *
 * <p>Converted (retention premise: the value is consumed synchronously
 * and retained nowhere):
 * <ul>
 *   <li>{@code TerrainCullStage}'s convenience overloads allocated a fresh
 *       {@code CameraPose(0,0,0,0,0)} per call. {@code CameraPose} is an
 *       immutable record and {@code sectionVisible} only reads the pose's
 *       coordinates synchronously, so the overloads now share the single
 *       {@code ORIGIN_POSE} instance.</li>
 *   <li>{@code TerrainCullStage.visibleSections} iterated the store's
 *       descriptor list with an enhanced for loop (one iterator per call);
 *       it now index-loops. The returned list itself is freshly allocated
 *       per call on purpose: it is handed to the caller, who retains it.</li>
 *   <li>{@code SnapshotPackTerrainDriver.gatherShadowBlockEntities}
 *       iterated the snapshot's shadow block entity list with an enhanced
 *       for loop; the sink consumes each entry synchronously inside the
 *       call, so it now index-loops over the same list.</li>
 * </ul>
 *
 * <p>Deliberately NOT converted (retention premise fails), pinned below:
 * <ul>
 *   <li>{@code PackTerrainSnapshot.captureFrom}'s per-frame
 *       {@code ViewSnapshot} records, per-entity
 *       {@code ShadowBlockEntitySnapshot} records and the snapshot object
 *       itself: the snapshot is frozen on the main thread and retained in
 *       the {@code PackWorkerPacket} while the pack worker records from
 *       it on later frames, so none of it can become reused scratch.</li>
 *   <li>{@code PackTerrainSnapshot}'s defensive copy /
 *       {@code Collections.unmodifiableList} wrap of the gathered list:
 *       the snapshot outlives the gather, so the copy semantics are the
 *       race-safety contract (also pinned by
 *       {@code PackTerrainSnapshotOwnershipContractTest}).</li>
 * </ul>
 *
 * <p>The driver gather and the cull convenience overloads are exercised
 * directly (device-free pure code). The snapshot capture seat is
 * main-thread/world-bound, so for it the contract is the allocation shape
 * itself and the pin is structural, in the style of
 * {@code Pack1822Next33ContractTest}: the shape itself is the contract
 * for these seats, as the repository's AGENTS.md permits when stated so.
 */
class Pack1822Next34ContractTest {

    private static SectionDesc section(int x, int y, int z) {
        return new SectionDesc(x, y, z, 0, 0L, 0L, 1, 0, 0, 0, 0, 0);
    }

    private static FrustumPlanes singlePlaneFrustum(float a, float b, float c, float d) {
        float[] planes = new float[FrustumPlanes.FLOAT_COUNT];
        planes[0] = a;
        planes[1] = b;
        planes[2] = c;
        planes[3] = d;
        return FrustumPlanes.of(planes);
    }

    private static PackTerrainSnapshot snapshotWithEntities(
            List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> entities) {
        return new PackTerrainSnapshot(
                1L, 0, TerrainSectionStore.SlotTableSnapshot.EMPTY,
                null, null, null, 0.0f, null, entities);
    }

    @Test
    @DisplayName("origin convenience overloads share one pose and agree with an explicit origin pose")
    void originOverloadsSharePose() {
        assertSame(TerrainCullStage.ORIGIN_POSE, TerrainCullStage.ORIGIN_POSE);
        assertEquals(new CameraPose(0.0, 0.0, 0.0, 0.0f, 0.0f), TerrainCullStage.ORIGIN_POSE);
        FrustumPlanes frustum = singlePlaneFrustum(1.0f, 0.0f, 0.0f, -16.0f);
        assertTrue(TerrainCullStage.sectionVisible(frustum, section(0, 0, 0)));
        assertEquals(
                TerrainCullStage.sectionVisible(frustum, new CameraPose(0.0, 0.0, 0.0, 0.0f, 0.0f), section(0, 0, 0)),
                TerrainCullStage.sectionVisible(frustum, section(0, 0, 0)));
        assertFalse(TerrainCullStage.sectionVisible(
                singlePlaneFrustum(1.0f, 0.0f, 0.0f, -16.001f), section(0, 0, 0)));
        assertTrue(TerrainCullStage.sectionVisible(
                FrustumPlanes.permissive(), section(-1000, -1000, -1000)));
    }

    @Test
    @DisplayName("driver gather delivers every snapshot entity to the sink, in order")
    void gatherDeliversInOrder() {
        List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> entities = List.of(
                new PackTerrainSnapshot.ShadowBlockEntitySnapshot(1, 64, -1, 7),
                new PackTerrainSnapshot.ShadowBlockEntitySnapshot(20, 65, -20, 8),
                new PackTerrainSnapshot.ShadowBlockEntitySnapshot(300, 66, -300, 9));
        SnapshotPackTerrainDriver driver =
                new SnapshotPackTerrainDriver(snapshotWithEntities(entities), null);
        List<String> seen = new ArrayList<>();
        driver.gatherShadowBlockEntities(null,
                (x, y, z, typeId) -> seen.add(x + "," + y + "," + z + "," + typeId));
        assertEquals(List.of("1,64,-1,7", "20,65,-20,8", "300,66,-300,9"), seen);
    }

    @Test
    @DisplayName("driver gather on an empty snapshot delivers nothing and tolerates a null sink")
    void gatherEmpty() {
        SnapshotPackTerrainDriver driver =
                new SnapshotPackTerrainDriver(snapshotWithEntities(List.of()), null);
        List<String> seen = new ArrayList<>();
        driver.gatherShadowBlockEntities(null, (x, y, z, typeId) -> seen.add("hit"));
        assertTrue(seen.isEmpty());
        driver.gatherShadowBlockEntities(null, null);
    }

    private static String readMain(String relative) throws IOException {
        Path p = Paths.get("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1", relative);
        if (!Files.exists(p)) {
            p = Paths.get("src/main/java/org/soutalab/facet/vulkan/terrain/lane1", relative);
        }
        return Files.readString(p);
    }

    @Test
    @DisplayName("structural pins: converted shapes stay converted, retained snapshot shapes stay allocated")
    void structuralPins() throws IOException {
        String cull = readMain("TerrainCullStage.java");
        String originAlloc = "new CameraPose(0.0, 0.0, 0.0, 0.0f, 0.0f)";
        assertEquals(1, cull.split(java.util.regex.Pattern.quote(originAlloc), -1).length - 1,
                "the only origin pose allocation in the file is the shared ORIGIN_POSE constant");
        assertTrue(cull.contains("ORIGIN_POSE"), "the shared origin pose constant exists");
        assertTrue(cull.contains("descriptors.get(i)"),
                "visibleSections index-loops the descriptor list");
        assertTrue(cull.contains("List<SectionDesc> visible = new ArrayList<>();"),
                "visibleSections still allocates the caller-retained result list per call");

        String driver = readMain("SnapshotPackTerrainDriver.java");
        assertTrue(driver.contains("entities.get(i)"),
                "the shadow gather index-loops the snapshot entity list");
        assertFalse(driver.contains("for (PackTerrainSnapshot.ShadowBlockEntitySnapshot e :"),
                "the shadow gather no longer pays an iterator per call");

        String snapshot = readMain("PackTerrainSnapshot.java");
        assertTrue(snapshot.contains("new ViewSnapshot(mp, mf, 0.0f, world.mainFrameId())"),
                "captureFrom still allocates the retained main ViewSnapshot per frame");
        assertTrue(snapshot.contains("new ShadowBlockEntitySnapshot(e.blockX(), e.blockY(), e.blockZ(), e.typeId())"),
                "captureFrom still allocates one retained record per gathered entity");
        assertTrue(snapshot.contains("Collections.unmodifiableList(new ArrayList<>(shadowBlockEntities))"),
                "the public snapshot form still defensively copies the entity list");
    }
}
