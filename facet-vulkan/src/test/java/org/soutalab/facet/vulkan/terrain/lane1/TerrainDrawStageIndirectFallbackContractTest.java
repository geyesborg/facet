package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.geometry.PackedAxisQuad;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for R-242 / DS PATHS 15: when the indirect sink reports
 * {@code canDrawIndirect() == false}, {@link TerrainDrawStage} must fall back
 * to CPU emission instead of invoking the indirect sink and silently dropping terrain.
 */
class TerrainDrawStageIndirectFallbackContractTest {

    @Test
    void fallsBackToCpuSinkWhenIndirectSinkReportsIncapable() {
        TerrainSectionStore store = new TerrainSectionStore(new HostSlabSpace(64 * 1024));
        SectionDesc desc = new SectionDesc(0, 0, 0, 0f, 0f, 0f, 16f, 16f, 16f, 0, 0, 1, 0, 0, 0, 0);
        PackedAxisQuad quad = PackedAxisQuad.pack(0, 0, 0, 0, 1, 1, 0, 0, 0, 0, 0, 0, 0, 0);
        store.uploadSection(desc, new PackedAxisQuad[]{quad}, null);

        TerrainWorld world = new TerrainWorld(store);
        FrustumPlanes openAll = new FrustumPlanes(new float[]{
                0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1,
                0, 0, 0, 1, 0, 0, 0, 1, 0, 0, 0, 1
        });
        world.setMainView(new CameraPose(0, 0, 0, 0, 0), openAll, 1L);

        AtomicInteger cpuDraws = new AtomicInteger();
        AtomicInteger indirectDraws = new AtomicInteger();
        TerrainDrawStage stage = new TerrainDrawStage(
                world,
                new TerrainCullStage(world),
                (stream, kind, packed, offset, count) -> cpuDraws.addAndGet(count));
        stage.setIndirectDrawSink(new TerrainDrawStage.IndirectDrawSink() {
            @Override
            public boolean canDrawIndirect() {
                return false;
            }

            @Override
            public void drawPass(VulkanCommandStream stream, TerrainPassKind kind, int layer) {
                indirectDraws.incrementAndGet();
            }
        });
        stage.armIndirect(1L);

        VulkanCommandStream dummy = new VulkanCommandStream() {
            @Override public long nativeCommandBuffer() { return 0L; }
            @Override public int frameSlot() { return 0; }
            @Override public void beginRendering(ActiveRenderTargets targets) {}
            @Override public void endRendering() {}
            @Override public void bindTerrainProgram(TerrainStageProgram program) {}
        };
        stage.recordTerrainDrawsInScope(dummy, TerrainPassKind.MAIN_SOLID, null);

        assertEquals(0, indirectDraws.get(), "incapable indirect sink must not be invoked");
        assertTrue(cpuDraws.get() > 0, "CPU fallback must emit the visible section's terrain draws");
    }
}
