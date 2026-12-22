package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded config key or value keeps its pad and misses,
 * like the same pad already did in the ASCII-only {@code random_configs}
 * pattern, instead of {@code String.strip} removing it so a padded
 * {@code B:use_custom} is recognised as canonical.
 */
class ClsSettingsUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedKeysMiss() {
        assertTrue(ClsSettings.parse("\u2003B:use_custom=false").enabled());
        assertTrue(ClsSettings.parse("B:use_custom\u2003=false").enabled());
        assertTrue(ClsSettings.parse("\u001cB:use_custom=false").enabled());
        assertEquals(75, ClsSettings.parse("I:fps_limit\u001d=120").fps());
    }

    @Test
    void unicodeAndSeparatorPaddedValuesKeepTheirPad() {
        assertEquals("\u2003custom/root",
                ClsSettings.parse("S:screen_config=\u2003custom/root").root());
        assertEquals("custom/root\u001c",
                ClsSettings.parse("S:screen_config=custom/root\u001c").root());
        assertEquals(75, ClsSettings.parse("I:fps_limit=\u2003120").fps());
    }

    @Test
    void canonicalAndAsciiPaddedSettingsAreUnchanged() {
        ClsSettings plain = ClsSettings.parse(
                "B:use_custom=false\nS:screen_config=custom/root\nI:fps_limit=120");
        assertFalse(plain.enabled());
        assertEquals("custom/root", plain.root());
        assertEquals(120, plain.fps());
        ClsSettings padded = ClsSettings.parse(
                " \tB:use_custom = false \n\tS:screen_config =\tcustom/root \n I:fps_limit = 120 ");
        assertFalse(padded.enabled());
        assertEquals("custom/root", padded.root());
        assertEquals(120, padded.fps());
        assertEquals("x", ClsSettings.asciiStrip("\u000b\fx\f\r"));
        assertEquals("\u2003", ClsSettings.asciiStrip("\u2003"));
    }
}
