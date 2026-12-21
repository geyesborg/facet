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
 * The absent-{@code shaders/lang} fall-through recognised only the exact
 * uppercase sibling {@code shaders/LANG}, so a pack shipping
 * {@code shaders/Lang} lost every translation on a case-sensitive file
 * system while {@code .lang} filenames and language codes fold case.
 */
class LanguageMapMixedCaseFolderContractTest {

    private static void requireCaseSensitiveFileSystem(Path dir) throws IOException {
        Path probe = Files.createFile(dir.resolve("caseprobe"));
        try {
            Assumptions.assumeTrue(!Files.exists(dir.resolve("CASEPROBE")),
                    "case-insensitive filesystem: case spellings cannot coexist");
        } finally {
            Files.deleteIfExists(probe);
        }
    }

    private static void ship(Path dir, String folder, String value) throws IOException {
        Path lang = Files.createDirectory(dir.resolve(folder));
        Files.writeString(lang.resolve("en_us.lang"), "option.SHADOWS=" + value + "\n",
                StandardCharsets.UTF_8);
    }

    @Test
    void aMixedCaseLangFolderLoads(@TempDir Path dir) throws IOException {
        requireCaseSensitiveFileSystem(dir);
        ship(dir, "Lang", "MixedFolder");
        assertEquals(Optional.of("MixedFolder"),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));
    }

    @Test
    void exactUppercaseWinsOverMixedCaseAndLowercaseWinsOverBoth(@TempDir Path dir)
            throws IOException {
        requireCaseSensitiveFileSystem(dir);
        ship(dir, "Lang", "MixedFolder");
        ship(dir, "LANG", "UpperFolder");
        // deterministic pick, and the previously recognised spelling keeps winning
        assertEquals(Optional.of("UpperFolder"),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));

        ship(dir, "lang", "LowerFolder");
        assertEquals(Optional.of("LowerFolder"),
                new LanguageMap(dir.resolve("lang")).translate("en_us", "option.SHADOWS"));
    }

    @Test
    void aRegularFileNamedLangDoesNotFallThroughToMixedCase(@TempDir Path dir)
            throws IOException {
        requireCaseSensitiveFileSystem(dir);
        Files.writeString(dir.resolve("lang"), "not a folder", StandardCharsets.UTF_8);
        ship(dir, "Lang", "MixedFolder");
        assertTrue(new LanguageMap(dir.resolve("lang"))
                .translate("en_us", "option.SHADOWS").isEmpty());
    }
}
