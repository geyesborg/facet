package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.BlockEntitySink;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.shader.PackTerrainDriver;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.core.shader.TerrainStageProgram;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract tests for V040-FINAL-PLAN §2.2 P1 DualCull single-batch dispatch routing.
 */
final class DualCullDispatchContractTest {

    @Test
    void defaultDriverDualCullFallsBackToMainThenShadow() {
        List<String> calls = new ArrayList<>();
        PackTerrainDriver driver = new PackTerrainDriver() {
            @Override
            public void prepareMainView(CameraPose camera, FrustumPlanes frustum, long frameId) {
            }

            @Override
            public void prepareShadowView(CameraPose camera, FrustumPlanes frustum,
                                          float shadowDistance, long frameId) {
            }

            @Override
            public void recordTerrainPass(VulkanCommandStream cmd, TerrainPassKind kind,
                                          TerrainStageProgram program, ActiveRenderTargets targets) {
            }

            @Override
            public void recordTerrainDrawsInScope(VulkanCommandStream cmd, TerrainPassKind kind,
                                                  TerrainStageProgram program) {
            }

            @Override
            public void gatherShadowBlockEntities(FrustumPlanes shadowFrustum, BlockEntitySink sink) {
            }

            @Override
            public String diagnosticsSummary() {
                return "";
            }

            @Override
            public void recordMainCullDispatch(long nativeCommandBuffer, int frameSlot) {
                calls.add("main:" + nativeCommandBuffer + ":" + frameSlot);
            }

            @Override
            public void recordShadowCullDispatch(long nativeCommandBuffer, int frameSlot) {
                calls.add("shadow:" + nativeCommandBuffer + ":" + frameSlot);
            }
        };

        driver.recordDualCullDispatch(0x1234L, 1);
        assertEquals(List.of("main:4660:1", "shadow:4660:1"), calls);
    }

    @Test
    void drawStageRoutesDualCullToInstalledFusedDispatcher() {
        TerrainSectionStore store = new TerrainSectionStore(
                new HostSlabSpace(1 << 16),
                new HostSlabSpace(1 << 16),
                new HostSlabSpace(1 << 12));
        TerrainWorld world = new TerrainWorld(store);
        TerrainDrawStage stage = new TerrainDrawStage(world, new TerrainCullStage(world),
                (stream, kind, section, range, program) -> {
                });

        List<String> calls = new ArrayList<>();
        stage.setMainCullDispatcher((cmd, slot) -> calls.add("main:" + cmd + ":" + slot));
        stage.setShadowCullDispatcher((cmd, slot) -> calls.add("shadow:" + cmd + ":" + slot));

        // Without dualCullDispatcher installed, falls back to main then shadow.
        stage.recordDualCullDispatch(99L, 0);
        assertEquals(List.of("main:99:0", "shadow:99:0"), calls);

        // With dualCullDispatcher installed, invokes only the fused single-batch path.
        calls.clear();
        stage.setDualCullDispatcher((cmd, slot) -> calls.add("dual:" + cmd + ":" + slot));
        stage.recordDualCullDispatch(100L, 1);
        assertEquals(List.of("dual:100:1"), calls);
    }
}
