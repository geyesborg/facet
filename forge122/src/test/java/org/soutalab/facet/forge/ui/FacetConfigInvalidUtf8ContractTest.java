package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A facet-options.json that is not valid UTF-8 (saved in a legacy
 * Windows encoding, with a non-ASCII pack or font name) is unusable
 * content like malformed JSON: it is quarantined byte-for-byte and a
 * fresh writable config takes its place. It used to escape load() as a
 * RuntimeException wrapping MalformedInputException and crash the
 * launch instead.
 */
class FacetConfigInvalidUtf8ContractTest {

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
    void invalidUtf8IsQuarantinedAndDefaultsLoad(@TempDir Path dir) throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        // "caf\xE9" in a legacy encoding: the lone 0xE9 is not valid UTF-8.
        byte[] broken = "{\"shaders\":{\"shader_pack\":\"caf\u00E9\"}}"
                .getBytes(StandardCharsets.ISO_8859_1);
        Files.write(path, broken);

        FacetConfig loaded = FacetConfig.load(path);

        List<Path> quarantined = quarantineFiles(dir);
        assertEquals(1, quarantined.size());
        assertArrayEquals(broken, Files.readAllBytes(quarantined.get(0)),
                "quarantined content is byte-identical to the broken original");
        assertEquals("", loaded.shaders.shaderPack);
        assertFalse(loaded.isReadOnly());

        // The fresh config at the original path is a normal writable config.
        loaded.quality.enableVignette = false;
        loaded.save();
        assertFalse(FacetConfig.load(path).quality.enableVignette);
        assertEquals(1, quarantineFiles(dir).size(), "a healthy load adds no quarantine file");
    }

    @Test
    void validUtf8NonAsciiIsUnchanged(@TempDir Path dir) throws Exception {
        Path path = dir.resolve(FacetConfig.DEFAULT_FILE_NAME);
        Files.writeString(path, "{\"shaders\":{\"shader_pack\":\"caf\u00E9\"}}",
                StandardCharsets.UTF_8);

        FacetConfig loaded = FacetConfig.load(path);

        assertEquals("caf\u00E9", loaded.shaders.shaderPack);
        assertTrue(quarantineFiles(dir).isEmpty());
    }
}
