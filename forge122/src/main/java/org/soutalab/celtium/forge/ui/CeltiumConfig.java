package org.soutalab.celtium.forge.ui;

import com.google.gson.FieldNamingPolicy;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonSyntaxException;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.Reader;
import java.lang.reflect.Modifier;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.nio.file.StandardCopyOption;

/**
 * Celtium's native client configuration, stored at {@code config/celtium-options.json}.
 *
 * <p>Clean v0.4.0 schema: does not read any legacy options file, carries no donation
 * notification flags, and omits retired Celeritas terrain/raster legacy fields. Writes are
 * atomic (temp file + rename) and loads are defensive against missing, empty, malformed, or
 * partially-null JSON files.
 */
public class CeltiumConfig {
    private static final Logger LOGGER = LogManager.getLogger("Celtium");

    public static final String DEFAULT_FILE_NAME = "celtium-options.json";

    public QualitySettings quality = new QualitySettings();
    public PerformanceSettings performance = new PerformanceSettings();
    public LightingSettings lighting = new LightingSettings();
    public AdvancedSettings advanced = new AdvancedSettings();
    public ShaderSettings shaders = new ShaderSettings();
    public PresentationSettings presentation = new PresentationSettings();
    public TerrainSettings terrain = new TerrainSettings();
    public DebugSettings debug = new DebugSettings();

    private transient boolean readOnly;
    private transient Path configPath;

    public static class QualitySettings {
        public GraphicsQuality weatherQuality = GraphicsQuality.DEFAULT;

        /**
         * Consumed in RenderGlobalMixin at the end of {@code loadRenderers}: substitutes
         * {@code leavesQuality.isFancy(vanillaMode)} into {@code BlockLeaves.setGraphicsLevel}.
         */
        public GraphicsQuality leavesQuality = GraphicsQuality.DEFAULT;

        /**
         * Celtium's native leaf culling (III-1). Default is SOLID; NONE disables leaf culling.
         */
        public LeafCullingMode leafCullingMode = LeafCullingMode.SOLID;

        public boolean enableVignette = true;
    }

    public static class PerformanceSettings {
        /**
         * Worker threads for terrain mesh building: 0 = automatic (cores - 2, at least 2).
         * Consumed by CeltiumTerrainDriver when it creates its TerrainBuildScheduler.
         */
        public int chunkBuilderThreads = 0;
        public boolean animateOnlyVisibleTextures = true;

        /**
         * Pace CPU frame submission to the display refresh while presenting FIFO.
         * Consumed by CeltiumFramePacing through EngineSettingsBridge.
         */
        public boolean paceToRefresh = true;

        // Idle/unfocused frame cap (default OFF so headless validation/KPI legs are not silently capped).
        public boolean useIdleFrameCap = false;
        public int unfocusedFrameLimit = 30;
        public int idleFrameLimit = 30;
        public int idleDelaySeconds = 300;
    }

    public static class LightingSettings {
        /**
         * Native GPU Dynamic Lights toggle (v0.4.0 default ON). Can still be overridden for A/B
         * fixture legs via {@code -Dceltium.dynamicLights=true|false}.
         */
        public boolean enableDynamicLights = true;
    }

    public static class AdvancedSettings {
        /**
         * Per-frame mesh/texture upload byte budget. AUTO keeps the engine's device-class
         * defaults; UNLIMITED removes the cap. Consumed by VulkanContext when its upload
         * budget ledger is created (engine start), through EngineSettingsBridge.
         */
        public UploadBudget uploadBudget = UploadBudget.AUTO;

        /**
         * Size of one Lane 2 records-ring slot region, in MiB (1..8). Consumed by
         * RecordsRing when a ring is created, through EngineSettingsBridge.
         */
        public int recordsRingSlotMiB = 4;
    }

    public static class PresentationSettings {
        /**
         * How finished frames are handed to the display: VSYNC queues them at the refresh
         * rate (Vulkan FIFO), LOW_LATENCY presents the newest frame without the queue
         * (Mailbox), UNSYNCED presents immediately and may tear (Immediate). Consumed by
         * VulkanSwapchain's present-mode request, through EngineSettingsBridge; the vanilla
         * enableVsync flag is kept as its mapping (on only for VSYNC).
         */
        public PresentMode presentMode = PresentMode.VSYNC;

        /**
         * Preferred number of swapchain images (2..4). Consumed by VulkanSwapchain when
         * the swapchain is created, through EngineSettingsBridge.
         */
        public int swapchainImages = 3;
    }

    public static class TerrainSettings {
        /**
         * Greedy meshing: merge coplanar same-material faces into larger quads while
         * building terrain. Consumed by CeltiumTerrainDriver's MesherOptions, through
         * EngineSettingsBridge; the -Dceltium.terrain.greedy=false leg arm still wins.
         */
        public boolean greedyMeshing = true;
    }

