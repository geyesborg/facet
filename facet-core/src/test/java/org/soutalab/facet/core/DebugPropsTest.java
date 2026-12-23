package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The boolean -D switch grammar (forge-flag-parse-fix, 2026-11-30): the legs
 * arm switches with =1 and =true interchangeably, so both spellings must read
 * as on for every switch that resolves through {@link DebugProps}. Before this
 * contract existed the tree's dominant read was {@link Boolean#getBoolean},
 * which reads 1 as false, and a leg ran two full runs with its probe gated off
 * in silence (COMPAT-LT-PATH-DISCRIM-2026-11-30).
 */
class DebugPropsTest {

    private static final String NAME = "facet.debug.debugPropsTest";

    @Test
    void oneAndTrueBothArm() {
        assertTrue(DebugProps.parse("1", false), "the leg spelling 1 arms");
        assertTrue(DebugProps.parse("true", false), "true arms");
        assertTrue(DebugProps.parse("TRUE", false), "case does not matter for true");
        assertTrue(DebugProps.parse("True", false), "case does not matter for true");
    }

    @Test
    void zeroAndFalseBothDisarm() {
        assertFalse(DebugProps.parse("0", true), "0 disarms even a default-on switch");
        assertFalse(DebugProps.parse("false", true), "false disarms");
        assertFalse(DebugProps.parse("FALSE", true), "case does not matter for false");
    }

    @Test
    void unsetAndUnrecognisedResolveToTheDefault() {
        assertFalse(DebugProps.parse(null, false), "unset keeps a default-off switch off");
        assertTrue(DebugProps.parse(null, true), "unset keeps a default-on switch on");
        assertFalse(DebugProps.parse("", false), "empty is unrecognised, not an arm");
        assertTrue(DebugProps.parse("", true), "empty resolves to the default");
        assertFalse(DebugProps.parse("yes", false), "unrecognised resolves to the default");
        assertTrue(DebugProps.parse("off", true),
                "off is not part of this grammar; the patch kill switches own that spelling");
    }

    @Test
    void surroundingWhitespaceIsIgnored() {
        assertTrue(DebugProps.parse(" 1 ", false), "a padded 1 still arms");
        assertFalse(DebugProps.parse(" false ", true), "a padded false still disarms");
    }

    @Test
    void integerKeepsTheGetIntegerDecodeGrammar() {
        assertEquals(64, DebugProps.parseInt("64", 16), "decimal");
        assertEquals(64, DebugProps.parseInt("+64", 16), "leading plus");
        assertEquals(-5, DebugProps.parseInt("-5", 16), "negative still parses; clamping is the caller's seat");
        assertEquals(64, DebugProps.parseInt("0x40", 16), "0x hex, as Integer.getInteger read it");
        assertEquals(64, DebugProps.parseInt("#40", 16), "# hex, as Integer.getInteger read it");
        assertEquals(64, DebugProps.parseInt("0100", 16), "leading-0 octal, as Integer.getInteger read it");
        assertEquals(-16, DebugProps.parseInt("-0x10", 16), "signed hex");
    }

    @Test
    void paddedIntegerIsTheValueAskedFor() {
        assertEquals(0, DebugProps.parseInt(" 0 ", 16),
                "a padded 0 silences bounded tags instead of silently keeping 16");
        assertEquals(64, DebugProps.parseInt("\t64\n", 16), "tab/newline pad");
        assertEquals(64, DebugProps.parseInt("\u000b64\f", 16), "VT/FF are switch whitespace, as for booleans");
        assertEquals(0, DebugProps.parseInt(" -0x0 ", 16), "padded signed hex");
    }

    @Test
    void unsetAndUnrecognisedIntegerResolvesToTheDefault() {
        assertEquals(16, DebugProps.parseInt(null, 16), "unset");
        assertEquals(16, DebugProps.parseInt("", 16), "empty");
        assertEquals(16, DebugProps.parseInt("   ", 16), "whitespace only");
        assertEquals(16, DebugProps.parseInt("64x", 16), "trailing garbage");
        assertEquals(16, DebugProps.parseInt("0x", 16), "hex prefix with no digits");
        assertEquals(16, DebugProps.parseInt("99999999999999999999", 16), "out of range");
        assertEquals(16, DebugProps.parseInt("\u000164", 16), "a control pad is not switch whitespace");
        assertEquals(16, DebugProps.parseInt("\u00a064", 16), "a NBSP pad is not switch whitespace");
        assertEquals(16, DebugProps.parseInt("\u200364", 16), "an em-space pad is not switch whitespace");
    }

    @Test
    void integerReadsTheNamedProperty() {
        String previous = System.getProperty(NAME);
        try {
            System.clearProperty(NAME);
            assertEquals(16, DebugProps.integer(NAME, 16), "unset reads the default");
            System.setProperty(NAME, " 0 ");
            assertEquals(0, DebugProps.integer(NAME, 16), "padded 0 through the named read");
            System.setProperty(NAME, "64");
            assertEquals(64, DebugProps.integer(NAME, 16), "canonical value through the named read");
        } finally {
            if (previous == null) {
                System.clearProperty(NAME);
            } else {
                System.setProperty(NAME, previous);
            }
        }
    }

    @Test
    void boolReadsTheNamedProperty() {
        String previous = System.getProperty(NAME);
        try {
            System.clearProperty(NAME);
            assertFalse(DebugProps.bool(NAME), "unset reads off under the off default");
            assertTrue(DebugProps.bool(NAME, true), "unset reads on under the on default");
            System.setProperty(NAME, "1");
            assertTrue(DebugProps.bool(NAME), "1 arms through the named read");
            System.setProperty(NAME, "true");
            assertTrue(DebugProps.bool(NAME), "true arms through the named read");
            System.setProperty(NAME, "0");
            assertFalse(DebugProps.bool(NAME, true), "0 disarms through the named read");
        } finally {
            if (previous == null) {
                System.clearProperty(NAME);
            } else {
                System.setProperty(NAME, previous);
            }
        }
    }
}
