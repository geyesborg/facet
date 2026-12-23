package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * {@code I:fps_limit} takes an ASCII integer literal: anything else keeps
 * the previous value. {@code Integer.parseInt} also accepts Unicode
 * decimal digits ({@code Character.digit}), so an Arabic-Indic or
 * fullwidth spelling used to install as the canonical limit instead of
 * keeping the previous value like other malformed spellings.
 */
class ClsSettingsFpsUnicodeDigitContractTest {

    @Test
    void unicodeDigitSpellingsKeepThePreviousValue() {
        assertEquals(75, ClsSettings.parse("I:fps_limit=١٢٠").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=１２０").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=१२०").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=1٢0").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=+١٢٠").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=-٥").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=٣٠١").fps());
        assertEquals(120, ClsSettings.parse(
                "I:fps_limit=120\nI:fps_limit=١٢٠").fps());
    }

    @Test
    void asciiSpellingsAndOverflowClampAreUnchanged() {
        assertEquals(120, ClsSettings.parse("I:fps_limit=120").fps());
        assertEquals(120, ClsSettings.parse("I:fps_limit=+120").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-5").fps());
        assertEquals(300, ClsSettings.parse("I:fps_limit=9999999999").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-9999999999").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=٩٩٩٩٩٩٩٩٩٩").fps());
    }
}
