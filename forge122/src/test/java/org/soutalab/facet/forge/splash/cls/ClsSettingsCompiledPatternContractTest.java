package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Splash config parsing reaches patterns compiled once on {@link ClsSettings}
 * instead of recompiling the line separator on every parse and the
 * {@code random_configs} opener on every config line. The rulings are
 * unchanged: lines split on any line break, and the opener is the literal
 * {@code S:random_configs}, ASCII whitespace only, then {@code <}.
 */
class ClsSettingsCompiledPatternContractTest {

    @Test
    void lineBreakSpellingsSplitTheSame() {
        for (String separator : List.of("\n", "\r\n", "\r", "\u000b", "\u000c",
                "\u0085", "\u2028", "\u2029")) {
            ClsSettings settings = ClsSettings.parse(
                    "B:use_custom=false" + separator
                            + "S:screen_config=custom/root" + separator
                            + "I:fps_limit=120" + separator);
            assertFalse(settings.enabled(), "separator " + (int) separator.charAt(0));
            assertEquals("custom/root", settings.root());
            assertEquals(120, settings.fps());
        }
    }

    @Test
    void randomConfigsOpenerRulingsAreUnchanged() {
        for (String opener : List.of("S:random_configs <", "S:random_configs<",
                "S:random_configs\t <", "S:random_configs   <", " S:random_configs < ")) {
            ClsSettings settings = ClsSettings.parse(
                    opener + "\nalpha\nbeta\n>\nI:fps_limit=90");
            assertEquals(List.of("alpha", "beta"), settings.random(), opener);
            assertEquals(90, settings.fps(), opener);
        }
        for (String opener : List.of("S:random_configs", "S:random_configs x<",
                "S:random_configs\u2003<", "s:random_configs <",
                "S:random_configs < extra", "S:random_configs <<")) {
            ClsSettings settings = ClsSettings.parse(opener + "\nI:fps_limit=90");
            assertTrue(settings.random().isEmpty(), opener);
            assertEquals(90, settings.fps(), opener);
        }
        assertThrows(IllegalArgumentException.class,
                () -> ClsSettings.parse("S:random_configs <\nalpha"));
    }

    @Test
    void repeatedParsesAreIdentical() {
        String config = "B:use_custom=false\r\nS:random_configs <\r"
                + "alpha\r\nbeta\n>\nI:fps_limit=120";
        ClsSettings first = ClsSettings.parse(config);
        for (int repeat = 0; repeat < 3; repeat++) {
            assertEquals(first, ClsSettings.parse(config));
        }
        assertEquals(List.of("alpha", "beta"), first.random());
    }
}
