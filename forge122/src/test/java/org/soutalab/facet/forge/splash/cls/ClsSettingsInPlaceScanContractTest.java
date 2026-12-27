package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Splash config parsing scans lines by bounds in the config instead of
 * splitting it into a line array, stripping a copy of every line, then
 * cutting and stripping key and value copies. The rulings are the old
 * ones: every {@code \R} line-break spelling splits, stripping is
 * ASCII-only so a Unicode pad keeps its pad and misses, comments and
 * blank lines are skipped inside the random list too, and only a
 * minted root or random entry is copied out.
 */
class ClsSettingsInPlaceScanContractTest {

    @Test
    void lineBreakSpellingsAndTrailingBreaksSplitTheSame() {
        for (String separator : List.of("\n", "\r\n", "\r", "\u000b", "\u000c",
                "\u0085", "\u2028", "\u2029")) {
            ClsSettings settings = ClsSettings.parse(
                    "B:use_custom=false" + separator
                            + "S:screen_config=custom/root" + separator
                            + "I:fps_limit=120" + separator + separator);
            assertFalse(settings.enabled(), "separator " + (int) separator.charAt(0));
            assertEquals("custom/root", settings.root());
            assertEquals(120, settings.fps());
        }
        ClsSettings empty = ClsSettings.parse("");
        assertTrue(empty.enabled());
        assertEquals("sample/default", empty.root());
        assertEquals(75, empty.fps());
        assertTrue(empty.random().isEmpty());
        assertEquals(empty, ClsSettings.parse("\n\r\n\u0085"));
    }

    @Test
    void randomListRulingsAreUnchanged() {
        ClsSettings settings = ClsSettings.parse(
                "S:random_configs\t <\n  alpha \n#not-an-entry\n\n\u2003beta\n > \nI:fps_limit=90");
        assertEquals(List.of("alpha", "\u2003beta"), settings.random());
        assertEquals(90, settings.fps());
        for (String opener : List.of("S:random_configs", "S:random_configs x<",
                "S:random_configs\u2003<", "s:random_configs <",
                "S:random_configs < extra", "S:random_configs <<")) {
            ClsSettings missed = ClsSettings.parse(opener + "\nalpha\nI:fps_limit=90");
            assertTrue(missed.random().isEmpty(), opener);
            assertEquals(90, missed.fps(), opener);
        }
        assertThrows(IllegalArgumentException.class,
                () -> ClsSettings.parse("S:random_configs <\nalpha"));
        StringBuilder many = new StringBuilder("S:random_configs <\n");
        for (int i = 0; i < 130; i++) {
            many.append("entry").append(i).append('\n');
        }
        ClsSettings capped = ClsSettings.parse(many.append(">\n").toString());
        assertEquals(128, capped.random().size());
        assertEquals("entry127", capped.random().get(127));
    }

    @Test
    void keyAndValueRulingsAreUnchanged() {
        ClsSettings settings = ClsSettings.parse(
                "  B:use_custom = FALSE \n"
                        + "S:screen_config = custom/root=extra \n"
                        + "I:fps_limit=9999999999\n"
                        + "unknown=thing\n"
                        + "no-separator\n"
                        + "B:use_custom=typo");
        assertFalse(settings.enabled());
        assertEquals("custom/root=extra", settings.root());
        assertEquals(300, settings.fps());
        assertTrue(ClsSettings.parse("\u2003B:use_custom=false").enabled());
        assertEquals("\u2003custom/root",
                ClsSettings.parse("S:screen_config=\u2003custom/root").root());
        assertEquals(75, ClsSettings.parse("I:fps_limit=\u0661\u0662\u0660").fps());
        assertEquals(2, ClsSettings.parse("I:fps_limit=-99999999999999999999").fps());
        assertEquals(75, ClsSettings.parse("I:fps_limit=+").fps());
        assertEquals(120, ClsSettings.parse("I:fps_limit=+000120").fps());
    }

    @Test
    void repeatedParsesAreIdentical() {
        String config = "B:use_custom=0\r\nS:random_configs <\r"
                + "alpha\r\nbeta\n>\nI:fps_limit=120";
        ClsSettings first = ClsSettings.parse(config);
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals(first, ClsSettings.parse(config));
        }
        assertEquals(List.of("alpha", "beta"), first.random());
    }
}
