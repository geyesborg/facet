package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded {@code .lang} key keeps its pad and misses,
 * and a padded comment line is not a comment, instead of
 * {@code String.strip} removing the pad so a padded key is stored canonical.
 */
class ClsScreenLanguageUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedKeysMiss() {
        Map<String, String> parsed = ClsScreen.parseTranslations(
                "\u2003tip.hello=Hello\n"
                        + "tip.world\u2003=World\n"
                        + "\u001ctip.sep=Sep\n"
                        + "tip.tail\u001d=Tail\n"
                        + "\u2003#comment=NotAComment\n");
        assertFalse(parsed.containsKey("tip.hello"));
        assertFalse(parsed.containsKey("tip.world"));
        assertFalse(parsed.containsKey("tip.sep"));
        assertFalse(parsed.containsKey("tip.tail"));
        assertEquals("Hello", parsed.get("\u2003tip.hello"));
        assertEquals("World", parsed.get("tip.world\u2003"));
        assertEquals("Sep", parsed.get("\u001ctip.sep"));
        assertEquals("Tail", parsed.get("tip.tail\u001d"));
        assertEquals("NotAComment", parsed.get("\u2003#comment"));
    }

    @Test
    void canonicalAndAsciiPaddedLanguageLinesAreUnchanged() {
        Map<String, String> parsed = ClsScreen.parseTranslations(
                "# a comment\n"
                        + "  # indented comment\n"
                        + "tip.hello=Hello\n"
                        + " \ttip.world\t =World\n"
                        + "noequals\n"
                        + "=emptykey\n"
                        + "tip.value=\u2003kept as-is\n");
        assertEquals(3, parsed.size());
        assertEquals("Hello", parsed.get("tip.hello"));
        assertEquals("World", parsed.get("tip.world"));
        assertEquals("\u2003kept as-is", parsed.get("tip.value"));
        assertTrue(parsed.keySet().stream().noneMatch(key -> key.contains("comment")));
        assertEquals("x", ClsScreen.asciiStrip("\u000b\u000cx\u000c\r"));
        assertEquals("\u2003", ClsScreen.asciiStrip("\u2003"));
    }
}
