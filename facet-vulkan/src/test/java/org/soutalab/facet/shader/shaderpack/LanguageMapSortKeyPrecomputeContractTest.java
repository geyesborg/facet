package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The lang-file sort precomputes each filename's lower-cased key and
 * exact name once instead of rebuilding both for every comparator
 * comparison. The keys and tie-break are unchanged, so the load order
 * that decides duplicate-locale precedence is unchanged: hyphen and
 * mixed-case spellings load before the canonical underscore lowercase
 * spelling, which still wins shared keys, and non-lang files and
 * directories are still ignored.
 */
class LanguageMapSortKeyPrecomputeContractTest {

    private static Path langDir(Path dir) throws IOException {
        return Files.createDirectory(dir.resolve("lang"));
    }

    private static void write(Path file, String text) throws IOException {
        Files.writeString(file, text, StandardCharsets.UTF_8);
    }

    @Test
    void duplicateLocalePrecedenceIsUnchangedAcrossManyFiles(@TempDir Path dir)
            throws IOException {
        Path lang = langDir(dir);
        // Filler locales so the sort makes many comparisons.
        for (int i = 0; i < 40; i++) {
            write(lang.resolve(String.format("zz_%02d.lang", i)),
                    "option.FILLER=Filler " + i + "\n");
        }
        write(lang.resolve("en-us.lang"),
                "option.ONLY_HYPHEN=Hyphen Only\noption.SHARED=Hyphen\n");
        write(lang.resolve("en_US.lang"),
                "option.ONLY_MIXED=Mixed Only\noption.SHARED=Mixed\n");
        write(lang.resolve("en_us.lang"),
                "option.ONLY_CANONICAL=Canonical Only\noption.SHARED=Canonical\n");
        write(lang.resolve("notes.txt"), "option.SHARED=Not A Lang File\n");
        Files.createDirectory(lang.resolve("de_de.lang"));

        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("Hyphen Only"), map.translate("en_us", "option.ONLY_HYPHEN"));
        assertEquals(Optional.of("Mixed Only"), map.translate("en_us", "option.ONLY_MIXED"));
        assertEquals(Optional.of("Canonical Only"),
                map.translate("en_us", "option.ONLY_CANONICAL"));
        assertEquals(Optional.of("Canonical"), map.translate("en_us", "option.SHARED"),
                "the canonical spelling still loads last and wins the shared key");
        assertTrue(map.getLanguages().contains("en_us"));
        assertTrue(!map.getLanguages().contains("de_de"),
                "a directory named like a lang file is still ignored");
        assertEquals(41, map.getLanguages().size());
        assertEquals(Set.of("option.FILLER"), map.getTranslations("zz_07").keySet());
    }

    @Test
    void kelvinTieStillLoadsAsItsOwnLanguage(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        // The lower-cased sort keys tie (the Kelvin sign folds to k in
        // the sort key); the exact-name tie-break and the ASCII-only
        // language code keep the two files as separate languages.
        write(lang.resolve("uk_ua.lang"), "option.SHARED=Ukrainian\n");
        write(lang.resolve("u\u212A_ua.lang"), "option.SHARED=Kelvin\n");

        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("Ukrainian"), map.translate("uk_ua", "option.SHARED"));
        assertEquals(Optional.of("Kelvin"), map.translate("u\u212A_ua", "option.SHARED"));
        assertEquals(2, map.getLanguages().size());
    }
}
