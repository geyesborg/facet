package org.soutalab.celtium.forge.ui;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.I18n;
import org.lwjgl.opengl.Display;
import org.soutalab.celtium.forge.ui.OptionEntry.ConfigTarget;
import org.soutalab.celtium.forge.ui.OptionEntry.CycleOption;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionGroup;
import org.soutalab.celtium.forge.ui.OptionEntry.OptionPage;
import org.soutalab.celtium.forge.ui.OptionEntry.SliderOption;
import org.soutalab.celtium.forge.ui.OptionEntry.ToggleOption;
import org.soutalab.celtium.impl.compat.modernui.MuiGuiScaleHook;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;

/**
 * The video settings sections, cut along Facet's own pipeline instead of any other
 * mod's menu: Display (presentation and window), Terrain (mesh building), Lighting,
 * Quality (textures and detail), Shader Packs, Frame Pacing, Advanced (engine memory
 * and transfer), and Diagnostics (the engine's instruments, for engineers).
 *
 * <p>Every Celtium-backed entry names a real consumer: vanilla rows write the game's
 * own options, and each Facet row's field is read by the engine seat its setter pushes
 * through {@link EngineSettingsBridge} (or by a mixin/service that reads the config
 * directly). The consumer-wiring contract test pins that correspondence.
 */
public final class CeltiumVideoSettingsPages {
    private static final Set<OptionFlag> NONE = Collections.emptySet();
    private static final Set<OptionFlag> RENDERER_RELOAD = EnumSet.of(OptionFlag.REQUIRES_RENDERER_RELOAD);
    private static final Set<OptionFlag> RENDERER_UPDATE = EnumSet.of(OptionFlag.REQUIRES_RENDERER_UPDATE);
    private static final Set<OptionFlag> ASSET_RELOAD = EnumSet.of(OptionFlag.REQUIRES_ASSET_RELOAD);
    private static final Set<OptionFlag> RESTART = EnumSet.of(OptionFlag.REQUIRES_RESTART);

    private CeltiumVideoSettingsPages() {
    }

    public static List<OptionPage> createPages(CeltiumConfig celtiumOpts, MinecraftOptionsStorage vanillaOpts) {
        return List.of(
                display(celtiumOpts, vanillaOpts),
                terrain(celtiumOpts, vanillaOpts),
                lighting(celtiumOpts, vanillaOpts),
                quality(celtiumOpts, vanillaOpts),
                shaders(),
                pacing(celtiumOpts),
                advanced(celtiumOpts),
                diagnostics(celtiumOpts)
        );
    }

    // ---- Display ---------------------------------------------------------------------------------

