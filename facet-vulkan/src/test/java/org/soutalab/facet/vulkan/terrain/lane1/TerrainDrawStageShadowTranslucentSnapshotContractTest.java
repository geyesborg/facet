package org.soutalab.facet.vulkan.terrain.lane1;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@link TerrainDrawStage#hasShadowTranslucentSections()} runs on the pack worker while the game
 * thread uploads and removes sections. It used to walk the live shared slot view without the store
 * monitor, so a slot removed mid-scan NPE'd or the gate mis-evaluated. The gate must read the
 * frame's fixed residency or an immutable snapshot, and skip cleared or truncated slot entries.
 *
 * <p>The banned-identifier scan is a source-shape contract: the code's shape itself is the
 * contract (a worker-thread read must not call the live slot view), per AGENTS.md.
 */
class TerrainDrawStageShadowTranslucentSnapshotContractTest {

    private static final CameraPose POSE = new CameraPose(0, 0, 0, 0, 0);

    private static FrustumPlanes allInside() {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            coefficients[plane * 4 + 3] = 1f;
        }
        return FrustumPlanes.of(coefficients);
    }

    private static TerrainSectionStore newStore() {
        return new TerrainSectionStore(new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 16));
    }

    private static TerrainDrawStage stage(TerrainWorld world) {
        return new TerrainDrawStage(world, new TerrainCullStage(world),
                (stream, kind, packed, offset, count) -> {});
    }

    private static SectionGeometry translucentSection() {
        PackedAxisQuad quad = PackedAxisQuad.of(0, 0, 0, 0, false,
                1, 1, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0);
        return new SectionGeometry(List.of(), List.of(), List.of(quad),
                List.of(), List.of(), List.of(), new short[0]);
    }

    private static SectionDesc desc(int sectionX) {
        return new SectionDesc(sectionX, 0, 0, 0, 0L, 0L, 1, 0, 0,
                SectionDesc.NO_AUXILIARY, SectionDesc.NO_MID_TEXCOORD, SectionDesc.NO_MID_BLOCK);
    }

    private static TerrainSectionStore.LayerRange[] fullLayers() {
        return new TerrainSectionStore.LayerRange[]{
                TerrainSectionStore.LayerRange.EMPTY,
                TerrainSectionStore.LayerRange.EMPTY,
                new TerrainSectionStore.LayerRange(0, 1, 0, 0)};
    }

    private static TerrainSectionStore.SlotView newView(long generation, int slotHighWater) {
        TerrainSectionStore.SlotView view = new TerrainSectionStore.SlotView();
        view.generation = generation;
        view.translucentGeneration = generation;
        view.slotHighWater = slotHighWater;
        view.activeCount = 0;
        view.activeSlots = new int[0];
        view.sectionCoords = new int[0];
        return view;
    }

    @Test
    void pinnedFrameViewIsNotTornByLiveStoreMutation() {
        TerrainSectionStore store = newStore();
        store.upload(2, 0, 0, translucentSection(), 1L);
        TerrainWorld world = new TerrainWorld(store);
        TerrainDrawStage stage = stage(world);
        stage.prepareShadowView(POSE, allInside(), 128.0f, 1L);
        world.setFrameView(store.snapshotSlotView());
        assertTrue(stage.hasShadowTranslucentSections());

        store.remove(2, 0, 0, 2L);
        assertTrue(stage.hasShadowTranslucentSections(),
                "the gate must stay on the frame's fixed residency after the live section is removed");

        world.setFrameView(store.snapshotSlotView());
        assertFalse(stage.hasShadowTranslucentSections(),
                "the next frame's view no longer holds a translucent caster");
    }

    @Test
    void tornSnapshotEntriesAreSkippedInsteadOfDereferenced() {
        TerrainWorld world = new TerrainWorld(newStore());
        TerrainDrawStage stage = stage(world);
        stage.prepareShadowView(POSE, allInside(), 128.0f, 1L);

        SectionDesc valid = desc(0);
        SectionDesc[] descs = {null, valid, valid, valid};
        TerrainSectionStore.LayerRange[] noTranslucent =
                {TerrainSectionStore.LayerRange.EMPTY, TerrainSectionStore.LayerRange.EMPTY, null};
        TerrainSectionStore.LayerRange[][] layers = {
                fullLayers(), null, new TerrainSectionStore.LayerRange[2], noTranslucent};
        TerrainSectionStore.SlotView view = newView(11L, 4);
        view.descs = descs;
        view.layers = layers;
        view.translucentSlots = new int[]{0, 1, 2, 3, 99, -1};
        view.translucentCount = 6;
        world.setFrameView(view);

        assertFalse(stage.hasShadowTranslucentSections(),
                "cleared, null, shortened and out-of-range slot entries must not throw or match");
    }

    @Test
    void validEntryStillMatchesAfterMalformedEntries() {
        TerrainWorld world = new TerrainWorld(newStore());
        TerrainDrawStage stage = stage(world);
        stage.prepareShadowView(POSE, allInside(), 128.0f, 1L);

        TerrainSectionStore.SlotView view = newView(12L, 2);
        view.descs = new SectionDesc[]{null, desc(0)};
        view.layers = new TerrainSectionStore.LayerRange[][]{null, fullLayers()};
        view.translucentSlots = new int[]{0, 1, 7};
        view.translucentCount = 3;
        world.setFrameView(view);

        assertTrue(stage.hasShadowTranslucentSections(),
                "a valid visible caster must still answer true beside malformed entries");
    }

    @Test
    void truncatedTranslucentSlotListIsBoundedByItsLength() {
        TerrainWorld world = new TerrainWorld(newStore());
        TerrainDrawStage stage = stage(world);
        stage.prepareShadowView(POSE, allInside(), 128.0f, 1L);

        TerrainSectionStore.SlotView view = newView(13L, 1);
        view.descs = new SectionDesc[]{null};
        view.layers = new TerrainSectionStore.LayerRange[][]{null};
        view.translucentSlots = new int[]{0};
        view.translucentCount = 4;
        world.setFrameView(view);

        assertFalse(stage.hasShadowTranslucentSections(),
                "a count past the shortened list must stop at the list length");
    }

    @Test
    void missingSnapshotArraysReturnFalseWithoutThrowing() {
        TerrainWorld world = new TerrainWorld(newStore());
        TerrainDrawStage stage = stage(world);
        stage.prepareShadowView(POSE, allInside(), 128.0f, 1L);

        TerrainSectionStore.SlotView noSlots = newView(14L, 1);
        noSlots.descs = new SectionDesc[]{desc(0)};
        noSlots.layers = new TerrainSectionStore.LayerRange[][]{fullLayers()};
        noSlots.translucentSlots = null;
        noSlots.translucentCount = 1;
        world.setFrameView(noSlots);
        assertFalse(stage.hasShadowTranslucentSections());

        TerrainSectionStore.SlotView noDescs = newView(15L, 1);
        noDescs.descs = null;
        noDescs.layers = new TerrainSectionStore.LayerRange[][]{fullLayers()};
        noDescs.translucentSlots = new int[]{0};
        noDescs.translucentCount = 1;
        world.setFrameView(noDescs);
        assertFalse(stage.hasShadowTranslucentSections());

        TerrainSectionStore.SlotView noLayers = newView(16L, 1);
        noLayers.descs = new SectionDesc[]{desc(0)};
        noLayers.layers = null;
        noLayers.translucentSlots = new int[]{0};
        noLayers.translucentCount = 1;
        world.setFrameView(noLayers);
        assertFalse(stage.hasShadowTranslucentSections());
    }

    @Test
    void shadowGateReadsSnapshotOrFrameViewNeverTheLiveSlotView() throws IOException {
        String stage = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java");
        String body = methodBody(stage, "public boolean hasShadowTranslucentSections()");
        assertFalse(body.contains(".slotView()"),
                "hasShadowTranslucentSections must not walk the live shared SlotView off the store monitor");
        assertTrue(body.contains("world.frameView()"),
                "the gate must prefer the frame's fixed residency when one is installed");
        assertTrue(body.contains("snapshotSlotView()"),
                "without a fixed frame view the gate must read the store's immutable snapshot");
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "method not found: " + signature);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + signature);
    }
}
