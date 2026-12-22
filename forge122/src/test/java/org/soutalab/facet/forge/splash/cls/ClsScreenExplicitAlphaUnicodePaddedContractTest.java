package org.soutalab.facet.forge.splash.cls;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * A Unicode or separator-padded 8-digit hex colour does not count as
 * explicit alpha, instead of {@code String.strip} removing the pad so
 * the padded colour is accepted canonical.
 */
class ClsScreenExplicitAlphaUnicodePaddedContractTest {

    @Test
    void unicodeAndSeparatorPaddedColoursAreNotExplicitAlpha() {
        for (String colour : List.of(
                "\u20030x80ff0000", "0x80ff0000\u2003", "\u001c0x80ff0000",
                "0x80ff0000\u001d", "\u20030x80_ff_00_00")) {
            assertFalse(ClsScreen.explicitAlpha(colour), colour);
        }
    }

    @Test
    void canonicalAndAsciiPaddedColoursAreUnchanged() {
        assertTrue(ClsScreen.explicitAlpha("0x80ff0000"));
        assertTrue(ClsScreen.explicitAlpha("0X80FF0000"));
        assertTrue(ClsScreen.explicitAlpha("0x80_ff_00_00"));
        assertTrue(ClsScreen.explicitAlpha(" \t0x80ff0000\u000b\f\r"));
        assertFalse(ClsScreen.explicitAlpha("0xff0000"));
        assertFalse(ClsScreen.explicitAlpha(""));
        assertFalse(ClsScreen.explicitAlpha(" \t"));
    }
}