    private static OptionPage display(CeltiumConfig celtiumOpts, MinecraftOptionsStorage vanillaOpts) {
        OptionGroup presentation = new OptionGroup("celtium.options.groups.presentation", List.of(
                new SliderOption(
                        "options.gamma",
                        "celtium.options.brightness.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        0, 100, 1,
                        CeltiumVideoSettingsPages::formatBrightness,
                        () -> MinecraftOptionsStorage.gammaToPercent(vanillaOpts.getData().gammaSetting),
                        v -> vanillaOpts.getData().gammaSetting = MinecraftOptionsStorage.percentToGamma(v)
                ),
                new CycleOption<>(
                        "celtium.options.present_mode.name",
                        "celtium.options.present_mode.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        Arrays.asList(CeltiumConfig.PresentMode.values()),
                        m -> I18n.format(m.translationKey()),
                        () -> celtiumOpts.presentation.presentMode,
                        v -> {
                            celtiumOpts.presentation.presentMode = v;
                            // The vanilla flag stays as the mode's mapping (on only for
                            // VSYNC): other mods and the frame-drive mixin read it, and
                            // the mixin's push agrees with the explicit request, so the
                            // request survives it.
                            boolean vsync = v == CeltiumConfig.PresentMode.VSYNC;
                            vanillaOpts.getData().enableVsync = vsync;
                            Display.setVSyncEnabled(vsync);
                            EngineSettingsBridge.applyPresentMode(celtiumOpts);
                        }
                ),
                new CycleOption<>(
                        "celtium.options.swapchain_images.name",
                        "celtium.options.swapchain_images.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        List.of(2, 3, 4),
                        v -> Integer.toString(v),
                        () -> celtiumOpts.presentation.swapchainImages,
                        v -> {
                            celtiumOpts.presentation.swapchainImages = v;
                            EngineSettingsBridge.applySwapchainImages(celtiumOpts);
                        }
                ),
                new SliderOption(
                        "options.framerateLimit",
                        "celtium.options.fps_limit.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        10, 260, 10,
                        CeltiumVideoSettingsPages::formatFpsLimit,
                        () -> vanillaOpts.getData().limitFramerate,
                        v -> vanillaOpts.getData().limitFramerate = v
                )
        ));

        List<Integer> guiScales = new ArrayList<>();
        for (int i = 0; i <= Math.max(1, MuiGuiScaleHook.getMaxGuiScale()); i++) {
            guiScales.add(i);
        }
        OptionGroup window = new OptionGroup("celtium.options.groups.window", List.of(
                new ToggleOption(
                        "options.fullscreen",
                        "celtium.options.fullscreen.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        () -> vanillaOpts.getData().fullScreen,
                        v -> {
                            vanillaOpts.getData().fullScreen = v;
                            Minecraft client = Minecraft.getMinecraft();
                            if (client.isFullScreen() != v) {
                                client.toggleFullscreen();
                                vanillaOpts.getData().fullScreen = client.isFullScreen();
                            }
                        }
                ),
                new CycleOption<>(
                        "options.guiScale",
                        "celtium.options.gui_scale.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        guiScales,
                        v -> v == 0 ? I18n.format("options.guiScale.auto") : v + "x",
                        () -> vanillaOpts.getData().guiScale,
                        v -> {
                            vanillaOpts.getData().guiScale = v;
                            Minecraft mc = Minecraft.getMinecraft();
                            mc.resize(mc.displayWidth, mc.displayHeight);
                        }
                )
        ));

        OptionGroup indicators = new OptionGroup("celtium.options.groups.indicators", List.of(
                new ToggleOption(
                        "options.viewBobbing",
                        "celtium.options.view_bobbing.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        () -> vanillaOpts.getData().viewBobbing,
                        v -> vanillaOpts.getData().viewBobbing = v
                ),
                new CycleOption<>(
                        "options.attackIndicator",
                        "celtium.options.attack_indicator.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        List.of(0, 1, 2),
                        v -> switch (v) {
                            case 1 -> I18n.format("options.attack.crosshair");
                            case 2 -> I18n.format("options.attack.hotbar");
                            default -> I18n.format("options.off");
                        },
                        () -> vanillaOpts.getData().attackIndicator,
                        v -> vanillaOpts.getData().attackIndicator = v
                )
        ));

        return new OptionPage("display", "celtium.options.pages.display",
                List.of(presentation, window, indicators));
    }

    // ---- Terrain ---------------------------------------------------------------------------------

    private static OptionPage terrain(CeltiumConfig celtiumOpts, MinecraftOptionsStorage vanillaOpts) {
        int maxThreads = Math.max(2, Runtime.getRuntime().availableProcessors());
        OptionGroup mesh = new OptionGroup("celtium.options.groups.mesh_building", List.of(
                new SliderOption(
                        "options.renderDistance",
                        "celtium.options.view_distance.tooltip",
                        ConfigTarget.VANILLA,
                        RENDERER_RELOAD,
                        2, 32, 1,
                        v -> I18n.format("options.chunks", v),
                        () -> vanillaOpts.getData().renderDistanceChunks,
                        v -> vanillaOpts.getData().renderDistanceChunks = v
                ),
                new SliderOption(
                        "celtium.options.chunk_update_threads.name",
                        "celtium.options.chunk_update_threads.tooltip",
                        ConfigTarget.CELTIUM,
                        RENDERER_UPDATE,
                        0, maxThreads, 1,
                        v -> v == 0 ? I18n.format("celtium.options.quality.default")
                                : I18n.format("celtium.options.chunk_update_threads.value", v),
                        () -> celtiumOpts.performance.chunkBuilderThreads,
                        v -> {
                            celtiumOpts.performance.chunkBuilderThreads = v;
                            EngineSettingsBridge.applyTerrain(celtiumOpts);
                        }
                ),
                new ToggleOption(
                        "celtium.options.greedy_meshing.name",
                        "celtium.options.greedy_meshing.tooltip",
                        ConfigTarget.CELTIUM,
                        RENDERER_RELOAD,
                        () -> celtiumOpts.terrain.greedyMeshing,
                        v -> {
                            celtiumOpts.terrain.greedyMeshing = v;
                            EngineSettingsBridge.applyTerrain(celtiumOpts);
                        }
                ),
                new CycleOption<>(
                        "celtium.options.leaf_culling_mode.name",
                        "celtium.options.leaf_culling_mode.tooltip",
                        ConfigTarget.CELTIUM,
                        RENDERER_RELOAD,
                        Arrays.asList(CeltiumConfig.LeafCullingMode.values()),
                        m -> I18n.format(m.translationKey()),
                        () -> celtiumOpts.quality.leafCullingMode,
                        v -> {
                            celtiumOpts.quality.leafCullingMode = v;
                            EngineSettingsBridge.applyTerrain(celtiumOpts);
                        }
                )
        ));

        OptionGroup rendering = new OptionGroup("celtium.options.groups.rendering", List.of(
                new CycleOption<>(
                        "options.graphics",
                        "celtium.options.graphics_quality.tooltip",
                        ConfigTarget.VANILLA,
                        RENDERER_RELOAD,
                        List.of(false, true),
                        v -> I18n.format(v ? "celtium.options.graphics.fancy" : "celtium.options.graphics.fast"),
                        () -> vanillaOpts.getData().fancyGraphics,
                        v -> vanillaOpts.getData().fancyGraphics = v
                ),
                new ToggleOption(
                        "celtium.options.animate_only_visible_textures.name",
                        "celtium.options.animate_only_visible_textures.tooltip",
                        ConfigTarget.CELTIUM,
                        RENDERER_UPDATE,
                        () -> celtiumOpts.performance.animateOnlyVisibleTextures,
                        v -> celtiumOpts.performance.animateOnlyVisibleTextures = v
                )
        ));

        return new OptionPage("terrain", "celtium.options.pages.terrain", List.of(mesh, rendering));
    }

