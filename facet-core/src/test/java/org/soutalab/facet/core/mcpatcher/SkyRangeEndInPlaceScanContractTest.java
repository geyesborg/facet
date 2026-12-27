package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Custom Sky {@code heights=}/{@code days=} range ends are scanned by
 * bounds in the token instead of being cut out with substring (and
 * copied again for a parenthesised or negative end) on every pack
 * load. The rulings are the old substring form's exactly: plain and
 * leading-zero ends land, a negative end lands only as {@code -N} or
 * (heights only) {@code (-N)}, and plus-signed, signed-zero,
 * parenthesised non-negative, empty, overflowing and non-ASCII-digit
 * ends are invalid tokens.
 */
class SkyRangeEndInPlaceScanContractTest {

    private static final String G5_PATH = "assets/minecraft/optifine/sky/world0/sky1.properties";
    private static final String BASE =
            "startFadeIn=6:00\nendFadeIn=7:00\nendFadeOut=18:00\n";

    private static SkyLayer.ParseResult parse(String extra) throws IOException {
        return SkyLayer.parse(McPatcherProperties.parse(BASE + extra),
                G5_PATH, SkyLayer.Profile.OPTIFINE_G5);
    }

    @Test
    void plainNegativeAndParenthesisedEndsLand() throws IOException {
        assertEquals(List.of(new SkyLayer.IntRange(0, 64),
                        new SkyLayer.IntRange(-64, -1),
                        new SkyLayer.IntRange(7, 7)),
                parse("heights=0-64 (-64)-(-1) 007\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(-3, -3)),
                parse("heights=(-3)\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(-64, -1)),
                parse("heights=-64--1\n").layer().heights());
        assertEquals(List.of(new SkyLayer.IntRange(1, 3),
                        new SkyLayer.IntRange(-2, 2)),
                parse("days=1-3 -2-2\n").layer().days());
        assertEquals(List.of(new SkyLayer.IntRange(Integer.MIN_VALUE, Integer.MAX_VALUE)),
                parse("heights=-2147483648-2147483647\n").layer().heights());
    }

    @Test
    void garbledEndsAreInvalidTokens() throws IOException {
        assertFalse(parse("heights=+64-128\n").isValid());
        assertFalse(parse("heights=0-+64\n").isValid());
        assertFalse(parse("heights=-0-5\n").isValid());
        assertFalse(parse("heights=(64)-128\n").isValid());
        assertFalse(parse("heights=0-(64)\n").isValid());
        assertFalse(parse("heights=(-0)\n").isValid());
        assertFalse(parse("heights=0-\n").isValid());
        assertFalse(parse("heights=-5-\n").isValid());
        assertFalse(parse("heights=0-2147483648\n").isValid());
        assertFalse(parse("heights=-2147483649-0\n").isValid());
        // Fullwidth digits are not plain ASCII digits.
        assertFalse(parse("heights=０-６４\n").isValid());
        assertFalse(parse("days=(-1)-2\n").isValid());
        // Beside a valid token a garbled end only warns and is
        // ignored, like other malformed heights= tokens.
        SkyLayer.ParseResult mixed = parse("heights=(64)-128 0-16\n");
        assertTrue(mixed.isValid());
        assertEquals(List.of(new SkyLayer.IntRange(0, 16)), mixed.layer().heights());
    }
}
