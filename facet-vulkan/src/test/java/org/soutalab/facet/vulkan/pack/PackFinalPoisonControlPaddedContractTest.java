package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Property whitespace is ASCII: a control-padded
 * {@code facet.vulkan.packFinalPoison} colour is malformed and disables
 * the poison like an em-space pad already does, instead of enabling the
 * canonical colour because {@code String.trim} removed the pad.
 */
class PackFinalPoisonControlPaddedContractTest {

    @Test
    void controlPaddedColoursDisableThePoison() {
        assertFalse(PackFinalPoison.parse("\u001cFFFF00FF").enabled());
        assertFalse(PackFinalPoison.parse("FFFF00FF\u001d").enabled());
        assertFalse(PackFinalPoison.parse("\u0001FFFF00FF\u0001").enabled());
        assertFalse(PackFinalPoison.parse(" \u001cFFFF00FF ").enabled());
    }

    @Test
    void unicodePaddedColoursStillDisable() {
        assertFalse(PackFinalPoison.parse("\u2003FFFF00FF").enabled());
        assertFalse(PackFinalPoison.parse("FFFF00FF\u2003").enabled());
    }

    @Test
    void canonicalAsciiPaddedAndMalformedAreUnchanged() {
        assertTrue(PackFinalPoison.parse("FFFF00FF").enabled());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("FFFF00FF").argb());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("ffff00ff").argb());
        assertEquals(0xFFFF00FF, PackFinalPoison.parse("  FFFF00FF  ").argb());
        assertEquals(0x80112233, PackFinalPoison.parse("\t80112233\n").argb());
        assertEquals(0x80112233, PackFinalPoison.parse("\u000b80112233\u000c").argb());
        assertFalse(PackFinalPoison.parse("FF00FF").enabled());
        assertFalse(PackFinalPoison.parse("junkjunk").enabled());
        assertFalse(PackFinalPoison.parse("").enabled());
        assertFalse(PackFinalPoison.parse("   ").enabled());
        assertFalse(PackFinalPoison.parse(null).enabled());
    }
}