    // ---- Lighting --------------------------------------------------------------------------------

    private static OptionPage lighting(CeltiumConfig celtiumOpts, MinecraftOptionsStorage vanillaOpts) {
        OptionGroup lighting = new OptionGroup("celtium.options.groups.lighting", List.of(
                new CycleOption<>(
                        "options.ao",
                        "celtium.options.smooth_lighting.tooltip",
                        ConfigTarget.VANILLA,
                        RENDERER_RELOAD,
                        List.of(0, 1, 2),
                        v -> switch (v) {
                            case 1 -> I18n.format("options.ao.min");
                            case 2 -> I18n.format("options.ao.max");
                            default -> I18n.format("options.ao.off");
                        },
                        () -> vanillaOpts.getData().ambientOcclusion,
                        v -> vanillaOpts.getData().ambientOcclusion = v
                ),
                new ToggleOption(
                        "celtium.options.dynamic_lights.name",
                        "celtium.options.dynamic_lights.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.lighting.enableDynamicLights,
                        v -> celtiumOpts.lighting.enableDynamicLights = v
                ),
                new ToggleOption(
                        "options.entityShadows",
                        "celtium.options.entity_shadows.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        () -> vanillaOpts.getData().entityShadows,
                        v -> vanillaOpts.getData().entityShadows = v
                )
        ));

        return new OptionPage("lighting", "celtium.options.pages.lighting", List.of(lighting));
    }

    // ---- Quality ---------------------------------------------------------------------------------

    private static OptionPage quality(CeltiumConfig celtiumOpts, MinecraftOptionsStorage vanillaOpts) {
        OptionGroup details = new OptionGroup("celtium.options.groups.details", List.of(
                new CycleOption<>(
                        "options.renderClouds",
                        "celtium.options.clouds_quality.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        List.of(0, 1, 2),
                        v -> switch (v) {
                            case 1 -> I18n.format("options.clouds.fast");
                            case 2 -> I18n.format("options.clouds.fancy");
                            default -> I18n.format("options.off");
                        },
                        () -> vanillaOpts.getData().clouds,
                        v -> vanillaOpts.getData().clouds = v
                ),
                new CycleOption<>(
                        "soundCategory.weather",
                        "celtium.options.weather_quality.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        Arrays.asList(CeltiumConfig.GraphicsQuality.values()),
                        q -> I18n.format(q.translationKey()),
                        () -> celtiumOpts.quality.weatherQuality,
                        v -> celtiumOpts.quality.weatherQuality = v
                ),
                new CycleOption<>(
                        "celtium.options.leaves_quality.name",
                        "celtium.options.leaves_quality.tooltip",
                        ConfigTarget.CELTIUM,
                        RENDERER_RELOAD,
                        Arrays.asList(CeltiumConfig.GraphicsQuality.values()),
                        q -> I18n.format(q.translationKey()),
                        () -> celtiumOpts.quality.leavesQuality,
                        v -> celtiumOpts.quality.leavesQuality = v
                ),
                new CycleOption<>(
                        "options.particles",
                        "celtium.options.particle_quality.tooltip",
                        ConfigTarget.VANILLA,
                        NONE,
                        List.of(0, 1, 2),
                        v -> switch (v) {
                            case 1 -> I18n.format("options.particles.decreased");
                            case 2 -> I18n.format("options.particles.minimal");
                            default -> I18n.format("options.particles.all");
                        },
                        () -> vanillaOpts.getData().particleSetting,
                        v -> vanillaOpts.getData().particleSetting = v
                ),
                new ToggleOption(
                        "celtium.options.vignette.name",
                        "celtium.options.vignette.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.quality.enableVignette,
                        v -> celtiumOpts.quality.enableVignette = v
                )
        ));

        OptionGroup mipmaps = new OptionGroup("celtium.options.groups.mipmaps", List.of(
                new CycleOption<>(
                        "options.mipmapLevels",
                        "celtium.options.mipmap_levels.tooltip",
                        ConfigTarget.VANILLA,
                        ASSET_RELOAD,
                        List.of(0, 1, 2, 3, 4),
                        v -> v == 0 ? I18n.format("options.off") : v + "x",
                        () -> vanillaOpts.getData().mipmapLevels,
                        v -> vanillaOpts.getData().mipmapLevels = v
                )
        ));

        return new OptionPage("quality", "celtium.options.pages.quality", List.of(details, mipmaps));
    }

