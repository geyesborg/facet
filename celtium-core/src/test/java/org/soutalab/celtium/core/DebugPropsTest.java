package org.soutalab.celtium.core;

import org.junit.jupiter.api.Test;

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

    private static final String NAME = "celtium.debug.debugPropsTest";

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
