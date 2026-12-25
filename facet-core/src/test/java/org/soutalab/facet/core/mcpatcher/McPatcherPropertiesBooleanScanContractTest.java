package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 224 under #1822: {@code getBoolean} materialised the
 * trimmed copy of every value and its {@code Locale.ROOT}
 * lower-cased copy just to switch on the six fixed spellings. The
 * spellings are now matched in place over the same trim bounds
 * with an ASCII-only fold, so which values land is unchanged:
 * any ASCII case lands, ASCII padding strips, and long-s,
 * dotless-i, dotted-capital-I, fullwidth, Greek-omicron and
 * control-padded spellings still miss and take the fallback.
 */
class McPatcherPropertiesBooleanScanContractTest {

    private static boolean bool(String value, boolean fallback) {
        return McPatcherProperties.parse("key=" + value + "\n")
                .getBoolean("key", fallback);
    }

    @Test
    void absentKeyAndGarbledValuesTakeTheFallback() {
        assertTrue(McPatcherProperties.parse("other=1\n")
                .getBoolean("key", true));
        assertFalse(McPatcherProperties.parse("other=1\n")
                .getBoolean("key", false));
        assertTrue(bool("", true));
        assertFalse(bool("", false));
        assertTrue(bool("maybe", true));
        assertFalse(bool("1", false));
        assertTrue(bool("0", true));
        assertFalse(bool("truee", false));
        assertTrue(bool("tru", true));
        assertFalse(bool("yes please", false));
    }

    @Test
    void everySpellingLandsInAnyAsciiCase() {
        for (String v : new String[] {"true", "TRUE", "True", "tRuE",
                "on", "ON", "oN", "yes", "YES", "YeS"}) {
            assertTrue(bool(v, false), v);
        }
        for (String v : new String[] {"false", "FALSE", "False",
                "fAlSe", "off", "OFF", "oFf", "no", "NO", "nO"}) {
            assertFalse(bool(v, true), v);
        }
    }

    @Test
    void asciiPaddingStripsButControlAndUnicodePadsMiss() {
        // Escaped spaces survive into the stored value as plain
        // spaces, so these reach getBoolean still padded.
        assertTrue(bool("\\ true\\ ", false));
        assertFalse(bool("\\\tno\t", true));
        // Control and em-space pads are not properties padding.
        assertFalse(bool("\u001Ctrue", false));
        assertTrue(bool("false\u001D", true));
        assertFalse(bool("\u2003yes", false));
        assertTrue(bool("no\u00A0", true));
    }

    @Test
    void unicodeLookalikesStillMiss() {
        // ROOT lower-casing never folded these to the spellings
        // either: long-s, dotless-i, dotted capital I, fullwidth
        // and Greek omicron stay distinct from the ASCII letters.
        assertFalse(bool("fal\u017Fe", false));
        assertTrue(bool("ye\u017F", true));
        assertFalse(bool("ra\u0131n", false));
        assertTrue(bool("OF\u0130", true));
        assertFalse(bool("\uFF54rue", false));
        assertTrue(bool("n\u03BF", true));
        assertFalse(bool("\u212Atrue", false));
    }

    @Test
    void repeatedKeyReadsItsLastValue() {
        assertFalse(McPatcherProperties
                .parse("key=true\nkey=no\n").getBoolean("key", true));
        assertTrue(McPatcherProperties
                .parse("key=false\nkey=ON\n").getBoolean("key", false));
    }
}
