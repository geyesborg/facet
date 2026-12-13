package org.soutalab.facet.vulkan.hud;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * Pins #1130 riding HUD bypass telemetry + state reset, plus structural pins for the #1542 /
 * #1545 / #1541 diagnostic and deferred-depth-clear guards.
 */
final class HudCacheRidingBypassContractTest {

    @BeforeEach
    void resetBefore() {
        HudCacheRuntime.resetForTest();
    }

    @AfterEach
    void resetAfter() {
        HudCacheRuntime.resetForTest();
    }

    @Test
    void onRidingBypassCountsFramesAndSurfacesTelemetry() {
        assertEquals(0L, HudCacheRuntime.ridingBypassFrames());
        HudCacheRuntime.onRidingBypass();
        assertEquals(1L, HudCacheRuntime.ridingBypassFrames());
        String line = HudCacheRuntime.hudCacheLine();
        assertTrue(line.contains("riding=true"), "hudCacheLine must report riding=true: " + line);
        assertTrue(line.contains("ridingBypassFrames=1"),
                "hudCacheLine must report ridingBypassFrames=1: " + line);

        HudCacheRuntime.onRidingBypass();
        assertEquals(2L, HudCacheRuntime.ridingBypassFrames());

        HudCacheRuntime.noteNotRiding();
        String afterLine = HudCacheRuntime.hudCacheLine();
        assertTrue(afterLine.contains("riding=false"),
                "noteNotRiding must clear riding flag: " + afterLine);
        assertTrue(afterLine.contains("ridingBypassFrames=2"),
                "ridingBypassFrames must remain cumulative: " + afterLine);
    }

    @Test
    void deferredDepthClearAndVerifyTelemetrySeatsAreWired() throws IOException {
        Path root = Paths.get("").toAbsolutePath();
        Path vulkanSrc = Files.exists(root.resolve("facet-vulkan/src/main/java"))
                ? root.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan")
                : root.resolve("src/main/java/org/soutalab/facet/vulkan");

        String frameCoord = Files.readString(vulkanSrc.resolve("FrameCoordinator.java"));
        assertTrue(frameCoord.contains("deferredDepthClearsDroppedAtFrameBegin"),
                "FrameCoordinator must drop stale deferredMainPreClear at frame begin");
        assertTrue(frameCoord.contains("worldEndHiZAsyncBuilds"),
                "FrameCoordinator must count async Hi-Z builds");

        String adapter = Files.readString(vulkanSrc.resolve("VulkanBackendAdapter.java"));
        assertTrue(adapter.contains("deferredDepthClearsDroppedBeforeLane1"),
                "VulkanBackendAdapter.facet$lane1DrawLayer must drop stale deferred depth clear");

        String groupChange = Files.readString(vulkanSrc.resolve("GroupChange.java"));
        assertTrue(groupChange.contains("lightmapCoordSplits"),
                "GroupChange must count lightmap coordinate splits");

        String diag = Files.readString(vulkanSrc.resolve("BackendDiagnostics.java"));
        assertTrue(diag.contains("worldEndHiZAsyncBuilds="),
                "BackendDiagnostics must emit worldEndHiZAsyncBuilds");
        assertTrue(diag.contains("preHandHiZCalls="),
                "BackendDiagnostics must emit preHandHiZCalls");
        assertTrue(diag.contains("deferredDepthClearsDropped="),
                "BackendDiagnostics must emit deferredDepthClearsDropped");
        assertTrue(diag.contains("lightmapCoordSplits="),
                "BackendDiagnostics must emit lightmapCoordSplits");
        assertTrue(diag.contains("lane3LightingSyncs="),
                "BackendDiagnostics must emit lane3LightingSyncs");

        String runtime = Files.readString(vulkanSrc.resolve("hud/HudCacheRuntime.java"));
        int compStart = runtime.indexOf("public static synchronized void compositeFrontIfReady()");
        assertTrue(compStart >= 0, "compositeFrontIfReady must exist");
        String compWindow = runtime.substring(compStart, Math.min(runtime.length(), compStart + 350));
        assertTrue(compWindow.contains("ridingActive"),
                "#1130: compositeFrontIfReady must guard on ridingActive");
    }
}
