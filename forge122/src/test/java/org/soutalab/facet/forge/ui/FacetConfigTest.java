package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Unit tests for {@link FacetConfig}: defaults, atomic round-trip, clean fresh creation
 * (no legacy options file import), defensive load on corrupt/null JSON, and value sanitization.
 */
class FacetConfigTest {

    @Test
    void defaultsMatchV040Spec() {
        FacetConfig config = new FacetConfig();

        assertEquals(FacetConfig.GraphicsQuality.DEFAULT, config.quality.weatherQuality);
        assertEquals(FacetConfig.GraphicsQuality.DEFAULT, config.quality.leavesQuality);
        assertEquals(FacetConfig.LeafCullingMode.SOLID, config.quality.leafCullingMode);
        assertTrue(config.quality.enableVignette);

        assertEquals(0, config.performance.chunkBuilderThreads);
        assertTrue(config.performance.animateOnlyVisibleTextures);
        assertTrue(config.performance.paceToRefresh);
        assertFalse(config.performance.useIdleFrameCap);
        assertEquals(30, config.performance.unfocusedFrameLimit);
        assertEquals(30, config.performance.idleFrameLimit);
        assertEquals(300, config.performance.idleDelaySeconds);

        assertTrue(config.lighting.enableDynamicLights, "Dynamic Lights defaults to ON in v0.4.0");

        assertEquals(FacetConfig.UploadBudget.AUTO, config.advanced.uploadBudget);
        assertEquals(4, config.advanced.recordsRingSlotMiB);

        assertEquals(FacetConfig.PresentMode.VSYNC, config.presentation.presentMode);
        assertEquals(3, config.presentation.swapchainImages);

        assertTrue(config.terrain.greedyMeshing);

        assertTrue(config.debug.showF3Panel);
        assertFalse(config.debug.f3FullSummary);
        assertEquals(20, config.debug.f3SectionRefreshFrames);
        assertFalse(config.debug.periodicLogs);
        assertFalse(config.debug.diagnostics);
        assertFalse(config.debug.passSplit);
        assertFalse(config.debug.tickPercentiles);
        assertEquals(16, config.debug.logLinesPerTag);
        assertFalse(config.debug.validationLayers);
    }

