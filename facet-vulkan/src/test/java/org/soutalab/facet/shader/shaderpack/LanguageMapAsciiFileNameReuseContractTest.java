package org.soutalab.facet.shader.shaderpack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The lang-file loop reuses the sort's precomputed lower-cased filename
 * instead of re-deriving the filename and ASCII-lowering it again. For
 * an ASCII-only name the two lowerings agree exactly; a name with any
 * non-ASCII character keeps the original ASCII-only lowering, so the
 * Kelvin sign, dotted capital I and capital A-umlaut do not fold the
 * way the sort key folded them, and the language each file loads as is
 * unchanged.
 */
class LanguageMapAsciiFileNameReuseContractTest {

    private static String reuse(String name) {
        return LanguageMap.asciiFileName(name, name.toLowerCase(Locale.ROOT));
    }

    @Test
    void asciiNamesReuseTheSortKey() {
        for (String name : new String[] {
                "en_us.lang", "EN_US.LANG", "En-Us.LaNg", "notes.txt",
                "ZZ_99.LANG", ".lang", "a", "A", "", "en_us.lang.bak",
                "123_-.LANG" }) {
            String lower = name.toLowerCase(Locale.ROOT);
            assertEquals(lower, LanguageMap.asciiFileName(name, lower), name);
            assertSame(lower, LanguageMap.asciiFileName(name, lower),
                    "the precomputed key is handed back, not a second copy: " + name);
        }
    }

    @Test
    void nonAsciiNamesKeepTheAsciiOnlyLowering() {
        // The sort key folds each of these; the filename ruling must not.
        assertEquals("u\u212a_ua.lang", reuse("u\u212a_ua.lang"));
        assertEquals("u\u212a_ua.lang", reuse("U\u212a_UA.LANG"));
        assertEquals("\u0130.lang", reuse("\u0130.LANG"));
        assertEquals("de_\u00c4.lang", reuse("DE_\u00c4.LANG"));
        assertEquals("\u00e9.lang", reuse("\u00e9.LANG"));
    }

    @Test
    void loadedLanguagesAreUnchanged(@TempDir Path dir) throws IOException {
        Path lang = Files.createDirectory(dir.resolve("lang"));
        Files.writeString(lang.resolve("EN_US.LANG"),
                "option.SHARED=English\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("u\u212a_ua.lang"),
                "option.SHARED=Kelvin\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("DE_\u00c4.LANG"),
                "option.SHARED=Umlaut\n", StandardCharsets.UTF_8);
        Files.writeString(lang.resolve("NOTES.TXT"),
                "option.SHARED=Not A Lang File\n", StandardCharsets.UTF_8);
        LanguageMap map = new LanguageMap(lang);

        assertEquals(Optional.of("English"), map.translate("en_us", "option.SHARED"));
        assertEquals(Optional.of("Kelvin"), map.translate("u\u212a_ua", "option.SHARED"));
        assertEquals(Optional.of("Umlaut"), map.translate("de_\u00c4", "option.SHARED"));
        assertEquals(Set.of("en_us", "u\u212a_ua", "de_\u00c4"), map.getLanguages());
    }
}
