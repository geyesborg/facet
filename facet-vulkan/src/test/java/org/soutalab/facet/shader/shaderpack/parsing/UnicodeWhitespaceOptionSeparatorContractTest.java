package org.soutalab.facet.shader.shaderpack.parsing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * GLSL whitespace is ASCII, but {@code takeSomeWhitespace} gated on
 * {@code Character.isWhitespace} and trimmed with {@code String.trim},
 * which together accept and strip the FS-GS-RS-US controls, so a
 * separator no shader line can write landed as the genuine one
 * between a directive and its option name (and after the name).
 * Em/ideographic forms already refused. Canonical space, tab, VT and
 * FF forms are unchanged.
 */
class UnicodeWhitespaceOptionSeparatorContractTest {

    /** The option name a "#define"-style rest lands, or null when it refuses. */
    private static String landedName(String rest) {
        ParsedString line = new ParsedString(rest);
        if (!line.takeSomeWhitespace()) {
            return null;
        }
        String name = line.takeWord();
        if (name == null) {
            return null;
        }
        line.takeSomeWhitespace();
        return line.isEnd() ? name : null;
    }

    @Test
    void controlSeparatorsAreRefused() {
        assertNull(landedName("\u001cBLOOM"));
        assertNull(landedName("\u001dBLOOM"));
        assertNull(landedName("\u001eBLOOM"));
        assertNull(landedName("\u001fBLOOM"));
        assertNull(landedName(" \u001cBLOOM"));
        assertNull(landedName("\u001c BLOOM"));
    }

    @Test
    void controlTrailingPaddingIsRefused() {
        assertNull(landedName(" BLOOM\u001f"));
        assertNull(landedName(" BLOOM \u001f"));
    }

    @Test
    void unicodeSpaceSeparatorsKeepRefusing() {
        assertNull(landedName("\u2003BLOOM"));
        assertNull(landedName("\u3000BLOOM"));
        assertNull(landedName("\u2028BLOOM"));
        assertFalse(new ParsedString("\u2003BLOOM").takeSomeWhitespace());
    }

    @Test
    void canonicalSeparatorsAreUnchanged() {
        assertEquals("BLOOM", landedName(" BLOOM"));
        assertEquals("BLOOM", landedName("\tBLOOM"));
        assertEquals("BLOOM", landedName("\u000bBLOOM"));
        assertEquals("BLOOM", landedName("\fBLOOM"));
        assertEquals("BLOOM", landedName(" BLOOM "));
        assertTrue(new ParsedString(" BLOOM").takeSomeWhitespace());
        assertFalse(new ParsedString("BLOOM").takeSomeWhitespace());
        assertFalse(new ParsedString("").takeSomeWhitespace());
    }
}
