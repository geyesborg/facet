package org.soutalab.facet.impl.font;

import org.junit.jupiter.api.Test;

import java.util.Locale;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The font-extension test folds only the last four characters in place
 * instead of lower-casing a copy of the whole file name for every entry
 * in the fonts-folder listing. The accepted spellings must stay exactly
 * the old ROOT lower-case ruling, Unicode lookalikes included.
 */
class CustomFontExtensionContractTest {

    @Test
    void acceptsTheThreeExtensionsInAnyAsciiCase() {
        for (String name : new String[] {
                "a.ttf", "a.TTF", "a.TtF", "font.otf", "font.OTF", "font.OtF",
                "collection.ttc", "collection.TTC", "collection.TtC", ".ttf"}) {
            assertTrue(CustomFont.isFontFileName(name), name);
        }
    }

    @Test
    void rejectsOtherSuffixesAndShortNames() {
        for (String name : new String[] {
                "a.txt", "a.tt", "a.ttf.bak", "a.otc", "a.ttx", "attf",
                "a. ttf", "", "ttf", ".tt", "a."}) {
            assertFalse(CustomFont.isFontFileName(name), name);
        }
        assertFalse(CustomFont.isFontFileName(null));
    }

    @Test
    void unicodeLookalikesStayRejectedAndTheOracleAgrees() {
        // Fullwidth letters lower-case to fullwidth, never onto the ASCII
        // extension; dotted capital I expands under ROOT lower-casing.
        assertFalse(CustomFont.isFontFileName("a.\uFF54\uFF54\uFF46"));
        assertFalse(CustomFont.isFontFileName("a.tt\u0130"));
        assertFalse(CustomFont.isFontFileName("a.\u0130tf"));
        assertTrue(CustomFont.isFontFileName("\u0130.ttf"));

        String[] stems = {"", "a", "Font", "\u0130", "\u212A", "\uFF26ont", "x.y"};
        String[] suffixes = {".ttf", ".TTF", ".otf", ".OTC", ".ttc", ".txt",
                "ttf", ".tt", ".\uFF54tf", ".t\uFF54f", ".tt\uFF46", ".tt\u0130"};
        for (String stem : stems) {
            for (String suffix : suffixes) {
                String name = stem + suffix;
                String lower = name.toLowerCase(Locale.ROOT);
                boolean oracle = lower.endsWith(".ttf") || lower.endsWith(".otf")
                        || lower.endsWith(".ttc");
                assertEquals(oracle, CustomFont.isFontFileName(name), name);
            }
        }
    }
}