    /**
     * The diagnostics section: switches and dials for the engine's own instruments.
     * Every field is pushed through EngineSettingsBridge into the seat that reads it;
     * the matching -D properties and harness keys remain the launch-time seats and win
     * again when nothing is pushed.
     */
    public static class DebugSettings {
        /** Show Facet's panel in the F3 overlay. Consumed by CeltiumF3Overlay. */
        public boolean showF3Panel = true;

        /** Show the F3 panel's full counter set instead of the curated lines. CeltiumF3Overlay. */
        public boolean f3FullSummary = false;

        /** F3 frames a built panel section is shown for before it is rebuilt. CeltiumF3Overlay. */
        public int f3SectionRefreshFrames = 20;

        /** Repeating periodic diagnostic lines (celtium.debug.periodicLogs). PeriodicLog. */
        public boolean periodicLogs = false;

        /** Repeating renderer diagnostic lines (celtium.vulkan.diagnostics). VulkanDiagnostics. */
        public boolean diagnostics = false;

        /** Frame pass-split timing report (harness passSplit). FramePassTimings. */
        public boolean passSplit = false;

        /** Tick percentile report (harness tickPercentiles). FramePassTimings. */
        public boolean tickPercentiles = false;

        /** Log lines admitted per [Celtium] tag before the limiter cuts a tag. CeltiumLogLimiter. */
        public int logLinesPerTag = 16;

        /** Khronos Vulkan validation layer at instance creation (next start). VulkanContext. */
        public boolean validationLayers = false;
    }

    public static class ShaderSettings {
        /**
         * The selected shader pack: a pack name from the shaderpacks directory (the folder
         * holding its {@code shaders/} directory), or empty for packs off. Consumed by the
         * pack runtime at world load; edited through the shader pack screen.
         */
        public String shaderPack = "";

        /** The user's option-menu choices for the selected pack, as compile overrides. */
        public java.util.Map<String, String> shaderPackOptionOverrides = new java.util.LinkedHashMap<>();
    }

    public enum GraphicsQuality {
        DEFAULT("celtium.options.quality.default"),
        FANCY("options.clouds.fancy"),
        FAST("options.clouds.fast");

        private final String translationKey;

        GraphicsQuality(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return this.translationKey;
        }

        public boolean isFancy(boolean fancyGraphics) {
            return (this == FANCY) || (this == DEFAULT && fancyGraphics);
        }
    }

    /**
     * Native leaf-culling modes: NONE turns both mechanisms off; HOLLOW culls leaf faces facing
     * two or more consecutive leaves; SOLID_AGGRESSIVE renders a leaf as opaque when blocked on
     * all four horizontal sides; SOLID requires all six sides to be blocked.
     */
    public enum LeafCullingMode {
        NONE("celtium.options.leaf_culling_mode.none"),
        HOLLOW("celtium.options.leaf_culling_mode.hollow"),
        SOLID_AGGRESSIVE("celtium.options.leaf_culling_mode.solid_aggressive"),
        SOLID("celtium.options.leaf_culling_mode.solid");

        private final String translationKey;

        LeafCullingMode(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return this.translationKey;
        }
    }

    /** How finished frames are handed to the display; see {@link PresentationSettings}. */
    public enum PresentMode {
        VSYNC("celtium.options.present_mode.vsync"),
        LOW_LATENCY("celtium.options.present_mode.low_latency"),
        UNSYNCED("celtium.options.present_mode.unsynced");

        private final String translationKey;

        PresentMode(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return this.translationKey;
        }
    }

    /** Per-frame upload byte budget presets; see {@link AdvancedSettings}. */
    public enum UploadBudget {
        AUTO("celtium.options.upload_budget.auto"),
        MIB_4("celtium.options.upload_budget.mib_4"),
        MIB_8("celtium.options.upload_budget.mib_8"),
        MIB_16("celtium.options.upload_budget.mib_16"),
        MIB_32("celtium.options.upload_budget.mib_32"),
        UNLIMITED("celtium.options.upload_budget.unlimited");

        private final String translationKey;

        UploadBudget(String translationKey) {
            this.translationKey = translationKey;
        }

        public String translationKey() {
            return this.translationKey;
        }

        /** The override in bytes: null for AUTO (engine default), 0 for UNLIMITED. */
        public Long overrideBytes() {
            return switch (this) {
                case AUTO -> null;
                case MIB_4 -> 4L << 20;
                case MIB_8 -> 8L << 20;
                case MIB_16 -> 16L << 20;
                case MIB_32 -> 32L << 20;
                case UNLIMITED -> 0L;
            };
        }
    }

    private static final Gson GSON = new GsonBuilder()
            .setFieldNamingPolicy(FieldNamingPolicy.LOWER_CASE_WITH_UNDERSCORES)
            .setPrettyPrinting()
            .excludeFieldsWithModifiers(Modifier.PRIVATE | Modifier.TRANSIENT | Modifier.STATIC)
            .create();

    public static CeltiumConfig defaults() {
        CeltiumConfig config = new CeltiumConfig();
        config.configPath = getConfigPath(DEFAULT_FILE_NAME);
        return config;
    }

