package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.vulkan.pack.ShaderPackRuntime;

/**
 * A pack's {@code lang/*.lang} files were loaded into a {@link LanguageMap} that nothing read,
 * so the options screen showed raw option, screen and profile names. {@code translate} is the
 * seat the screen now asks: the requested language (case-normalised), then {@code en_us}, then
 * empty so the caller keeps its raw label.
 */
class LanguageMapTranslateContractTest {


    /**
     * Several tests here ship two case spellings of one name side by side.
     * On a case-insensitive filesystem (Windows) the spellings are a single
     * entry and cannot coexist, so those tests are untestable there.
     */
    private static void requireCaseSensitiveFileSystem(Path dir) throws IOException {
        Path probe = Files.createFile(dir.resolve("caseprobe"));
        try {
            Assumptions.assumeTrue(!Files.exists(dir.resolve("CASEPROBE")),
                    "case-insensitive filesystem: case spellings cannot coexist");
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    private static LanguageMap map(Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en_US.lang"),
                "option.SHADOWS=Shadows\nscreen.LIGHTING=Lighting Settings\nprofile.HIGH=High Quality\n"
                        + "option.ONLY_ENGLISH=Only in English\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de_de.lang"),
                "option.SHADOWS=Schatten\nscreen.LIGHTING=Beleuchtung\nprofile.HIGH=Hohe Qualit\u00e4t\n",
                StandardCharsets.UTF_8);
        return new LanguageMap(lang);
    }

    @Test
    void translatesInTheRequestedLanguageWithCaseNormalisation(@TempDir Path dir) throws IOException {
        LanguageMap map = map(dir);
        for (String language : new String[] {"de_de", "de_DE", "DE_de", "de-de", " de_de "}) {
            assertEquals(Optional.of("Schatten"), map.translate(language, "option.SHADOWS"), language);
        }
        assertEquals(Optional.of("Hohe Qualit\u00e4t"), map.translate("de_DE", "profile.HIGH"));
        assertEquals(Optional.of("Beleuchtung"), map.translate("de_DE", "screen.LIGHTING"));
    }

    @Test
    void fallsBackToEnglishAndThenToEmpty(@TempDir Path dir) throws IOException {
        LanguageMap map = map(dir);
        // the German file lacks this key, an unknown language has no file at all, null has none
        assertEquals(Optional.of("Only in English"), map.translate("de_DE", "option.ONLY_ENGLISH"));
        assertEquals(Optional.of("Shadows"), map.translate("fr_FR", "option.SHADOWS"));
        assertEquals(Optional.of("Shadows"), map.translate(null, "option.SHADOWS"));
        assertEquals(Optional.of("Shadows"), map.translate("en_us", "option.SHADOWS"));
        // a key in no file, and a null key, are empty
        assertEquals(Optional.empty(), map.translate("de_DE", "option.MISSING"));
        assertEquals(Optional.empty(), map.translate("de_DE", null));
    }

    @Test
    void aPackWithoutLangFilesTranslatesNothing(@TempDir Path dir) throws IOException {
        LanguageMap none = new LanguageMap(dir.resolve("no-lang-dir"));
        assertEquals(Optional.empty(), none.translate("en_us", "option.SHADOWS"));
    }

    @Test
    void theRuntimeKeepsItsRawLabelWhenNoPackIsActive(@TempDir Path dir) {
        ShaderPackRuntime runtime = new ShaderPackRuntime(dir);
        assertTrue(!runtime.packActive());
        assertEquals("SHADOWS", runtime.translate("en_us", "option.SHADOWS", "SHADOWS"));
    }

    @Test
    void hyphenatedLangFilesAreReachable(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en-us.lang"), "option.SHADOWS=Shadows\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("de-de.lang"), "option.SHADOWS=Schatten\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);
        // the file side is normalised like the request side, fallback included
        assertEquals(Optional.of("Schatten"), map.translate("de_DE", "option.SHADOWS"));
        assertEquals(Optional.of("Schatten"), map.translate("de-de", "option.SHADOWS"));
        assertEquals(Optional.of("Shadows"), map.translate("fr_FR", "option.SHADOWS"));
        assertEquals(Optional.of("Shadows"), map.translate(null, "option.SHADOWS"));
        assertEquals(java.util.Set.of("en_us", "de_de"), map.getLanguages());
        // getTranslations normalises the same way
        assertEquals("Schatten", map.getTranslations("DE-de").get("option.SHADOWS"));
        assertNull(map.getTranslations(null));
        assertNull(map.getTranslations("fr_FR"));
    }

    @Test
    void canonicalUnderscoreFileWinsAHyphenCollision(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("en-us.lang"), "option.SHADOWS=Hyphen\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("en_US.lang"), "option.SHADOWS=Underscore\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Underscore"), map.translate("en_us", "option.SHADOWS"));
    }

    @Test
    void canonicalLowercaseFileWinsACaseCollision(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        // every case spelling of one file loads (the name is lowercased), so
        // when several ship the canonical lowercase filename must win
        // deterministically, not whichever Files.list happens to yield last
        Files.writeString(lang.resolve("EN_US.LANG"), "option.SHADOWS=Upper\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("en_US.lang"), "option.SHADOWS=MixedStem\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("en_us.LANG"), "option.SHADOWS=UpperExt\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("en_us.lang"), "option.SHADOWS=Canonical\n", StandardCharsets.UTF_8);
        // a lone uppercase-extension file still loads on its own
        Files.writeString(lang.resolve("de_de.LANG"), "option.SHADOWS=Schatten\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Canonical"), map.translate("en_us", "option.SHADOWS"));
        assertEquals(Optional.of("Schatten"), map.translate("de_DE", "option.SHADOWS"));
    }

    @Test
    void anUppercaseLangFolderLoadsAndLowercaseWins(@TempDir Path dir) throws IOException {
        requireCaseSensitiveFileSystem(dir);
        // ShaderPack always asks for shaders/lang; a pack shipping only
        // shaders/LANG lost every translation on a case-sensitive file system
        Path upper = Files.createDirectory(dir.resolve("LANG"));
        Files.writeString(upper.resolve("en_us.lang"), "option.SHADOWS=UpperFolder\n",
                StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(dir.resolve("lang"));
        assertEquals(Optional.of("UpperFolder"), map.translate("en_us", "option.SHADOWS"));

        // both spellings ship: the canonical lowercase folder wins
        Path lower = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lower.resolve("en_us.lang"), "option.SHADOWS=LowerFolder\n",
                StandardCharsets.UTF_8);
        assertEquals(Optional.of("LowerFolder"),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));
    }

    @Test
    void aRegularFileNamedLangDoesNotFallThroughToUppercase(@TempDir Path dir) throws IOException {
        requireCaseSensitiveFileSystem(dir);
        Files.writeString(dir.resolve("lang"), "not a folder", StandardCharsets.UTF_8);
        Path upper = Files.createDirectory(dir.resolve("LANG"));
        Files.writeString(upper.resolve("en_us.lang"), "option.SHADOWS=UpperFolder\n",
                StandardCharsets.UTF_8);
        // present-but-not-a-folder keeps the warn-and-ignore, no fall-through
        assertEquals(Optional.empty(),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));
    }
}
