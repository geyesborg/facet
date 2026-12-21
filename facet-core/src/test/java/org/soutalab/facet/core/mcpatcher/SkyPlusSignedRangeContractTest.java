package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Custom Sky {@code heights=}/{@code days=} ends are plain digits, a
 * negative height end only as {@code -N} or {@code (-N)}; a plus-signed
 * or signed-zero end is an invalid token like other malformed forms,
 * instead of landing as the plain form. Mirrors CTM {@code heights=}.
 */
class SkyPlusSignedRangeContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parse(String extra) throws IOException {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void plusSignedAndSignedZeroHeightsRejectAlone() throws IOException {
        assertFalse(parse("heights=+64\n").isValid());
        assertFalse(parse("heights=-0\n").isValid());
        assertFalse(parse("heights=-00\n").isValid());
    }

    @Test
    void plusSignedAndSignedZeroRangeEndsAreInvalidTokens() throws IOException {
        assertFalse(parse("heights=+64-+128\n").isValid());
        assertFalse(parse("heights=0-+64\n").isValid());
        assertFalse(parse("heights=-00-5\n").isValid());
        assertFalse(parse("days=+1-+3\n").isValid());
        assertFalse(parse("days=-0\n").isValid());
        // Beside a valid token it only warns and is ignored, like other
        // malformed heights= tokens; it must not land as a range.
        SkyLayer.ParseResult mixed = parse("heights=+64-+128 0-16\n");
        assertTrue(mixed.isValid());
        assertEquals(List.of(new SkyLayer.IntRange(0, 16)), mixed.layer().heights());
    }

    @Test
    void plainNegativeAndParenthesisedFormsUnchanged() throws IOException {
        assertEquals(List.of(new SkyLayer.IntRange(64, 64)),
                parse("heights=64\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(0, 64)),
                parse("heights=0-64\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(-64, -1)),
                parse("heights=(-64)-(-1)\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(-3, 0)),
                parse("heights=(-3)-0\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(1, 3)),
                parse("days=1-3\n").layer().days());
    }

    @Test
    void parenthesisedNonNegativeStillInvalid() throws IOException {
        assertFalse(parse("heights=(64)\n").isValid());
        assertFalse(parse("heights=(+64)\n").isValid());
        assertFalse(parse("heights=(-0)\n").isValid());
    }
}
