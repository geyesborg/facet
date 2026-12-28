package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The absolute {@code size.buffer} form is accumulated in its
 * plain-digit validation scan instead of rescanning with
 * {@code Integer.parseInt}. Values and refusals are unchanged,
 * including the empty/overflow message and a non-digit refusing as
 * not plain even after overflowing digits.
 */
class TextureScaleOverrideAbsoluteSinglePassContractTest {

    @Test
    void plainAbsoluteValuesUnchanged() {
        assertEquals(512, new TextureScaleOverride("512", "256").sizeX);
        assertEquals(256, new TextureScaleOverride("512", "256").sizeY);
        assertEquals(512, new TextureScaleOverride("0000000512", "1").sizeX);
        assertEquals(Integer.MAX_VALUE,
                new TextureScaleOverride("2147483647", "1").sizeX);
        assertEquals(214748364, new TextureScaleOverride("214748364", "1").sizeX);
    }

    @Test
    void emptyAndOverflowKeepParseIntMessage() {
        NumberFormatException empty = assertThrows(NumberFormatException.class,
                () -> new TextureScaleOverride("", "1"));
        assertEquals("For input string: \"\"", empty.getMessage());
        for (String value : new String[] {"2147483648", "9999999999",
                "21474836470", "99999999999999999999999"}) {
            NumberFormatException e = assertThrows(NumberFormatException.class,
                    () -> new TextureScaleOverride(value, "1"), value);
            assertEquals("For input string: \"" + value + "\"", e.getMessage(), value);
        }
    }

    @Test
    void nonDigitRefusesAsNotPlainEvenAfterOverflow() {
        for (String value : new String[] {"+512", "-1", " 512", "512 ",
                "12a", "9999999999x", "٥١٢", "５１２", "1e3"}) {
            NumberFormatException e = assertThrows(NumberFormatException.class,
                    () -> new TextureScaleOverride(value, "1"), value);
            assertTrue(e.getMessage().startsWith("not a plain absolute size: "),
                    value + " -> " + e.getMessage());
        }
    }

    @Test
    void zeroStillRefusesAsNotPositive() {
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("0", "1"));
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("0000", "1"));
    }
}
