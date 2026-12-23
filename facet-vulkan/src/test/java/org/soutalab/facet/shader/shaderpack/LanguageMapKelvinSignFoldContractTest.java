package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * A Kelvin-sign (U+212A) spelling of a language code is a different
 * code: it must not fold onto {@code uk_ua} the way
 * {@code String.toLowerCase} folded U+212A to ASCII {@code k}, on
 * either the request side or the {@code .lang} filename side.
 */
class LanguageMapKelvinSignFoldContractTest {

    @Test
    void kelvinSignRequestStaysADifferingCode(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("uk_ua.lang"),
                "option.SHADOWS=Tini\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        // The kelvin spelling misses uk_ua and falls back to en_us.
        assertEquals(Optional.of("Shadows"), map.translate("u\u212a_ua", "option.SHADOWS"));
        assertNull(map.getTranslations("u\u212a_ua"));
        // Plain, mixed-case and hyphen spellings still resolve.
        assertEquals(Optional.of("Tini"), map.translate("uk_ua", "option.SHADOWS"));
        assertEquals(Optional.of("Tini"), map.translate("UK_UA", "option.SHADOWS"));
        assertEquals(Optional.of("Tini"), map.translate("uk-ua", "option.SHADOWS"));
        assertEquals(Set.of("en_us", "uk_ua"), map.getLanguages());
    }

    @Test
    void kelvinSignFilenameStaysADifferingCode(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("u\u212a_ua.lang"),
                "option.SHADOWS=Tini\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        // The kelvin-named file does not become uk_ua.
        assertEquals(Optional.of("Shadows"), map.translate("uk_ua", "option.SHADOWS"));
        assertEquals(Set.of("en_us", "u\u212a_ua"), map.getLanguages());
    }
}
