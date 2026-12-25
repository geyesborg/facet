package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code innerSeams=}/{@code linked=} and {@code symmetry=} are read
 * for every CTM rule a pack ships, and the garbled-key check reads
 * them again. Each read used to trim the value into a copy when
 * padded and lower-case it into another when upper-case just to
 * switch on a handful of keywords; the value reader and the
 * garbled-key check now share one in-place scan on the ASCII trim
 * bounds, as {@code Method.parse} and {@code Connect.parse} already
 * do, so the two rulings cannot drift apart. The rulings are
 * unchanged: ASCII case folds, ASCII whitespace pads trim, and
 * non-ASCII spellings (long s, dotless i, dotted capital I,
 * fullwidth), control pads and em-space pads still refuse as
 * unrecognised instead of landing as a keyword. No keyword contains
 * k, so a Kelvin-sign spelling never landed under the old
 * lower-cased switch either.
 */
class CtmRuleBooleanSymmetryScanContractTest {

    private static McPatcherProperties props(String body) {
        return McPatcherProperties.parse(body);
    }

    @Test
    void booleanKeywordsParseInAnyAsciiCase() {
        for (String spelling : new String[] {"true", "TRUE", "True", "on", "ON", "oN",
                "yes", "YES", "yEs"}) {
            McPatcherProperties p = props("linked=" + spelling + "\n");
            assertTrue(CtmRule.booleanValue(p, "linked", false), spelling);
            assertTrue(CtmRule.booleanValue(p, "linked", true), spelling);
            assertNull(CtmRule.garbledKnownKey(p), spelling);
        }
        for (String spelling : new String[] {"false", "FALSE", "False", "off", "OFF", "oFf",
                "no", "NO", "nO"}) {
            McPatcherProperties p = props("innerSeams=" + spelling + "\n");
            assertFalse(CtmRule.booleanValue(p, "innerSeams", true), spelling);
            assertFalse(CtmRule.booleanValue(p, "innerSeams", false), spelling);
            assertNull(CtmRule.garbledKnownKey(p), spelling);
        }
    }

    @Test
    void symmetryKeywordsParseInAnyAsciiCase() {
        assertEquals(6, CtmRule.symmetryDivisor("all"));
        assertEquals(6, CtmRule.symmetryDivisor("ALL"));
        assertEquals(6, CtmRule.symmetryDivisor("aLl"));
        assertEquals(2, CtmRule.symmetryDivisor("opposite"));
        assertEquals(2, CtmRule.symmetryDivisor("OPPOSITE"));
        assertEquals(2, CtmRule.symmetryDivisor("Opposite"));
        assertEquals(1, CtmRule.symmetryDivisor("none"));
        assertEquals(1, CtmRule.symmetryDivisor("NONE"));
        assertNull(CtmRule.garbledKnownKey(props("symmetry=none\n")));
        assertNull(CtmRule.garbledKnownKey(props("symmetry=ALL\n")));
        assertNull(CtmRule.garbledKnownKey(props("symmetry=Opposite\n")));
    }

    @Test
    void asciiWhitespacePadsStillTrim() {
        assertEquals(2, CtmRule.symmetryDivisor("  opposite  "));
        assertEquals(6, CtmRule.symmetryDivisor("\tall\r\n"));
        assertEquals(1, CtmRule.symmetryDivisor("\u000Bnone\f"));
        // Escaped spaces survive the properties layer as value padding.
        McPatcherProperties p = props("linked=\\u0020\\u0009true\\u0020\n");
        assertTrue(CtmRule.booleanValue(p, "linked", false));
        assertNull(CtmRule.garbledKnownKey(p));
    }

    @Test
    void absentBlankAndUnknownKeepTheFallbackAndGarbledRuling() {
        assertEquals(1, CtmRule.symmetryDivisor(null));
        assertEquals(1, CtmRule.symmetryDivisor(""));
        assertEquals(1, CtmRule.symmetryDivisor("   "));
        assertEquals(1, CtmRule.symmetryDivisor("banana"));
        assertEquals(1, CtmRule.symmetryDivisor("opposites"));
        assertTrue(CtmRule.booleanValue(props(""), "linked", true));
        assertFalse(CtmRule.booleanValue(props(""), "linked", false));
        for (String bad : new String[] {"", "banana", "1", "0", "truthy", "onn", "of"}) {
            McPatcherProperties p = props("linked=" + bad + "\n");
            assertTrue(CtmRule.booleanValue(p, "linked", true), bad);
            assertFalse(CtmRule.booleanValue(p, "linked", false), bad);
            assertEquals("linked=" + bad, CtmRule.garbledKnownKey(p), bad);
        }
        assertEquals("symmetry=banana",
                CtmRule.garbledKnownKey(props("symmetry=banana\n")));
        assertEquals("symmetry=", CtmRule.garbledKnownKey(props("symmetry=\n")));
        assertNull(CtmRule.garbledKnownKey(props("")));
    }

    @Test
    void unicodeLookalikesAndNonAsciiPadsStillRefuse() {
        // Long s, dotless i, dotted capital I and fullwidth spellings
        // never folded onto a keyword under the lower-cased switch.
        assertEquals(1, CtmRule.symmetryDivisor("oppoſite"));
        assertEquals(1, CtmRule.symmetryDivisor("opposıte"));
        assertEquals(1, CtmRule.symmetryDivisor("opposİte"));
        assertEquals(1, CtmRule.symmetryDivisor("ａll"));
        assertEquals("symmetry=oppoſite",
                CtmRule.garbledKnownKey(props("symmetry=oppoſite\n")));
        for (String bad : new String[] {"yeſ", "falſe", "ｔrue", "trKe"}) {
            McPatcherProperties p = props("linked=" + bad + "\n");
            assertFalse(CtmRule.booleanValue(p, "linked", false), bad);
            assertEquals("linked=" + bad, CtmRule.garbledKnownKey(p), bad);
        }
        // Control and em-space pads are not ASCII whitespace, so they
        // stay in the value and the keyword does not land.
        assertEquals(1, CtmRule.symmetryDivisor("\u001Copposite"));
        assertEquals(1, CtmRule.symmetryDivisor("\u2003opposite\u2003"));
        McPatcherProperties p = props("linked=\\u001Ctrue\n");
        assertFalse(CtmRule.booleanValue(p, "linked", false));
        assertEquals("linked=\u001Ctrue", CtmRule.garbledKnownKey(p));
    }
}
