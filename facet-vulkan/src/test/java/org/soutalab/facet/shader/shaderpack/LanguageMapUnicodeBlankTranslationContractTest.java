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
 * A blank translation entry is an untranslated stub and falls back, but
 * blank means ASCII whitespace only: {@code String.isBlank} also read a
 * Unicode-whitespace-only entry as blank, so the literal label the pack
 * wrote fell back to en_us instead of being kept.
 */
class LanguageMapUnicodeBlankTranslationContractTest {

    @Test
    void unicodeWhitespaceOnlyEntryIsKeptLiteral(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\noption.FOG=Fog\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=\u2003\noption.BLOOM=\u3000\noption.FOG=\\u001c\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("\u2003"), map.translate("de_de", "option.SHADOWS"));
        assertEquals(Optional.of("\u3000"), map.translate("de_de", "option.BLOOM"));
        assertEquals(Optional.of("\u001c"), map.translate("de_de", "option.FOG"));
    }

    @Test
    void asciiBlankAndCanonicalEntriesAreUnchanged(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\noption.FOG=Fog\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=\noption.BLOOM=Schatten\noption.FOG=\\u000b\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        // empty and ASCII-blank (VT) entries still fall back like missing ones
        assertEquals(Optional.of("Shadows"), map.translate("de_de", "option.SHADOWS"));
        assertEquals(Optional.of("Fog"), map.translate("de_de", "option.FOG"));
        assertEquals(Optional.of("Schatten"), map.translate("de_de", "option.BLOOM"));
        assertEquals(Optional.empty(), map.translate("de_de", "option.MISSING"));
    }
}
