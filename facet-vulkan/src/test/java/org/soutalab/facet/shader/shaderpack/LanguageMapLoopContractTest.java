package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * {@code LanguageMap} listed the pack's language folder (and, when
 * {@code lang} was absent, its parent for a case spelling) through
 * stream pipelines at pack load. Plain loops over the directory
 * listing now answer the same picks: the smallest case-spelling
 * folder name, and language files in lowercased-name then exact-name
 * order, so the canonical spelling still loads last and wins shared
 * keys while keys unique to an earlier spelling survive.
 */
class LanguageMapLoopContractTest {

    private static void requireCaseSensitiveFileSystem(Path dir) throws IOException {
        Path probe = Files.createFile(dir.resolve("caseprobe"));
        try {
            Assumptions.assumeTrue(!Files.exists(dir.resolve("CASEPROBE")),
                    "case-insensitive filesystem: case spellings cannot coexist");
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    private static void ship(Path lang, String file, String... lines) throws IOException {
        Files.writeString(lang.resolve(file), String.join("\n", lines) + "\n",
                StandardCharsets.UTF_8);
    }

    @Test
    void duplicateLocaleSpellingsMergeInCanonicalLastOrder(@TempDir Path dir)
            throws IOException {
        requireCaseSensitiveFileSystem(dir);
        Path lang = Files.createDirectory(dir.resolve("lang"));
        ship(lang, "en-us.lang", "option.SHADOWS=Hyphen", "option.ONLY_HYPHEN=Kept");
        ship(lang, "en_US.LANG", "option.SHADOWS=Upper", "option.ONLY_UPPER=Kept");
        ship(lang, "en_us.lang", "option.SHADOWS=Canonical");
        ship(lang, "de_de.lang", "option.SHADOWS=German");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Canonical"), map.translate("en_us", "option.SHADOWS"));
        assertEquals(Optional.of("Kept"), map.translate("en_us", "option.ONLY_HYPHEN"));
        assertEquals(Optional.of("Kept"), map.translate("en_us", "option.ONLY_UPPER"));
        assertEquals(Optional.of("German"), map.translate("de_de", "option.SHADOWS"));
    }

    @Test
    void smallestCaseSpellingFolderWinsWhenLangIsAbsent(@TempDir Path dir)
            throws IOException {
        requireCaseSensitiveFileSystem(dir);
        ship(Files.createDirectory(dir.resolve("Lang")), "en_us.lang",
                "option.SHADOWS=MixedFolder");
        ship(Files.createDirectory(dir.resolve("LANG")), "en_us.lang",
                "option.SHADOWS=UpperFolder");
        ship(Files.createDirectory(dir.resolve("lAnG")), "en_us.lang",
                "option.SHADOWS=OddFolder");
        assertEquals(Optional.of("UpperFolder"),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));
    }

    @Test
    void directoriesAndNonLangFilesAreSkipped(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Path nested = Files.createDirectory(lang.resolve("fr_fr.lang"));
        ship(nested, "en_us.lang", "option.SHADOWS=Nested");
        ship(lang, "notes.txt", "option.SHADOWS=Notes");
        ship(lang, "en_us.lang", "option.SHADOWS=Loaded");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Loaded"), map.translate("en_us", "option.SHADOWS"));
        // fr_fr itself loaded nothing, so the lookup falls back to en_us
        assertEquals(Optional.of("Loaded"), map.translate("fr_fr", "option.SHADOWS"));
    }

    @Test
    void missingOrEmptyFolderLoadsNoTranslations(@TempDir Path dir) throws IOException {
        assertTrue(new LanguageMap(dir.resolve("lang"))
                .translate("en_us", "option.SHADOWS").isEmpty());
        Path lang = Files.createDirectory(dir.resolve("lang"));
        assertTrue(new LanguageMap(lang).getLanguages().isEmpty());
    }
}
