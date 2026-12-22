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
 * A blank translation entry is an untranslated stub: it used to win over the
 * en_us fallback and blank the option label. Blank entries now fall through
 * like missing ones, in the requested language and in en_us itself.
 */
class LanguageMapBlankTranslationContractTest {

    @Test
    void blankEntryFallsBackToEnglish(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=\noption.BLOOM=Bluete\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("Shadows"), map.translate("de_de", "option.SHADOWS"));
        assertEquals(Optional.of("Bluete"), map.translate("de_de", "option.BLOOM"));
    }

    @Test
    void blankEnglishEntryLeavesTheRawLabel(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.empty(), map.translate("de_de", "option.SHADOWS"));
        assertEquals(Optional.empty(), map.translate("en_us", "option.SHADOWS"));
    }
}
