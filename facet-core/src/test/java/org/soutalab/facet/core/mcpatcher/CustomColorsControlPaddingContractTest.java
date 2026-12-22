package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * {@code String.trim} strips every control at or below space, so a
 * sky/fog colour padded with one - a properties unicode escape decodes
 * to it - landed as the genuine hex colour. Properties whitespace is
 * ASCII: only space/tab/CR/LF/VT/FF strip now, and control padding is
 * garbled like any other bad hex.
 */
class CustomColorsControlPaddingContractTest {

    @Test
    void controlPaddedSkyAndFogColoursAreGarbled() {
        CustomColors colours = CustomColors.parse(McPatcherProperties.parse(
                "sky=\\u0001FF0000\nfog=00FF00\\u001f\n"));
        assertNull(colours.sky(), "SOH-padded sky colour must not land");
        assertNull(colours.fog(), "US-padded fog colour must not land");
        assertTrue(colours.isEmpty(), "no genuine colour was declared");
        assertEquals(java.util.List.of("sky", "fog"), colours.unsupportedKeys(),
                "the keys stay recorded unsupported either way");
    }

    @Test
    void canonicalColoursUnchanged() {
        CustomColors colours = CustomColors.parse(McPatcherProperties.parse(
                "sky=FF0000 \nfog=#00FF00\n"));
        assertEquals(0xFF0000, colours.sky());
        assertEquals(0x00FF00, colours.fog());
        CustomColors vt = CustomColors.parse(McPatcherProperties.parse(
                "sky=\\u000b0000FF\n"));
        assertEquals(0x0000FF, vt.sky(), "VT is ASCII whitespace and still strips");
    }
}