    /**
     * Whether a parsed config has every section present so callers never observe a null section.
     */
    static boolean isUsable(CeltiumConfig config) {
        return config != null
                && config.quality != null
                && config.performance != null
                && config.lighting != null
                && config.advanced != null
                && config.shaders != null
                && config.presentation != null
                && config.terrain != null
                && config.debug != null;
    }

    /**
     * Replaces any null enum fields (e.g. from an unknown enum token in JSON) and clamps numeric
     * fields into their valid bounds.
     */
    static void sanitizeValues(CeltiumConfig config) {
        if (config.quality.weatherQuality == null) {
            config.quality.weatherQuality = GraphicsQuality.DEFAULT;
        }
        if (config.quality.leavesQuality == null) {
            config.quality.leavesQuality = GraphicsQuality.DEFAULT;
        }
        if (config.quality.leafCullingMode == null) {
            config.quality.leafCullingMode = LeafCullingMode.SOLID;
        }
        config.performance.chunkBuilderThreads = Math.max(0, config.performance.chunkBuilderThreads);
        config.performance.unfocusedFrameLimit = clamp(config.performance.unfocusedFrameLimit, 10, 260);
        config.performance.idleFrameLimit = clamp(config.performance.idleFrameLimit, 10, 260);
        config.performance.idleDelaySeconds = clamp(config.performance.idleDelaySeconds, 30, 1800);
        if (config.presentation.presentMode == null) {
            config.presentation.presentMode = PresentMode.VSYNC;
        }
        config.presentation.swapchainImages = clamp(config.presentation.swapchainImages, 2, 4);
        if (config.advanced.uploadBudget == null) {
            config.advanced.uploadBudget = UploadBudget.AUTO;
        }
        config.advanced.recordsRingSlotMiB = clamp(config.advanced.recordsRingSlotMiB, 1, 8);
        config.debug.f3SectionRefreshFrames = clamp(config.debug.f3SectionRefreshFrames, 1, 600);
        config.debug.logLinesPerTag = clamp(config.debug.logLinesPerTag, 0, 1024);
        if (config.shaders.shaderPack == null) {
            config.shaders.shaderPack = "";
        }
        if (config.shaders.shaderPackOptionOverrides == null) {
            config.shaders.shaderPackOptionOverrides = new java.util.LinkedHashMap<>();
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    public static CeltiumConfig load() {
        return load(getConfigPath(DEFAULT_FILE_NAME));
    }

    public static CeltiumConfig load(String fileName) {
        return load(getConfigPath(fileName));
    }

    public static CeltiumConfig load(Path path) {
        CeltiumConfig config;
        boolean resaveConfig = true;

        if (Files.exists(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                config = GSON.fromJson(reader, CeltiumConfig.class);
            } catch (IOException e) {
                throw new RuntimeException("Could not read Celtium config: " + path, e);
            } catch (JsonSyntaxException e) {
                LOGGER.error("Could not parse Celtium config at {}, falling back to defaults without overwriting file", path, e);
                config = new CeltiumConfig();
                resaveConfig = false;
            }
        } else {
            config = new CeltiumConfig();
        }

        if (!isUsable(config)) {
            LOGGER.error("Celtium config at {} was empty or missing required sections, falling back to defaults without overwriting file", path);
            config = new CeltiumConfig();
            resaveConfig = false;
        }

        config.configPath = path;
        sanitizeValues(config);

        if (resaveConfig) {
            try {
                writeToDisk(config);
            } catch (IOException e) {
                throw new RuntimeException("Could not write Celtium config: " + path, e);
            }
        }

        return config;
    }

    private static Path getConfigPath(String name) {
        return Paths.get("config", name);
    }

    public void save() {
        try {
            writeToDisk(this);
        } catch (IOException e) {
            throw new RuntimeException("Couldn't save Celtium configuration changes", e);
        }
        LOGGER.info("Flushed changes to Celtium configuration");
    }

    public static void writeToDisk(CeltiumConfig config) throws IOException {
        if (config.isReadOnly()) {
            throw new IllegalStateException("Config file is read-only");
        }
        Path target = config.configPath != null ? config.configPath : getConfigPath(DEFAULT_FILE_NAME);
        Path dir = target.getParent();
        if (dir != null) {
            if (!Files.exists(dir)) {
                Files.createDirectories(dir);
            } else if (!Files.isDirectory(dir)) {
                throw new IOException("Not a directory: " + dir);
            }
        }

        Path tempPath = target.resolveSibling(target.getFileName() + ".tmp");
        Files.writeString(tempPath, GSON.toJson(config), StandardCharsets.UTF_8);

        try {
            Files.move(tempPath, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tempPath, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    public boolean isReadOnly() {
        return this.readOnly;
    }

    public void setReadOnly() {
        this.readOnly = true;
    }

    public Path getConfigPath() {
        return this.configPath;
    }

    public String getFileName() {
        return this.configPath != null ? this.configPath.getFileName().toString() : DEFAULT_FILE_NAME;
    }
}
