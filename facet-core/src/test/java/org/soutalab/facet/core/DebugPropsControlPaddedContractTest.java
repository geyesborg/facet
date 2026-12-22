package org.soutalab.facet.core;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded switch value ({@code -Dfacet.x=\u001ctrue}) is not
 * the canonical spelling: switch whitespace is ASCII, so it reads
 * unrecognised and resolves to the default like an em-space pad,
 * instead of arming or disarming through {@code String.trim}.
 */
class DebugPropsControlPaddedContractTest {

    @Test
    void controlPaddedValuesResolveToTheDefault() {
        assertFalse(DebugProps.parse("\u001ctrue", false));
        assertFalse(DebugProps.parse("1\u001d", false));
        assertFalse(DebugProps.parse("\u0001TRUE", false));
        assertTrue(DebugProps.parse("\u001cfalse", true));
        assertTrue(DebugProps.parse("0\u001f", true));
        assertFalse(DebugProps.parse("\u2003true", false));
        assertTrue(DebugProps.parse("false\u2003", true));
    }

    @Test
    void canonicalAndAsciiPaddedAreUnchanged() {
        assertTrue(DebugProps.parse("1", false));
        assertTrue(DebugProps.parse("true", false));
        assertTrue(DebugProps.parse("TRUE", false));
        assertFalse(DebugProps.parse("0", true));
        assertFalse(DebugProps.parse("false", true));
        assertTrue(DebugProps.parse(" 1 ", false));
        assertFalse(DebugProps.parse("\tfalse\r\n", true));
        assertTrue(DebugProps.parse("\u000btrue\f", false));
        assertFalse(DebugProps.parse(null, false));
        assertTrue(DebugProps.parse(null, true));
        assertFalse(DebugProps.parse("yes", false));
        assertTrue(DebugProps.parse("", true));
    }
}
