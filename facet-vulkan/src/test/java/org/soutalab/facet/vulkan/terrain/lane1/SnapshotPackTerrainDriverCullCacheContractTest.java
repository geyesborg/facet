package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.geometry.GeneralQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.ShadowCulling;
import org.soutalab.facet.core.shader.TerrainPassKind;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #6620: {@link SnapshotPackTerrainDriver} used to re-run the frustum (and shadow
 * sweep) test for every terrain kind and every repeated prepass over the same
 * immutable snapshot, and {@link SnapshotPackTerrainDriver#hasShadowTranslucentSections}
 * recomputed the sweep and the shadow predicate independently. These tests execute
 * the production driver and judge by observable draws and the driver's package-private
 * evaluation counters: emission must stay identical to the uncached reference, each
 * view's predicate must run at most once per section per snapshot state, the shadow
 * sweep must be built once per state, and rebinding to a new snapshot, camera, or
 * frustum must invalidate the cached decisions.
 */
class SnapshotPackTerrainDriverCullCacheContractTest {

    private static final int AXIS_BASE = 1000;
    private static final int GENERAL_BASE = 500;

    private static FrustumPlanes allPass() {
        float[] planes = new float[FrustumPlanes.FLOAT_COUNT];
        for (int i = 3; i < planes.length; i += 4) {
            planes[i] = 100000.0f;
        }
        return FrustumPlanes.of(planes);
    }

    /** Keeps everything except sectionX 0 at the x=8 pose: {@code x - 10 >= 0}. */
    private static FrustumPlanes cullLowX() {
        float[] planes = new float[FrustumPlanes.FLOAT_COUNT];
        for (int i = 3; i < planes.length; i += 4) {
            planes[i] = 100000.0f;
        }
        planes[0] = 1.0f;
        planes[3] = -10.0f;
        return FrustumPlanes.of(planes);
    }

    /** Keeps sections 0..2 but culls sectionX 3+ at the x=8 pose: {@code -x + 39 >= 0}. */
    private static FrustumPlanes cullHighX() {
        float[] planes = new float[FrustumPlanes.FLOAT_COUNT];
        for (int i = 3; i < planes.length; i += 4) {
            planes[i] = 100000.0f;
        }
        planes[0] = -1.0f;
        planes[3] = 39.0f;
        return FrustumPlanes.of(planes);
    }

    /** One section per X slot, each carrying non-empty solid, cutout, and translucent ranges. */
    private static TerrainSectionStore.SlotTableSnapshot table(int sections) {
        SectionDesc[] descs = new SectionDesc[sections];
        TerrainSectionStore.LayerRange[][] layers =
                new TerrainSectionStore.LayerRange[sections][];
        int[][] faceCounts = new int[sections][];
        float[][] centroids = new float[sections][];
        boolean[] coplanar = new boolean[sections];
        int[] coords = new int[sections * 3];
        int[] active = new int[sections];
        int[] translucent = new int[sections];
        for (int i = 0; i < sections; i++) {
            descs[i] = new SectionDesc(i, 0, 0, 0,
                    AXIS_BASE * (i + 1) * 16L,
                    GENERAL_BASE * (i + 1) * GeneralQuad.BYTE_SIZE,
                    9, 9, 0, -1, -1, -1);
            layers[i] = new TerrainSectionStore.LayerRange[]{
                    new TerrainSectionStore.LayerRange(1, 2 + i, 1, 1),
                    new TerrainSectionStore.LayerRange(3, 1, 2, 1 + (i & 1)),
                    new TerrainSectionStore.LayerRange(4, 1 + (i % 3), 4, 1)};
            faceCounts[i] = new int[12];
            coords[i * 3] = i;
            active[i] = i;
            translucent[i] = i;
        }
        return new TerrainSectionStore.SlotTableSnapshot(
                1L, 1L, 1L, descs, layers, faceCounts, centroids, coplanar, coords,
                active, sections, translucent, sections, sections);
    }

    private static PackTerrainSnapshot snapshot(long frameId,
                                                PackTerrainSnapshot.ViewSnapshot main,
                                                PackTerrainSnapshot.ViewSnapshot shadow,
                                                TerrainSectionStore.SlotTableSnapshot table,
                                                float gate) {
        return new PackTerrainSnapshot(frameId, 0, table, main, shadow,
                ShadowCulling.DEFAULTS, gate, null, null);
    }

    private static final class RecordingSink implements TerrainDrawStage.DrawSink {
        private final List<int[]> draws = new ArrayList<>();

        @Override
        public void draw(VulkanCommandStream stream, TerrainPassKind kind, int[] packed,
                         int offset, int count) {
            for (int i = offset; i < offset + count; i++) {
                draws.add(new int[]{packed[i * 4], packed[i * 4 + 1],
                        packed[i * 4 + 2], packed[i * 4 + 3]});
            }
        }

        List<int[]> record(SnapshotPackTerrainDriver driver, TerrainPassKind kind) {
            draws.clear();
            driver.recordTerrainDrawsInScope(null, kind, null);
            return new ArrayList<>(draws);
        }
    }

    private record Candidate(int slot, double distance, SectionDesc desc,
                             TerrainSectionStore.LayerRange range) {
    }

    /** Independent uncached emitter: the pre-cache per-kind loop in test form. */
    private static List<int[]> referenceDraws(PackTerrainSnapshot snapshot, TerrainPassKind kind) {
        boolean shadowPass = kind.isShadow();
        int layer = switch (kind) {
            case MAIN_SOLID, SHADOW_SOLID -> TerrainSectionStore.LAYER_SOLID;
            case MAIN_CUTOUT, SHADOW_CUTOUT -> TerrainSectionStore.LAYER_CUTOUT;
            case MAIN_TRANSLUCENT, SHADOW_TRANSLUCENT -> TerrainSectionStore.LAYER_TRANSLUCENT;
        };
        boolean translucent = layer == TerrainSectionStore.LAYER_TRANSLUCENT;
        TerrainSectionStore.SlotTableSnapshot table = snapshot.slotTable();
        PackTerrainSnapshot.ViewSnapshot view = shadowPass ? snapshot.shadowView() : snapshot.mainView();
        PackTerrainSnapshot.ViewSnapshot main = snapshot.mainView();
        int[] candidates = translucent ? table.translucentSlots() : table.activeSlots();
        int candidateCount = translucent ? table.translucentCount() : table.activeCount();
        SectionDesc[] descs = table.descs();
        TerrainSectionStore.LayerRange[][] layers = table.layers();
        double[] sweep = null;
        if (shadowPass && main != null && main.frustum() != null) {
            CameraPose shadowPose = view.pose();
            double yaw = Math.toRadians(shadowPose.yawDegrees());
            double pitch = Math.toRadians(shadowPose.pitchDegrees());
            double cosPitch = Math.cos(pitch);
            sweep = TerrainCullStage.shadowPlaneSweep(main.frustum(),
                    -Math.sin(yaw) * cosPitch, -Math.sin(pitch), Math.cos(yaw) * cosPitch,
                    view.shadowDistance(), null);
        }
        float gate = shadowPass ? snapshot.shadowGateDistance() : -1.0f;
        ShadowCulling culling = shadowPass ? snapshot.shadowCulling() : null;
        List<Candidate> ordered = new ArrayList<>();
        List<int[]> out = new ArrayList<>();
        for (int i = 0; i < candidateCount; i++) {
            int slot = candidates[i];
            if (slot < 0 || slot >= descs.length) {
                continue;
            }
            SectionDesc desc = descs[slot];
            TerrainSectionStore.LayerRange[] slotLayers = layers[slot];
            if (desc == null || slotLayers == null) {
                continue;
            }
            TerrainSectionStore.LayerRange range = slotLayers[layer];
            if (range == null) {
                continue;
            }
            int axisQuads = range.axisQuadCount();
            int generalQuads = range.generalQuadCount();
            if (axisQuads <= 0 && generalQuads <= 0) {
                continue;
            }
            if (gate >= 0.0f && !TerrainCullStage.sectionWithinDistance(
                    main != null ? main.pose() : view.pose(), desc, gate)) {
                continue;
            }
            boolean visible = shadowPass
                    ? TerrainCullStage.shadowSectionVisible(culling, view.frustum(), view.pose(),
                            sweep, main != null ? main.pose() : null, desc)
                    : TerrainCullStage.sectionVisible(view.frustum(), view.pose(), desc);
            if (!visible) {
                continue;
            }
            if (translucent && !shadowPass) {
                double dx = desc.sectionX() * 16.0 + 8.0 - view.pose().x();
                double dy = desc.sectionY() * 16.0 + 8.0 - view.pose().y();
                double dz = desc.sectionZ() * 16.0 + 8.0 - view.pose().z();
                ordered.add(new Candidate(slot, dx * dx + dy * dy + dz * dz, desc, range));
            } else {
                appendReference(out, desc, range, slot);
            }
        }
        if (translucent && !shadowPass) {
            ordered.sort(Comparator.comparingDouble(Candidate::distance).reversed());
            for (Candidate candidate : ordered) {
                appendReference(out, candidate.desc(), candidate.range(), candidate.slot());
            }
        }
        return out;
    }

    private static void appendReference(List<int[]> out, SectionDesc desc,
                                        TerrainSectionStore.LayerRange range, int slot) {
        if (range.axisQuadCount() > 0) {
            int firstQuad = (int) (desc.axisSlabOffset() / 16L) + range.axisQuadOffset();
            out.add(new int[]{range.axisQuadCount() * 6, firstQuad, slot, 0});
        }
        if (range.generalQuadCount() > 0) {
            int firstQuad = (int) (desc.generalSlabOffset() / GeneralQuad.BYTE_SIZE)
                    + range.generalQuadOffset();
            out.add(new int[]{range.generalQuadCount() * 6, firstQuad, slot, 1});
        }
    }

    private static void assertDrawsEqual(List<int[]> expected, List<int[]> actual, String label) {
        assertEquals(expected.size(), actual.size(), label + " draw count");
        for (int i = 0; i < expected.size(); i++) {
            assertArrayEquals(expected.get(i), actual.get(i), label + " draw " + i);
        }
    }

    private static void assertPresent(List<int[]> draws, int slot) {
        assertTrue(draws.stream().anyMatch(d -> d[2] == slot),
                "slot " + slot + " should be emitted");
    }

    private static void assertHidden(List<int[]> draws, int slot) {
        assertFalse(draws.stream().anyMatch(d -> d[2] == slot),
                "slot " + slot + " should be culled");
    }

    @Test
    @DisplayName("cached emission matches the uncached reference for every kind and repeated prepass")
    void cachedEmissionMatchesReferenceAndCullsOncePerView() {
        int sections = 5;
        TerrainSectionStore.SlotTableSnapshot table = table(sections);
        CameraPose pose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        PackTerrainSnapshot snapshot = snapshot(1L,
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 0.0f, 1L),
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 64.0f, 1L),
                table, -1.0f);
        RecordingSink sink = new RecordingSink();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(snapshot, sink);

        assertTrue(driver.hasShadowTranslucentSections());

        TerrainPassKind[] kinds = {
                TerrainPassKind.SHADOW_SOLID,
                TerrainPassKind.SHADOW_CUTOUT,
                TerrainPassKind.MAIN_SOLID,
                TerrainPassKind.MAIN_SOLID, // depth prepass then EQUAL_COLOR prepass
                TerrainPassKind.MAIN_CUTOUT,
                TerrainPassKind.MAIN_CUTOUT,
                TerrainPassKind.SHADOW_TRANSLUCENT,
                TerrainPassKind.MAIN_TRANSLUCENT
        };
        for (TerrainPassKind kind : kinds) {
            List<int[]> emitted = sink.record(driver, kind);
            assertDrawsEqual(referenceDraws(snapshot, kind), emitted, kind.toString());
        }

        assertEquals(sections, driver.mainCullEvaluations(),
                "each main-view section is culled once per snapshot, not once per kind/prepass");
        assertEquals(sections, driver.shadowCullEvaluations(),
                "each shadow-view section is culled once per snapshot, including hasShadowTranslucentSections");
        assertEquals(1, driver.shadowSweepComputations(),
                "the shadow plane sweep is built once and reused by every shadow consumer");
    }

    @Test
    @DisplayName("rebind invalidates cached masks and sweep on snapshot, camera, and frustum changes")
    void rebindInvalidatesViewCachesAndSweep() {
        int sections = 4;
        TerrainSectionStore.SlotTableSnapshot table = table(sections);
        CameraPose pose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        FrustumPlanes lowX = cullLowX();
        FrustumPlanes highX = cullHighX();
        PackTerrainSnapshot first = snapshot(1L,
                new PackTerrainSnapshot.ViewSnapshot(pose, lowX, 0.0f, 1L),
                new PackTerrainSnapshot.ViewSnapshot(pose, highX, 64.0f, 1L),
                table, -1.0f);
        RecordingSink sink = new RecordingSink();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(first, sink);

        List<int[]> mainDraws = sink.record(driver, TerrainPassKind.MAIN_SOLID);
        assertDrawsEqual(referenceDraws(first, TerrainPassKind.MAIN_SOLID), mainDraws, "first main");
        assertEquals(sections, driver.mainCullEvaluations());
        assertHidden(mainDraws, 0);
        assertPresent(mainDraws, 1);
        sink.record(driver, TerrainPassKind.MAIN_SOLID);
        assertEquals(sections, driver.mainCullEvaluations(),
                "a repeated main pass reuses the visibility mask");

        List<int[]> shadowDraws = sink.record(driver, TerrainPassKind.SHADOW_SOLID);
        assertDrawsEqual(referenceDraws(first, TerrainPassKind.SHADOW_SOLID),
                shadowDraws, "first shadow");
        assertEquals(sections, driver.shadowCullEvaluations());
        assertHidden(shadowDraws, sections - 1);
        assertPresent(shadowDraws, 2);
        assertEquals(1, driver.shadowSweepComputations());
        driver.hasShadowTranslucentSections();
        assertEquals(1, driver.shadowSweepComputations(),
                "hasShadowTranslucentSections reuses the shadow sweep");
        assertEquals(sections, driver.shadowCullEvaluations(),
                "hasShadowTranslucentSections reuses the shadow visibility mask");

        // Rebind to a moved camera with the SAME frustum instance: cached main
        // visibility must not survive the camera change; pose x=24 culls sections 0 and 1.
        CameraPose movedPose = new CameraPose(24.0, 8.0, 8.0, 0.0f, 0.0f);
        PackTerrainSnapshot second = snapshot(2L,
                new PackTerrainSnapshot.ViewSnapshot(movedPose, lowX, 0.0f, 2L),
                new PackTerrainSnapshot.ViewSnapshot(pose, highX, 64.0f, 2L),
                table, -1.0f);
        driver.rebind(second);
        assertEquals(0, driver.mainCullEvaluations(), "rebind resets the main-view cull state");
        assertEquals(0, driver.shadowCullEvaluations(), "rebind resets the shadow-view cull state");
        assertEquals(0, driver.shadowSweepComputations(), "rebind resets the sweep state");
        mainDraws = sink.record(driver, TerrainPassKind.MAIN_SOLID);
        assertDrawsEqual(referenceDraws(second, TerrainPassKind.MAIN_SOLID),
                mainDraws, "moved camera");
        assertEquals(sections, driver.mainCullEvaluations());
        assertHidden(mainDraws, 0);
        assertHidden(mainDraws, 1);
        assertPresent(mainDraws, 2);

        // Rebind to permissive main and shadow frustums: both view masks and the
        // sweep must be rebuilt for the new views.
        PackTerrainSnapshot third = snapshot(3L,
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 0.0f, 3L),
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 64.0f, 3L),
                table, -1.0f);
        driver.rebind(third);
        mainDraws = sink.record(driver, TerrainPassKind.MAIN_SOLID);
        assertDrawsEqual(referenceDraws(third, TerrainPassKind.MAIN_SOLID),
                mainDraws, "permissive main");
        assertEquals(sections, driver.mainCullEvaluations());
        for (int slot = 0; slot < sections; slot++) {
            assertPresent(mainDraws, slot);
        }
        shadowDraws = sink.record(driver, TerrainPassKind.SHADOW_CUTOUT);
        assertDrawsEqual(referenceDraws(third, TerrainPassKind.SHADOW_CUTOUT),
                shadowDraws, "permissive shadow");
        assertEquals(sections, driver.shadowCullEvaluations());
        assertEquals(1, driver.shadowSweepComputations());
        for (int slot = 0; slot < sections; slot++) {
            assertPresent(shadowDraws, slot);
        }
    }

    @Test
    @DisplayName("the shadow distance gate still filters candidates without extra view culls")
    void shadowGateStaysPerPass() {
        int sections = 4;
        TerrainSectionStore.SlotTableSnapshot table = table(sections);
        CameraPose pose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        PackTerrainSnapshot snapshot = snapshot(1L,
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 0.0f, 1L),
                new PackTerrainSnapshot.ViewSnapshot(pose, allPass(), 64.0f, 1L),
                table, 24.0f);
        RecordingSink sink = new RecordingSink();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(snapshot, sink);

        assertTrue(driver.hasShadowTranslucentSections());
        TerrainPassKind[] kinds = {
                TerrainPassKind.SHADOW_SOLID,
                TerrainPassKind.SHADOW_CUTOUT,
                TerrainPassKind.SHADOW_TRANSLUCENT,
                TerrainPassKind.SHADOW_SOLID
        };
        for (TerrainPassKind kind : kinds) {
            List<int[]> emitted = sink.record(driver, kind);
            assertDrawsEqual(referenceDraws(snapshot, kind), emitted, kind.toString());
        }
        assertEquals(2, driver.shadowCullEvaluations(),
                "sections beyond the distance gate never reach the cached cull");
        assertEquals(1, driver.shadowSweepComputations());
    }
}