    @Test
    void roundTripPersistsAllSectionsAndOmitsRetiredFields(@TempDir Path tempDir) throws Exception {
        Path path = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig config = FacetConfig.load(path);

        config.quality.weatherQuality = FacetConfig.GraphicsQuality.FAST;
        config.quality.leavesQuality = FacetConfig.GraphicsQuality.FANCY;
        config.quality.leafCullingMode = FacetConfig.LeafCullingMode.HOLLOW;
        config.quality.enableVignette = false;

        config.performance.chunkBuilderThreads = 4;
        config.performance.animateOnlyVisibleTextures = false;
        config.performance.paceToRefresh = false;
        config.performance.useIdleFrameCap = true;
        config.performance.unfocusedFrameLimit = 20;
        config.performance.idleFrameLimit = 10;
        config.performance.idleDelaySeconds = 600;

        config.lighting.enableDynamicLights = false;
        config.advanced.uploadBudget = FacetConfig.UploadBudget.MIB_8;
        config.advanced.recordsRingSlotMiB = 7;
        config.presentation.presentMode = FacetConfig.PresentMode.LOW_LATENCY;
        config.presentation.swapchainImages = 2;
        config.terrain.greedyMeshing = false;
        config.debug.periodicLogs = true;
        config.debug.logLinesPerTag = 64;
        config.debug.validationLayers = true;

        config.save();

        String rawJson = Files.readString(path, StandardCharsets.UTF_8);
        assertFalse(rawJson.contains("notifications"), "notifications section must not exist");
        assertFalse(rawJson.contains("use_fast_block_renderer"), "retired legacy field must not exist");
        assertFalse(rawJson.contains("use_compact_vertex_format"), "retired legacy field must not exist");
        assertFalse(rawJson.contains("use_raster_occlusion_culling"), "retired legacy field must not exist");
        assertFalse(rawJson.contains("chunk_fade_in_duration"), "retired legacy field must not exist");
        assertFalse(rawJson.contains("async_occlusion_mode"), "retired legacy field must not exist");
        assertFalse(rawJson.contains("use_quad_normals_for_shading"), "retired legacy field must not exist");
        // Fields retired by the video settings redesign (they had no engine consumer):
        // a saved file must not carry them any more.
        assertFalse(rawJson.contains("legacy_biome_blend_radius"), "retired field must not exist");
        assertFalse(rawJson.contains("always_defer_chunk_updates"), "retired field must not exist");
        assertFalse(rawJson.contains("use_entity_culling"), "retired field must not exist");
        assertFalse(rawJson.contains("use_fog_occlusion"), "retired field must not exist");
        assertFalse(rawJson.contains("use_block_face_culling"), "retired field must not exist");
        assertFalse(rawJson.contains("use_translucent_face_sorting"), "retired field must not exist");
        assertFalse(rawJson.contains("cpu_render_ahead_limit"), "retired field must not exist");

        FacetConfig reloaded = FacetConfig.load(path);
        assertEquals(FacetConfig.GraphicsQuality.FAST, reloaded.quality.weatherQuality);
        assertEquals(FacetConfig.GraphicsQuality.FANCY, reloaded.quality.leavesQuality);
        assertEquals(FacetConfig.LeafCullingMode.HOLLOW, reloaded.quality.leafCullingMode);
        assertFalse(reloaded.quality.enableVignette);

        assertEquals(4, reloaded.performance.chunkBuilderThreads);
        assertFalse(reloaded.performance.animateOnlyVisibleTextures);
        assertFalse(reloaded.performance.paceToRefresh);
        assertTrue(reloaded.performance.useIdleFrameCap);
        assertEquals(20, reloaded.performance.unfocusedFrameLimit);
        assertEquals(10, reloaded.performance.idleFrameLimit);
        assertEquals(600, reloaded.performance.idleDelaySeconds);

        assertFalse(reloaded.lighting.enableDynamicLights);
        assertEquals(FacetConfig.UploadBudget.MIB_8, reloaded.advanced.uploadBudget);
        assertEquals(7, reloaded.advanced.recordsRingSlotMiB);
        assertEquals(FacetConfig.PresentMode.LOW_LATENCY, reloaded.presentation.presentMode);
        assertEquals(2, reloaded.presentation.swapchainImages);
        assertFalse(reloaded.terrain.greedyMeshing);
        assertTrue(reloaded.debug.periodicLogs);
        assertEquals(64, reloaded.debug.logLinesPerTag);
        assertTrue(reloaded.debug.validationLayers);
    }

    @Test
    void freshLoadIgnoresSiblingLegacyOptionsJson(@TempDir Path tempDir) throws Exception {
        Path legacy = tempDir.resolve("legacy-options.json");
        Files.writeString(legacy, "{\"quality\":{\"enable_vignette\":false}}", StandardCharsets.UTF_8);

        Path fresh = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig loaded = FacetConfig.load(fresh);

        assertTrue(Files.exists(fresh), "fresh facet-options.json should be created");
        assertTrue(loaded.quality.enableVignette, "must not import the sibling legacy options file");
    }

