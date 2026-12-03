package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Issue #429 section 3: translucent terrain sections emit back-to-front. The retired
 * lineage mechanism sorted quads within a section into a rewritten index buffer; Lane 1
 * has no index buffer, so the contract lives over the draw stage's CPU emission:
 * sections are ordered by descending squared distance from a sort origin
 * to the section centre, and within a section the quads are ordered by centroid
 * distance (BH-02, {@link TranslucentInSectionOrderContractTest}) - the two identical
 * quads below tie on centroid and keep slab order as one range draw. The
 * origin only advances once the camera has moved at least one block (hysteresis), so a
 * sub-block drift cannot flip near-tie sections. Translucent kinds never take the GPU
 * indirect path, whose atomic-append order carries no back-to-front meaning.
 */
class TranslucentSortContractTest {

    /** A frustum that contains everything: every plane is (0,0,0,1). */
    private static FrustumPlanes allInside() {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            coefficients[plane * 4 + 3] = 1f;
        }
        return FrustumPlanes.of(coefficients);
    }

    private static final class FakeStream implements VulkanCommandStream {
        @Override
        public long nativeCommandBuffer() {
            return 42L;
        }

        @Override
        public void beginRendering(ActiveRenderTargets targets) {
        }

        @Override
        public void endRendering() {
        }

        @Override
        public void bindTerrainProgram(TerrainStageProgram program) {
        }

        @Override
        public int frameSlot() {
            return 0;
        }

        @Override
        public long frameId() {
            return 0L;
        }
    }

    private static final class PackedDraws implements TerrainDrawStage.DrawSink {
        int[] copy = new int[0];
        int count;
        /** Every command of every draw call since {@link #reset()}, in emission order. */
        final List<Integer> emitted = new ArrayList<>();

        @Override
        public void draw(VulkanCommandStream stream, TerrainPassKind kind, int[] packed,
                         int offset, int commandCount) {
            this.copy = Arrays.copyOfRange(packed, offset * 4, (offset + commandCount) * 4);
            this.count = commandCount;
            for (int i = 0; i < commandCount; i++) {
                emitted.add(copy[i * 4 + 2]);
            }
        }

        /** Clears the emitted-command record, so the next pass can be read on its own. */
        void reset() {
            copy = new int[0];
            count = 0;
            emitted.clear();
        }

        /** The section slots of the emitted commands, in emission order. */
        List<Integer> slots() {
            List<Integer> slots = new ArrayList<>();
            for (int i = 0; i < count; i++) {
                slots.add(copy[i * 4 + 2]);
            }
            return slots;
        }
    }

    private static TerrainStageProgram program() {
        return new TerrainStageProgram(TerrainPassKind.MAIN_SOLID,
                SpirvModuleBundle.of(new int[]{0x07230203}, new int[]{0x07230203}),
                AttachmentFormatKey.of(new int[]{44}, 0, 0),
                BlendStateSpec.opaque(1), 0.0f, true, true, DescriptorBindingPlan.empty());
    }

    private static PackedAxisQuad quad() {
        return PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 0, 0, 0,
                15, 15, 255, 0, 0, 0, 0);
    }

    /** A world whose sections carry only translucent axis quads (count per section). */
    private static TerrainWorld worldWithTranslucent(int[][] sectionsAndCounts) {
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        for (int[] entry : sectionsAndCounts) {
            List<PackedAxisQuad> quads = new ArrayList<>();
            for (int i = 0; i < entry[3]; i++) {
                quads.add(quad());
            }
            store.upload(entry[0], entry[1], entry[2], new SectionGeometry(
                    List.of(), List.of(), quads, List.of(), List.of(), List.of(),
                    new short[0]), 1L);
        }
        return new TerrainWorld(store);
    }

    private static ActiveRenderTargets targets() {
        return new ActiveRenderTargets(List.of(), null, 64, 64);
    }

    @Test
    void translucentEmissionIsBackToFrontBySectionDistance() {
        // Slots follow descriptor key order: (0,0,0)=0, (2,0,0)=1, (4,0,0)=2.
        TerrainWorld world = worldWithTranslucent(new int[][]{
                {0, 0, 0, 1}, {2, 0, 0, 1}, {4, 0, 0, 2}});
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);
        stage.prepareMainView(new CameraPose(8, 8, 8, 0, 0), allInside(), 1L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(List.of(2, 1, 0), drawn.slots(),
                "farthest section first, nearest last");
        assertEquals(12, drawn.copy[0],
                "the far section's two translucent quads stay one slab-ordered range draw");
    }

    @Test
    void subBlockCameraMoveKeepsTheSortedOrderUntilOneBlock() {
        // Centres at x=8 (slot 0) and x=40 (slot 1); the distance bisector is x=24.
        TerrainWorld world = worldWithTranslucent(new int[][]{{0, 0, 0, 1}, {2, 0, 0, 1}});
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);

        stage.prepareMainView(new CameraPose(23.7, 8, 8, 0, 0), allInside(), 1L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(List.of(1, 0), drawn.slots(), "from x=23.7 the x=40 centre is farther");

        stage.prepareMainView(new CameraPose(24.2, 8, 8, 0, 0), allInside(), 2L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(List.of(1, 0), drawn.slots(),
                "a 0.5-block drift crosses the bisector but must not flip the order");

        stage.prepareMainView(new CameraPose(25.0, 8, 8, 0, 0), allInside(), 3L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(List.of(0, 1), drawn.slots(),
                "past one block from the sort origin the order is re-evaluated");
    }

    /** An X-facing quad in the plane at {@code minX}, spanning the section's y/z face. */
    private static PackedAxisQuad xQuad(int minX) {
        return PackedAxisQuad.of(minX, 0, 0, 0, false, 16, 16, 0, 0, 0,
                15, 15, 255, 0, 0, 0, 0);
    }

    @Test
    void coplanarSectionEmitsOneRangeCommandInsteadOfAPlan() {
        // Four up-facing quads in one y plane, slab-ordered so their distances from
        // the camera interleave (centroids x = 2, 14, 4, 12 from x=0): a per-quad
        // plan would sort them into four runs of one command each. Coplanar sections
        // skip the plan (W2) - within one plane the order cannot change the blend.
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        List<PackedAxisQuad> quads = List.of(
                PackedAxisQuad.of(1, 14, 7, 1, false, 2, 2, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0),
                PackedAxisQuad.of(13, 14, 7, 1, false, 2, 2, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0),
                PackedAxisQuad.of(3, 14, 7, 1, false, 2, 2, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0),
                PackedAxisQuad.of(11, 14, 7, 1, false, 2, 2, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0));
        store.upload(0, 0, 0, new SectionGeometry(List.of(), List.of(), quads,
                List.of(), List.of(), List.of(), new short[0]), 1L);
        TerrainWorld world = new TerrainWorld(store);
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);
        stage.prepareMainView(new CameraPose(0, 8, 8, 0, 0), allInside(), 1L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(1, drawn.count,
                "a coplanar section emits its axis range as one command, plan or not");
        assertEquals(24, drawn.copy[0], "four quads, six vertices each");
        assertEquals(0, drawn.copy[1], "the range starts at the layer's first quad");
    }

    @Test
    void subBlockDriftAndOpaqueChurnDoNotRebuildThePlan() {
        // One section, two X-facing quads on different planes (centroids x=2 and
        // x=14): not coplanar, so the section carries a real per-quad plan (W2 pin 1).
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        store.upload(0, 0, 0, new SectionGeometry(List.of(), List.of(),
                List.of(xQuad(2), xQuad(14)), List.of(), List.of(), List.of(),
                new short[0]), 1L);
        TerrainWorld world = new TerrainWorld(store);
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);

        stage.prepareMainView(new CameraPose(7.9, 8, 8, 0, 0), allInside(), 1L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(2, drawn.count, "the x=14 quad is farther: two runs");
        assertEquals(1, drawn.copy[1], "the far quad emits first");
        assertEquals(0, drawn.copy[5], "then the near quad");

        // An opaque-only section lands after it in key order, and the camera drifts
        // 0.2 blocks across the quads' bisector (x=8): neither may rebuild the plan.
        store.upload(5, 0, 0, new SectionGeometry(List.of(quad()), List.of(), List.of(),
                List.of(), List.of(), List.of(), new short[0]), 2L);
        stage.prepareMainView(new CameraPose(8.1, 8, 8, 0, 0), allInside(), 2L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(2, drawn.count, "the plan survives sub-block drift and opaque churn");
        assertEquals(1, drawn.copy[1], "the far quad still emits first");

        stage.prepareMainView(new CameraPose(9.0, 8, 8, 0, 0), allInside(), 3L);
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(1, drawn.count,
                "past one block from the sort origin the plan is rebuilt, runs merged");
        assertEquals(12, drawn.copy[0], "both quads in one slab-ordered run");
        assertEquals(0, drawn.copy[1]);
    }

    /**
     * Draws one frame the way a pack with shadow water does: the main translucent pass and
     * the shadow translucent pass in the same frame, each from its own camera.
     */
    private static void drawBothTranslucentPasses(TerrainDrawStage stage, PackedDraws drawn,
                                                 double mainX, double shadowX, long frameId,
                                                 List<Integer> mainSlots,
                                                 List<Integer> shadowSlots) {
        stage.prepareMainView(new CameraPose(mainX, 8, 8, 0, 0), allInside(), frameId);
        stage.prepareShadowView(new CameraPose(shadowX, 8, 8, 0, 0), allInside(), 128f, frameId);
        drawn.reset();
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        mainSlots.addAll(drawn.emitted);
        drawn.reset();
        stage.recordTerrainPass(new FakeStream(), TerrainPassKind.SHADOW_TRANSLUCENT,
                program(), targets());
        shadowSlots.addAll(drawn.emitted);
    }

    @Test
    void theMainTranslucentHysteresisSurvivesAShadowPassInTheSameFrame() {
        // Section centres at x=8 (slot 0) and x=40 (slot 1); the distance bisector is x=24.
        TerrainWorld world = worldWithTranslucent(new int[][]{{0, 0, 0, 1}, {2, 0, 0, 1}});
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);

        List<Integer> mainSlots = new ArrayList<>();
        List<Integer> shadowSlots = new ArrayList<>();
        drawBothTranslucentPasses(stage, drawn, 23.7, 500.0, 1L, mainSlots, shadowSlots);
        assertEquals(List.of(1, 0), mainSlots,
                "main camera at x=23.7: the x=40 section is farther");
        assertEquals(List.of(0, 1), shadowSlots,
                "shadow camera at x=500: the x=8 section is farther - the passes sort apart");

        // The next frame drifts the main camera 0.5 blocks across the bisector while the
        // shadow camera stands still. The shadow pass runs between the two main passes, as
        // it does in a pack frame; it must not reset the main pass's sort origin, or the
        // main order would be re-measured on a sub-block drift and flip - which is exactly
        // the hysteresis the lineage mechanism had and issue #429 section 3 asks for.
        mainSlots.clear();
        shadowSlots.clear();
        drawBothTranslucentPasses(stage, drawn, 24.2, 500.0, 2L, mainSlots, shadowSlots);
        assertEquals(List.of(1, 0), mainSlots,
                "a 0.5-block drift keeps the main order, even with a shadow pass in between");
        assertEquals(List.of(0, 1), shadowSlots, "the shadow pass keeps its own order too");

        // Past one block from its own origin the main pass re-sorts, and only then.
        mainSlots.clear();
        shadowSlots.clear();
        drawBothTranslucentPasses(stage, drawn, 24.9, 500.0, 3L, mainSlots, shadowSlots);
        assertEquals(List.of(0, 1), mainSlots,
                "past one block the main pass re-measures and the nearest section comes last");
        assertEquals(List.of(0, 1), shadowSlots, "the shadow pass still has not moved");

        // One rebuild per pass: the fixed shadow camera never rebuilds again, and the main
        // pass rebuilt twice (frame 1 and frame 3) in a frame sequence that drew six passes.
        assertEquals(2, stage.translucentSortRebuilds(TerrainPassKind.MAIN_TRANSLUCENT),
                "the main order is rebuilt on the first frame and once past one block");
        assertEquals(1, stage.translucentSortRebuilds(TerrainPassKind.SHADOW_TRANSLUCENT),
                "the standing shadow camera rebuilds once, not once per frame");
    }

    @Test
    void translucentKindsNeverTakeTheIndirectPath() {
        TerrainWorld world = worldWithTranslucent(new int[][]{{0, 0, 0, 1}});
        PackedDraws drawn = new PackedDraws();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), drawn);
        stage.setIndirectDrawSink((stream, kind, layer) -> {
            throw new AssertionError("translucent kinds must not draw from the cull regions");
        });
        stage.armIndirect(1L);
        stage.prepareMainView(new CameraPose(8, 8, 8, 0, 0), allInside(), 1L);
        stage.recordTerrainPassIndirect(new FakeStream(), TerrainPassKind.MAIN_TRANSLUCENT,
                program(), targets());
        assertEquals(1, drawn.count, "the translucent pass fell back to the CPU emission");
        assertTrue(stage.indirectArmed(1L), "the fallback does not disarm the indirect path");
    }
}
