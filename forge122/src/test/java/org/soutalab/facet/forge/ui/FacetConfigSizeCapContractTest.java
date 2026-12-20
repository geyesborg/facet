package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Both readers of facet-options.json agree on a 4 MiB cap: the early GPU
 * preference reader already refuses a larger file, and the main reader must
 * degrade the same way instead of reading (and twice parsing) an unbounded
 * file into an OutOfMemoryError that escapes the quarantine/refresh catches.
 * Over-cap at load is unusable content (quarantine + defaults, original
 * preserved); over-cap on the elements refresh keeps the live values.
 */
class FacetConfigSizeCapContractTest {

    /** Valid JSON padded with trailing whitespace to exactly {@code bytes}. */
    private static String paddedConfig(long bytes) {
        String json = "{\"quality\": {\"enable_vignette\": false}}";
        return json + " ".repeat((int) (bytes - json.length()));
    }

    private static List<Path> quarantineFiles(Path dir) throws IOException {
        try (Stream<Path> entries = Files.list(dir)) {
            return entries
                    .filter(p -> p.getFileName().toString()
                            .startsWith(FacetConfig.DEFAULT_FILE_NAME + ".broken."))
                    .sorted()
                    .toList();
        }
    }

    @Test
    void overCapFileIsQuarantinedAndDefaultsLoad(@TempDir Path dir) throws IOException {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        String oversized = paddedConfig(FacetConfig.MAX_CONFIG_FILE_BYTES + 1);
        Files.writeString(path, oversized, StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertTrue(loaded.quality.enableVignette,
                "defaults load; the oversized file was never parsed");
        assertFalse(loaded.isReadOnly(), "the quarantine freed the path, so the session is writable");
        List<Path> quarantined = quarantineFiles(dir);
        assertEquals(1, quarantined.size());
        assertEquals(oversized, Files.readString(quarantined.get(0), StandardCharsets.UTF_8),
                "the original is preserved byte-for-byte in quarantine");
        assertTrue(Files.size(path) < FacetConfig.MAX_CONFIG_FILE_BYTES,
                "a fresh default config took the original's place");
    }

    @Test
    void fileAtTheCapStillLoads(@TempDir Path dir) throws IOException {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        Files.writeString(path, paddedConfig(FacetConfig.MAX_CONFIG_FILE_BYTES),
                StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertFalse(loaded.quality.enableVignette, "a file at the cap is read and parsed normally");
        assertEquals(0, quarantineFiles(dir).size(), "nothing is quarantined at the cap");
    }

    @Test
    void overCapRefreshKeepsCurrentElements(@TempDir Path dir) throws IOException {
        Path file = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        FacetConfig config = FacetConfig.load(file);
        config.elements.drawParticles = false;

        Files.writeString(file, paddedConfig(FacetConfig.MAX_CONFIG_FILE_BYTES + 1),
                StandardCharsets.UTF_8);
        Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis() + 5_000L));

        assertFalse(config.refreshElementsFromDisk(), "an over-cap edit is not re-read");
        assertFalse(config.elements.drawParticles, "the live values stay in force");
        assertFalse(config.refreshElementsFromDisk(),
                "the same over-cap file is not retried (or re-warned) on the next poll");
        assertFalse(config.elements.drawParticles);
    }
}
