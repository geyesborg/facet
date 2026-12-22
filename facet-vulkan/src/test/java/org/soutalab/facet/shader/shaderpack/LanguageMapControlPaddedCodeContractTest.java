package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code normaliseLanguage} trimmed with {@code String.trim}, which removes
 * every control at or below space, so a control-padded {@code .lang}
 * filename was stored as the canonical code and a control-padded language
 * request landed likewise. Pack whitespace is ASCII: an em-space pad
 * already missed on both sides, and the ASCII-space request spelling is
 * pinned by {@code LanguageMapTranslateContractTest}.
 */
class LanguageMapControlPaddedCodeContractTest {

    @Test
    void aControlPaddedRequestMissesLikeAnEmSpacePad(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_us.lang"), "option.SHADOWS=Shadows\n",
                StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"), "option.SHADOWS=Schatten\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        // control pads miss and fall back to English, like the em-space pad
        for (String language : new String[] {"\u001cde_de", "de_de\u001d", "\u0001de_de",
                "\u2003de_de", "de_de\u2003"}) {
            assertEquals(Optional.of("Shadows"), map.translate(language, "option.SHADOWS"),
                    language);
            assertNull(map.getTranslations(language), language);
        }

        // canonical, hyphen, case and ASCII-padded spellings are unchanged
        for (String language : new String[] {"de_de", "de-de", "DE_DE", " de_de ", "\tde_de\n"}) {
            assertEquals(Optional.of("Schatten"), map.translate(language, "option.SHADOWS"),
                    language);
        }
    }

    @Test
    void aControlPaddedLangFileIsNotStoredAsTheCanonicalCode(@TempDir Path dir)
            throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        try {
            Files.writeString(lang.resolve("\u001cen_us.lang"), "option.SHADOWS=Padded\n",
                    StandardCharsets.UTF_8);
            Files.writeString(lang.resolve("de_de\u001d.lang"), "option.SHADOWS=Schatten\n",
                    StandardCharsets.UTF_8);
        } catch (IOException | InvalidPathException e) {
            // Windows forbids control characters in filenames outright, so a
            // control-padded .lang file cannot ship there at all.
            Assumptions.assumeTrue(false, "filesystem forbids control characters in filenames");
        }
        LanguageMap map = new LanguageMap(lang);

        assertEquals(Set.of("\u001cen_us", "de_de\u001d"), map.getLanguages());
        // neither the requested language nor the en_us fallback resolves
        assertEquals(Optional.empty(), map.translate("de_de", "option.SHADOWS"));
        assertEquals(Optional.empty(), map.translate("fr_fr", "option.SHADOWS"));
    }
}