    // ---- Shader packs ----------------------------------------------------------------------------

    private static OptionPage shaders() {
        return new OptionPage(
                "shaders",
                "celtium.options.pages.shaders",
                Collections.emptyList(),
                OptionPage.Kind.SHADER_PACKS
        );
    }

    // ---- Frame pacing ----------------------------------------------------------------------------

    private static OptionPage pacing(CeltiumConfig celtiumOpts) {
        ToggleOption idleCap = new ToggleOption(
                "celtium.options.idle_frame_cap.name",
                "celtium.options.idle_frame_cap.tooltip",
                ConfigTarget.CELTIUM,
                NONE,
                () -> celtiumOpts.performance.useIdleFrameCap,
                v -> celtiumOpts.performance.useIdleFrameCap = v
        );

        OptionGroup pacingGroup = new OptionGroup("celtium.options.groups.frame_pacing", List.of(
                new ToggleOption(
                        "celtium.options.pace_to_refresh.name",
                        "celtium.options.pace_to_refresh.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.performance.paceToRefresh,
                        v -> {
                            celtiumOpts.performance.paceToRefresh = v;
                            EngineSettingsBridge.applyPacing(celtiumOpts);
                        }
                ),
                idleCap,
                new SliderOption(
                        "celtium.options.unfocused_frame_limit.name",
                        "celtium.options.unfocused_frame_limit.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        10, 260, 10,
                        CeltiumVideoSettingsPages::formatFpsLimit,
                        () -> celtiumOpts.performance.unfocusedFrameLimit,
                        v -> celtiumOpts.performance.unfocusedFrameLimit = v
                ),
                new SliderOption(
                        "celtium.options.idle_frame_limit.name",
                        "celtium.options.idle_frame_limit.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        10, 260, 10,
                        CeltiumVideoSettingsPages::formatFpsLimit,
                        () -> celtiumOpts.performance.idleFrameLimit,
                        v -> celtiumOpts.performance.idleFrameLimit = v
                ),
                new SliderOption(
                        "celtium.options.idle_delay_seconds.name",
                        "celtium.options.idle_delay_seconds.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        30, 1800, 30,
                        v -> I18n.format("celtium.options.idle_delay_seconds.value", v),
                        () -> celtiumOpts.performance.idleDelaySeconds,
                        v -> celtiumOpts.performance.idleDelaySeconds = v
                )
        ));
        // The cap's three dials only mean anything while the cap itself is on.
        List<OptionEntry<?>> entries = pacingGroup.getOptions();
        for (int i = 2; i < entries.size(); i++) {
            entries.get(i).enabledWhen(() -> Boolean.TRUE.equals(idleCap.getValue()));
        }

        return new OptionPage("pacing", "celtium.options.pages.pacing", List.of(pacingGroup));
    }

    // ---- Advanced --------------------------------------------------------------------------------

