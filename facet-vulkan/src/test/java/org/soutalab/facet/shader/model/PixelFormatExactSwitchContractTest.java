package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 266 under #1822: {@code PixelFormat.fromString} resolved
 * names with {@code valueOf} inside a try/catch, so every mistyped
 * pack spelling threw and caught an {@code IllegalArgumentException}
 * before being refused. The exact switch refuses without throwing;
 * canonical names, every other spelling, and null behave as before.
 */
class PixelFormatExactSwitchContractTest {

    @Test
    void everyCanonicalNameResolvesToItself() {
        for (PixelFormat format : PixelFormat.values()) {
            assertEquals(Optional.of(format),
                    PixelFormat.fromString(format.name()));
        }
        assertEquals(Optional.of(PixelFormat.RED),
                PixelFormat.fromString("RED"));
        assertEquals(Optional.of(PixelFormat.BGRA_INTEGER),
                PixelFormat.fromString("BGRA_INTEGER"));
    }

    @Test
    void nonCanonicalSpellingsStayEmpty() {
        for (String name : new String[] {
                "red", "Red", "RGBA8", "RGB_INTEGER_",
                " RGBA", "RGBA ", "", "RGBA\n",
                // Unicode lookalikes never fold onto a canonical name:
                // dotless i in RED_INTEGER, fullwidth R.
                "RED_\u0131NTEGER", "\uFF32GBA"}) {
            assertTrue(PixelFormat.fromString(name).isEmpty(), name);
        }
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> PixelFormat.fromString(null));
    }
}
