package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code Properties.load} throws {@link IllegalArgumentException}, not {@link IOException}, for a
 * malformed unicode escape. Every other properties file in the pack guards it and keeps the
 * entries read before the bad line; {@link LanguageMap} caught only {@code IOException}, so one
 * bad line in {@code lang/*.lang} escaped the constructor and aborted the whole pack load.
 */
class LanguageMapMalformedEscapeContractTest {

    @Test
    void aMalformedEscapeKeepsTheEntriesBeforeIt(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BAD=bad\\u12xz\noption.AFTER=After\n",
                StandardCharsets.UTF_8);

        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("Shadows"), map.translate("en_us", "option.SHADOWS"));
    }

    @Test
    void aCleanFileIsUnchanged(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\n", StandardCharsets.UTF_8);

        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("Shadows"), map.translate("en_us", "option.SHADOWS"));
        assertEquals(Optional.of("Bloom"), map.translate("en_us", "option.BLOOM"));
    }
}