    private static OptionPage advanced(CeltiumConfig celtiumOpts) {
        OptionGroup memory = new OptionGroup("celtium.options.groups.memory_transfer", List.of(
                new CycleOption<>(
                        "celtium.options.upload_budget.name",
                        "celtium.options.upload_budget.tooltip",
                        ConfigTarget.CELTIUM,
                        RESTART,
                        Arrays.asList(CeltiumConfig.UploadBudget.values()),
                        b -> I18n.format(b.translationKey()),
                        () -> celtiumOpts.advanced.uploadBudget,
                        v -> {
                            celtiumOpts.advanced.uploadBudget = v;
                            EngineSettingsBridge.applyUploadBudget(celtiumOpts);
                        }
                ),
                new SliderOption(
                        "celtium.options.records_ring_slot.name",
                        "celtium.options.records_ring_slot.tooltip",
                        ConfigTarget.CELTIUM,
                        RESTART,
                        1, 8, 1,
                        v -> I18n.format("celtium.options.records_ring_slot.value", v),
                        () -> celtiumOpts.advanced.recordsRingSlotMiB,
                        v -> {
                            celtiumOpts.advanced.recordsRingSlotMiB = v;
                            EngineSettingsBridge.applyRecordsRing(celtiumOpts);
                        }
                )
        ));

        return new OptionPage("advanced", "celtium.options.pages.advanced", List.of(memory));
    }

    // ---- Diagnostics -----------------------------------------------------------------------------

    private static OptionPage diagnostics(CeltiumConfig celtiumOpts) {
        OptionGroup overlay = new OptionGroup("celtium.options.groups.debug_overlay", List.of(
                new ToggleOption(
                        "celtium.options.debug_f3_panel.name",
                        "celtium.options.debug_f3_panel.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.showF3Panel,
                        v -> {
                            celtiumOpts.debug.showF3Panel = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                ),
                new ToggleOption(
                        "celtium.options.debug_f3_full_summary.name",
                        "celtium.options.debug_f3_full_summary.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.f3FullSummary,
                        v -> {
                            celtiumOpts.debug.f3FullSummary = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                ),
                new SliderOption(
                        "celtium.options.debug_f3_refresh.name",
                        "celtium.options.debug_f3_refresh.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        1, 120, 1,
                        v -> I18n.format("celtium.options.debug_f3_refresh.value", v),
                        () -> celtiumOpts.debug.f3SectionRefreshFrames,
                        v -> {
                            celtiumOpts.debug.f3SectionRefreshFrames = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                )
        ));

        OptionGroup logs = new OptionGroup("celtium.options.groups.debug_logs", List.of(
                new ToggleOption(
                        "celtium.options.debug_periodic_logs.name",
                        "celtium.options.debug_periodic_logs.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.periodicLogs,
                        v -> {
                            celtiumOpts.debug.periodicLogs = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                ),
                new ToggleOption(
                        "celtium.options.debug_diagnostics.name",
                        "celtium.options.debug_diagnostics.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.diagnostics,
                        v -> {
                            celtiumOpts.debug.diagnostics = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                ),
                new SliderOption(
                        "celtium.options.debug_log_limit.name",
                        "celtium.options.debug_log_limit.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        0, 256, 1,
                        v -> v == 0 ? I18n.format("options.off") : Integer.toString(v),
                        () -> celtiumOpts.debug.logLinesPerTag,
                        v -> {
                            celtiumOpts.debug.logLinesPerTag = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                )
        ));

        OptionGroup instruments = new OptionGroup("celtium.options.groups.debug_instruments", List.of(
                new ToggleOption(
                        "celtium.options.debug_pass_split.name",
                        "celtium.options.debug_pass_split.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.passSplit,
                        v -> {
                            celtiumOpts.debug.passSplit = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                ),
                new ToggleOption(
                        "celtium.options.debug_tick_percentiles.name",
                        "celtium.options.debug_tick_percentiles.tooltip",
                        ConfigTarget.CELTIUM,
                        NONE,
                        () -> celtiumOpts.debug.tickPercentiles,
                        v -> {
                            celtiumOpts.debug.tickPercentiles = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                )
        ));

        OptionGroup validation = new OptionGroup("celtium.options.groups.debug_validation", List.of(
                new ToggleOption(
                        "celtium.options.debug_validation_layers.name",
                        "celtium.options.debug_validation_layers.tooltip",
                        ConfigTarget.CELTIUM,
                        RESTART,
                        () -> celtiumOpts.debug.validationLayers,
                        v -> {
                            celtiumOpts.debug.validationLayers = v;
                            EngineSettingsBridge.applyDebug(celtiumOpts);
                        }
                )
        ));

        return new OptionPage("diagnostics", "celtium.options.pages.diagnostics",
                List.of(overlay, logs, instruments, validation));
    }

    private static String formatBrightness(int v) {
        if (v == 0) {
            return I18n.format("options.gamma.min");
        } else if (v == 100) {
            return I18n.format("options.gamma.max");
        } else {
            return v + "%";
        }
    }

    private static String formatFpsLimit(int v) {
        return v >= 260 ? I18n.format("options.framerateLimit.max") : v + " FPS";
    }
}
