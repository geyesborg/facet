package org.soutalab.celtium.forge.ui;

import org.soutalab.celtium.forge.terrain.CeltiumTerrainDriver;
import org.soutalab.celtium.forge.terrain.MesherOptions;
import org.soutalab.celtium.forge.terrain.NativeLeafCulling;
import org.soutalab.celtium.vulkan.CeltiumFramePacing;
import org.soutalab.celtium.vulkan.CeltiumLogLimiter;
import org.soutalab.celtium.vulkan.FramePassTimings;
import org.soutalab.celtium.vulkan.PeriodicLog;
import org.soutalab.celtium.vulkan.VulkanContext;
import org.soutalab.celtium.vulkan.VulkanDiagnostics;
import org.soutalab.celtium.vulkan.VulkanSwapchain;
import org.soutalab.celtium.vulkan.hal.RecordsRing;

/**
 * The single seat that pushes {@link CeltiumConfig} values into the engine modules that
 * consume them. The config lives in this (forge) module while its consumers sit in the
 * Vulkan module and the terrain driver, so each consumer exposes a static request seat
 * and this bridge is the only caller that translates config into those requests.
 *
 * <p>Called in full at config load (from {@code CeleritasVintage}'s class init, before
 * any backend exists) and per setting from the video settings pages when a value is
 * applied, so a value the player sets is the value the engine holds from then on.
 */
public final class EngineSettingsBridge {

    private EngineSettingsBridge() {
    }

    /** Pushes every bridged value from the config into its engine seat. */
    public static void applyAll(CeltiumConfig config) {
        applyPresentMode(config);
        applySwapchainImages(config);
        applyUploadBudget(config);
        applyRecordsRing(config);
        applyPacing(config);
        applyTerrain(config);
        applyDebug(config);
    }

    /** The diagnostics section: overlay, log gates, timing instruments, validation. */
    public static void applyDebug(CeltiumConfig config) {
        CeltiumF3Overlay.setPanelEnabledOverride(config.debug.showF3Panel);
        CeltiumF3Overlay.setFullSummaryOverride(config.debug.f3FullSummary);
        CeltiumF3Overlay.setSectionRefreshFramesOverride(config.debug.f3SectionRefreshFrames);
        PeriodicLog.setEnabledOverride(config.debug.periodicLogs);
        VulkanDiagnostics.setEnabledOverride(config.debug.diagnostics);
        FramePassTimings.setPassSplitOverride(config.debug.passSplit);
        FramePassTimings.setTickPercentilesOverride(config.debug.tickPercentiles);
        CeltiumLogLimiter.setLimitOverride(config.debug.logLinesPerTag);
        VulkanContext.setValidationOverride(config.debug.validationLayers);
    }

    /** Present mode: the explicit three-way request on the swapchain's policy. */
    public static void applyPresentMode(CeltiumConfig config) {
        int vkMode = switch (config.presentation.presentMode) {
            case VSYNC -> VulkanSwapchain.PRESENT_FIFO;
            case LOW_LATENCY -> VulkanSwapchain.PRESENT_MAILBOX;
            case UNSYNCED -> VulkanSwapchain.PRESENT_IMMEDIATE;
        };
        VulkanSwapchain.setPresentModeRequested(vkMode);
    }

    /** Preferred swapchain image count. */
    public static void applySwapchainImages(CeltiumConfig config) {
        VulkanSwapchain.setImageCountOverride(config.presentation.swapchainImages);
    }

    /** Per-frame upload byte budget (AUTO clears the override back to the engine default). */
    public static void applyUploadBudget(CeltiumConfig config) {
        VulkanContext.setUploadBudgetOverrideBytes(config.advanced.uploadBudget.overrideBytes());
    }

    /** Lane 2 records-ring slot region size. */
    public static void applyRecordsRing(CeltiumConfig config) {
        RecordsRing.setRegionBytesOverride((long) config.advanced.recordsRingSlotMiB << 20);
    }

    /** Pace-to-refresh switch for the frame pacer. */
    public static void applyPacing(CeltiumConfig config) {
        CeltiumFramePacing.setPacingEnabledOverride(config.performance.paceToRefresh);
    }

    /** Terrain mesh-builder values: thread count, leaf culling mode, greedy switch. */
    public static void applyTerrain(CeltiumConfig config) {
        NativeLeafCulling.Mode leafMode =
                NativeLeafCulling.Mode.valueOf(config.quality.leafCullingMode.name());
        CeltiumTerrainDriver.setMeshBuilderSettings(
                config.performance.chunkBuilderThreads,
                MesherOptions.packOff(leafMode, config.terrain.greedyMeshing));
    }
}
