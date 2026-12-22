package org.soutalab.facet.forge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Hand-edited performance values are bounded when the config is loaded or sanitised:
 * {@code chunkBuilderThreads} to the slider's range (a value of 100000 used to size a
 * 100k-thread terrain pool), {@code hudCacheRefreshHz} to its documented 10..60, and a
 * null {@code hudCacheLiveExclusions} is restored like the other lists. Normal values
 * are unchanged.
 */
class FacetConfigPerformanceBoundsContractTest {

    private static final int MAX_THREADS = Math.max(2, Runtime.getRuntime().availableProcessors());

    @Test
    void outOfRangeValuesAreClamped() {
        FacetConfig config = new FacetConfig();
        config.performance.chunkBuilderThreads = 100000;
        config.performance.hudCacheRefreshHz = 9999;
        config.performance.hudCacheLiveExclusions = null;
        FacetConfig.sanitizeValues(config);

        assertEquals(MAX_THREADS, config.performance.chunkBuilderThreads);
        assertEquals(60, config.performance.hudCacheRefreshHz);
        assertNotNull(config.performance.hudCacheLiveExclusions);
        assertTrue(config.performance.hudCacheLiveExclusions.isEmpty());

        config.performance.chunkBuilderThreads = -5;
        config.performance.hudCacheRefreshHz = 1;
        FacetConfig.sanitizeValues(config);
        assertEquals(0, config.performance.chunkBuilderThreads);
        assertEquals(10, config.performance.hudCacheRefreshHz);
    }

    @Test
    void normalValuesAreUnchanged() {
        FacetConfig config = new FacetConfig();
        config.performance.chunkBuilderThreads = 2;
        config.performance.hudCacheRefreshHz = 30;
        config.performance.hudCacheLiveExclusions = new java.util.ArrayList<>(List.of("HOTBAR"));
        FacetConfig.sanitizeValues(config);

        assertEquals(2, config.performance.chunkBuilderThreads);
        assertEquals(30, config.performance.hudCacheRefreshHz);
        assertEquals(List.of("HOTBAR"), config.performance.hudCacheLiveExclusions);
        assertEquals(0, new FacetConfig().performance.chunkBuilderThreads, "0 = automatic stays the default");
        assertEquals(10, new FacetConfig().performance.hudCacheRefreshHz,
                "the periodic HUD cache refresh defaults to 10 Hz: vanilla changes invalidate "
                        + "through the fingerprint, so the refresh is only the mod-HUD safety net");
    }

    @Test
    void aHandEditedFileIsClampedThroughLoad(@TempDir Path tempDir) throws Exception {
        Path path = tempDir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig.load(path).save();
        String json = Files.readString(path, StandardCharsets.UTF_8)
                .replaceAll("\"chunk_builder_threads\"\\s*:\\s*-?\\d+", "\"chunk_builder_threads\": 100000")
                .replaceAll("\"hud_cache_refresh_hz\"\\s*:\\s*-?\\d+", "\"hud_cache_refresh_hz\": 9999")
                .replaceAll("\"hud_cache_live_exclusions\"\\s*:\\s*\\[[^\\]]*\\]", "\"hud_cache_live_exclusions\": null");
        assertTrue(json.contains("100000") && json.contains("9999") && json.contains("\"hud_cache_live_exclusions\": null"),
                "the file really carries the hand-edited values");
        Files.writeString(path, json, StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);
        assertEquals(MAX_THREADS, loaded.performance.chunkBuilderThreads);
        assertEquals(60, loaded.performance.hudCacheRefreshHz);
        assertNotNull(loaded.performance.hudCacheLiveExclusions);
    }
}
