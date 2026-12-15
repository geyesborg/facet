package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.shader.AttachmentFormatKey;
import org.soutalab.facet.core.shader.BlendStateSpec;
import org.soutalab.facet.core.shader.DescriptorBindingPlan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The main-pose hysteresis of {@link TerrainDrawStage}'s CPU visible cache must not
 * pin a stale visible set. The hysteresis reuses the previous build while the camera
 * stays within 0.75 blocks (and the same section cell) under an equivalent frustum; that
 * reuse is only sound when the build it reuses culled with a margin covering that
 * movement - the 1.0-block pad the visibility-graph BFS, the region tier and the
 * translucent-only walk already apply. The per-section test of the full (non-BFS) walk
 * must carry the same pad, or a section that enters the frustum within the hysteresis
 * radius stays missing until the camera leaves it.
 *
 * <p>Executes the production record path through a fake sink and judges by the emitted
 * command count: a stage that recorded an earlier nearby pose must draw exactly what a
 * fresh stage draws at the new pose.
 */
class MainPoseHysteresisCullContractTest {

    /** Keeps camera-relative x >= -8; every other plane is permissive. */
    private static FrustumPlanes leftPlaneAtMinusEight() {
        float[] coefficients = new float[FrustumPlanes.FLOAT_COUNT];
        for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
            coefficients[plane * 4 + 3] = 1f;
        }
        coefficients[FrustumPlanes.LEFT * 4] = 1f;
        coefficients[FrustumPlanes.LEFT * 4 + 3] = 8f;
        return FrustumPlanes.of(coefficients);
    }

    /** Sections (0,0,0) and (-1,0,0): world x 0..16 and -16..0. */
    private static TerrainWorld world() {
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(1 << 20),
                new HostSlabSpace(1 << 20), new HostSlabSpace(1 << 16));
        List<PackedAxisQuad> quads = List.of(
                PackedAxisQuad.of(0, 0, 0, 1, false, 1, 1, 0, 0, 0, 15, 15, 255, 0, 0, 0, 0));
        SectionGeometry geometry = new SectionGeometry(quads, List.of(), List.of(),
                List.of(), List.of(), List.of(), new short[0]);
        store.upload(0, 0, 0, geometry, 1L);
        store.upload(-1, 0, 0, geometry, 1L);
        return new TerrainWorld(store);
    }

    private static TerrainStageProgram program() {
        return new TerrainStageProgram(TerrainPassKind.MAIN_SOLID,
                SpirvModuleBundle.of(new int[]{0x07230203}, new int[]{0x07230203}),
                AttachmentFormatKey.of(new int[]{44}, 0, 0),
                BlendStateSpec.opaque(1), 0.0f, true, true, DescriptorBindingPlan.empty());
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

    private static final class CountingSink implements TerrainDrawStage.DrawSink {
        int commands;

        @Override
        public void draw(VulkanCommandStream stream, TerrainPassKind kind, int[] packed,
                         int offset, int commandCount) {
            commands += commandCount;
        }
    }

    private static int recordMainSolid(TerrainDrawStage stage, CountingSink sink, CameraPose pose,
                                       long frameId) {
        sink.commands = 0;
        stage.prepareMainView(pose, leftPlaneAtMinusEight(), frameId);
        stage.recordTerrainDrawsInScope(new FakeStream(), TerrainPassKind.MAIN_SOLID, program());
        return sink.commands;
    }

    @Test
    void subBlockStepIntoTheFrustumDrawsWhatAFreshBuildDraws() {
        // At x = 8.3 the (-1,0,0) section's camera-relative max x is -8.3, outside the
        // x >= -8 plane. At x = 7.7 (0.6 blocks away, same section cell, equal frustum:
        // inside the hysteresis) its max x is -7.7, inside the plane.
        CameraPose before = new CameraPose(8.3, 8.0, 8.0, 0.0f, 0.0f);
        CameraPose after = new CameraPose(7.7, 8.0, 8.0, 0.0f, 0.0f);

        CountingSink freshSink = new CountingSink();
        TerrainWorld freshWorld = world();
        TerrainDrawStage fresh = new TerrainDrawStage(freshWorld, new TerrainCullStage(freshWorld), freshSink);
        int expected = recordMainSolid(fresh, freshSink, after, 1L);
        assertEquals(2, expected, "a fresh build at the new pose draws both sections");

        CountingSink sink = new CountingSink();
        TerrainWorld world = world();
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world), sink);
        recordMainSolid(stage, sink, before, 1L);
        assertEquals(expected, recordMainSolid(stage, sink, after, 2L),
                "the hysteresis must not keep a section culled that the new pose shows");
    }
}
