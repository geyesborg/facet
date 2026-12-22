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
 * A Windows-authored {@code .lang} file saved as UTF-8 with a signature lost
 * its first translation: the BOM decoded to U+FEFF glued to the first key,
 * unlike the sibling properties readers, which strip it. And when two
 * spellings of one locale shipped ({@code en-us.lang} + {@code en_us.lang},
 * or case spellings), the later file in sorted order replaced the whole
 * locale map, so keys present only in the other spelling were dead instead
 * of merging per key with the canonical spelling winning conflicts.
 */
class LanguageMapBomDuplicateLocaleContractTest {

    private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

    /**
     * Case spellings of one name cannot coexist on a case-insensitive
     * filesystem (Windows), so that test is untestable there.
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

    private static Path langDir(Path dir) throws IOException {
        return Files.createDirectory(dir.resolve("lang"));
    }

    private static void write(Path file, boolean bom, String text) throws IOException {
        byte[] body = text.getBytes(StandardCharsets.UTF_8);
        byte[] all = new byte[(bom ? BOM.length : 0) + body.length];
        if (bom) {
            System.arraycopy(BOM, 0, all, 0, BOM.length);
        }
        System.arraycopy(body, 0, all, bom ? BOM.length : 0, body.length);
        Files.write(file, all);
    }

    @Test
    void aBomFirstTranslationStillTranslates(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        write(lang.resolve("en_us.lang"), true,
                "option.SHADOWS=Shadows\noption.CLOUDS=Clouds\n");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Shadows"), map.translate("en_us", "option.SHADOWS"),
                "the first key is not prefixed by the BOM");
        assertEquals(Optional.of("Clouds"), map.translate("en_us", "option.CLOUDS"));
        assertTrue(map.getTranslations("en_us").keySet().stream()
                .noneMatch(key -> key.startsWith("\uFEFF")), "no BOM-glued key survives");

        // no BOM is unchanged
        write(lang.resolve("en_us.lang"), false,
                "option.SHADOWS=Shadows\noption.CLOUDS=Clouds\n");
        LanguageMap plain = new LanguageMap(lang);
        assertEquals(Optional.of("Shadows"), plain.translate("en_us", "option.SHADOWS"));
    }

    @Test
    void aBomBeforeALeadingCommentKeepsItAComment(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        write(lang.resolve("en_us.lang"), true,
                "# pack labels\noption.SHADOWS=Shadows\n");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Shadows"), map.translate("en_us", "option.SHADOWS"));
        assertEquals(1, map.getTranslations("en_us").size(),
                "the comment line mints no entry");

        // a BOM-only file is an empty locale, not an error or a glued key
        write(lang.resolve("de_de.lang"), true, "");
        LanguageMap bomOnly = new LanguageMap(lang);
        assertTrue(bomOnly.getTranslations("de_de").isEmpty());
        assertEquals(Optional.of("Shadows"), bomOnly.translate("de_de", "option.SHADOWS"),
                "fallback still reaches en_us");
    }

    @Test
    void hyphenAndUnderscoreSpellingsMergePerKey(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        write(lang.resolve("en-us.lang"), false,
                "option.ONLY_HYPHEN=Hyphen Only\noption.SHARED=Hyphen\n");
        write(lang.resolve("en_us.lang"), false,
                "option.ONLY_UNDERSCORE=Underscore Only\noption.SHARED=Underscore\n");
        LanguageMap map = new LanguageMap(lang);
        // unique keys from both spellings survive; the canonical underscore
        // spelling loads last and still wins the shared key
        assertEquals(Optional.of("Hyphen Only"), map.translate("en_us", "option.ONLY_HYPHEN"));
        assertEquals(Optional.of("Underscore Only"),
                map.translate("en_us", "option.ONLY_UNDERSCORE"));
        assertEquals(Optional.of("Underscore"), map.translate("en_us", "option.SHARED"));
        assertEquals(java.util.Set.of("en_us"), map.getLanguages());
    }

    @Test
    void anEmptyCanonicalFileDoesNotWipeTheOtherSpelling(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        write(lang.resolve("en-us.lang"), false, "option.SHADOWS=Hyphen Shadows\n");
        write(lang.resolve("en_us.lang"), false, "");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Hyphen Shadows"), map.translate("en_us", "option.SHADOWS"));
    }

    @Test
    void caseSpellingsMergePerKeyWithCanonicalWinningConflicts(@TempDir Path dir)
            throws IOException {
        requireCaseSensitiveFileSystem(dir);
        Path lang = langDir(dir);
        write(lang.resolve("en_US.lang"), false,
                "option.ONLY_MIXED=Mixed Only\noption.SHARED=Mixed\n");
        write(lang.resolve("en_us.lang"), false,
                "option.ONLY_CANONICAL=Canonical Only\noption.SHARED=Canonical\n");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Mixed Only"), map.translate("en_us", "option.ONLY_MIXED"));
        assertEquals(Optional.of("Canonical Only"),
                map.translate("en_us", "option.ONLY_CANONICAL"));
        assertEquals(Optional.of("Canonical"), map.translate("en_us", "option.SHARED"));
    }

    @Test
    void aBomInTheCanonicalDuplicateStillMergesAndWins(@TempDir Path dir) throws IOException {
        Path lang = langDir(dir);
        write(lang.resolve("en-us.lang"), false,
                "option.ONLY_HYPHEN=Hyphen Only\noption.SHARED=Hyphen\n");
        write(lang.resolve("en_us.lang"), true,
                "option.SHARED=Underscore\noption.ONLY_UNDERSCORE=Underscore Only\n");
        LanguageMap map = new LanguageMap(lang);
        assertEquals(Optional.of("Hyphen Only"), map.translate("en_us", "option.ONLY_HYPHEN"));
        assertEquals(Optional.of("Underscore"), map.translate("en_us", "option.SHARED"),
                "the BOM-first key of the winning file is not dead");
        assertEquals(Optional.of("Underscore Only"),
                map.translate("en_us", "option.ONLY_UNDERSCORE"));
    }
}