    @Test
    void malformedJsonIsQuarantinedAndReplacedWithFreshDefaults(@TempDir Path tempDir) throws Exception {
        Path path = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        String broken = "{ not valid json";
        Files.writeString(path, broken, StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertTrue(FacetConfig.isUsable(loaded));
        assertTrue(loaded.lighting.enableDynamicLights);
        assertFalse(loaded.isReadOnly(), "a quarantined load returns to the normal writable state");

        // The broken original survives byte-for-byte under its quarantine name...
        assertQuarantinedWithContent(tempDir, FacetConfig.DEFAULT_FILE_NAME, broken);

        // ...and the config path itself now holds fresh defaults that load cleanly,
        // so a later unrelated save can never meet the broken content.
        FacetConfig reloaded = FacetConfig.load(path);
        assertTrue(FacetConfig.isUsable(reloaded));
        assertTrue(reloaded.lighting.enableDynamicLights);
    }

    @Test
    void emptyAndNullJsonAreQuarantinedAndReplacedWithFreshDefaults(@TempDir Path tempDir) throws Exception {
        Path emptyPath = tempDir.resolve("empty.json");
        Files.writeString(emptyPath, "", StandardCharsets.UTF_8);
        assertTrue(FacetConfig.isUsable(FacetConfig.load(emptyPath)));
        assertQuarantinedWithContent(tempDir, "empty.json", "");

        Path nullPath = tempDir.resolve("null.json");
        Files.writeString(nullPath, "null", StandardCharsets.UTF_8);
        assertTrue(FacetConfig.isUsable(FacetConfig.load(nullPath)));
        assertQuarantinedWithContent(tempDir, "null.json", "null");

        Path nullSectionPath = tempDir.resolve("null-section.json");
        String nullSection = "{\"quality\": null}";
        Files.writeString(nullSectionPath, nullSection, StandardCharsets.UTF_8);
        assertTrue(FacetConfig.isUsable(FacetConfig.load(nullSectionPath)));
        assertQuarantinedWithContent(tempDir, "null-section.json", nullSection);
    }

    private static void assertQuarantinedWithContent(Path dir, String fileName, String content)
            throws Exception {
        try (java.util.stream.Stream<Path> entries = Files.list(dir)) {
            java.util.List<Path> quarantined = entries
                    .filter(p -> p.getFileName().toString().startsWith(fileName + ".broken."))
                    .toList();
            assertEquals(1, quarantined.size(), "exactly one quarantine file for " + fileName);
            assertEquals(content, Files.readString(quarantined.get(0), StandardCharsets.UTF_8),
                    "quarantined file must hold the original bytes of " + fileName);
        }
        // The original path holds fresh defaults now, not the unusable content.
        assertTrue(FacetConfig.isUsable(FacetConfig.load(dir.resolve(fileName))));
    }

    @Test
    void partialJsonKeepsDefaultsAndSanitizesOutOfBoundsValues(@TempDir Path tempDir) throws Exception {
        Path path = tempDir.resolve("partial.json");
        Files.writeString(path,
                "{\"quality\":{\"leaf_culling_mode\":\"UNKNOWN_TOKEN\"},"
                        + "\"presentation\":{\"swapchain_images\":99},"
                        + "\"advanced\":{\"records_ring_slot_mi_b\":0},"
                        + "\"debug\":{\"log_lines_per_tag\":-3}}",
                StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertEquals(FacetConfig.LeafCullingMode.SOLID, loaded.quality.leafCullingMode);
        assertEquals(4, loaded.presentation.swapchainImages);
        assertEquals(1, loaded.advanced.recordsRingSlotMiB);
        assertEquals(0, loaded.debug.logLinesPerTag);
        assertTrue(loaded.lighting.enableDynamicLights);
    }

    @Test
    void retiredFieldsInAnOldFileAreReadAndDiscarded(@TempDir Path tempDir) throws Exception {
        // A config written before the redesign carries fields the schema no longer has.
        // Loading must succeed and simply not carry them (the schema has no compat layer).
        Path path = tempDir.resolve("old.json");
        Files.writeString(path,
                "{\"quality\":{\"legacy_biome_blend_radius\":7},"
                        + "\"performance\":{\"use_entity_culling\":false,\"always_defer_chunk_updates\":false},"
                        + "\"advanced\":{\"cpu_render_ahead_limit\":9}}",
                StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertTrue(FacetConfig.isUsable(loaded));
        assertEquals(FacetConfig.PresentMode.VSYNC, loaded.presentation.presentMode);
        String rewritten = Files.readString(path, StandardCharsets.UTF_8);
        assertFalse(rewritten.contains("legacy_biome_blend_radius"));
        assertFalse(rewritten.contains("cpu_render_ahead_limit"));
    }

    @Test
    void readOnlyConfigRejectsWrite(@TempDir Path tempDir) {
        Path path = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig config = FacetConfig.load(path);
        config.setReadOnly();

        assertThrows(IllegalStateException.class, () -> FacetConfig.writeToDisk(config));
    }
}
