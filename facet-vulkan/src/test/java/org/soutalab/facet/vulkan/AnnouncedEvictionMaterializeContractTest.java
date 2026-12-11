package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for item 14-kei (FTB custom-menu background missing, leg
 * q-facet-v040-1064): an unconsumed announcement can be the sole copy of a
 * texture's pixels, so the announced-image byte cap must consume the oldest
 * announcement into its mirror at eviction time instead of dropping it.
 * Dropping it left the menu's first draw with no source, sampling white.
 */
class AnnouncedEvictionMaterializeContractTest {

    @Test
    void evictionConsumesOldestAnnouncementIntoItsMirror() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/VulkanTextureRegistry.java"),
                StandardCharsets.UTF_8);
        int evict = source.indexOf("java.awt.image.BufferedImage evicted = this.announcedImages.remove(oldestId);");
        assertTrue(evict > 0, "putAnnouncedImage must evict the oldest announcement under the byte cap");
        int materialize = source.indexOf("this.fromImage(oldestId, evicted, true)", evict);
        assertTrue(materialize > evict,
                "the evicted announcement must be consumed into its mirror, not dropped");
        int consumed = source.indexOf("setConsumedGeneration(oldestId, generation)", materialize);
        assertTrue(consumed > materialize,
                "the materialized generation must be marked consumed so the first draw is a plain hit");
        assertTrue(source.contains("this.evictedAnnouncedMaterialized++;"),
                "materialized evictions must be counted for the diagnostics line");
    }

    @Test
    void diagnosticsExposeMaterializedEvictions() throws Exception {
        String source = Files.readString(
                Path.of("src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java"),
                StandardCharsets.UTF_8);
        assertTrue(source.contains("announcedEvictedMaterialized="),
                "the summary line must separate materialized evictions from dropped ones");
    }
}
