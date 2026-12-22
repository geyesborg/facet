package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.LanguageMap;

/**
 * {@code LanguageMap} keeps a Unicode-whitespace-only translation literal
 * (blank means ASCII whitespace only there), but the runtime seat the
 * option screen actually asks filtered it back out with
 * {@code String.isBlank}, so the screen showed the raw fallback label and
 * the {@code LanguageMap} handling never reached it.
 */
class ShaderPackRuntimeUnicodeBlankLabelContractTest {

    @Test
    void unicodeWhitespaceOnlyLabelReachesTheScreen(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\noption.FOG=Fog\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=\u2003\noption.BLOOM=\u3000\noption.FOG=\\u001c\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        assertEquals("\u2003",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.SHADOWS", "SHADOWS"));
        assertEquals("\u3000",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.BLOOM", "BLOOM"));
        assertEquals("\u001c",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.FOG", "FOG"));
    }

    @Test
    void asciiBlankMissingAndCanonicalLabelsAreUnchanged(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"),
                "option.SHADOWS=Shadows\noption.BLOOM=Bloom\noption.FOG=Fog\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=\noption.BLOOM=Schatten\noption.FOG=\\u000b\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        // empty and ASCII-blank (VT) entries still fall back like missing ones
        assertEquals("Shadows",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.SHADOWS", "SHADOWS"));
        assertEquals("Fog",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.FOG", "FOG"));
        assertEquals("Schatten",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.BLOOM", "BLOOM"));
        assertEquals("MISSING",
                ShaderPackRuntime.translatedLabel(map, "de_de", "option.MISSING", "MISSING"));
    }
}
