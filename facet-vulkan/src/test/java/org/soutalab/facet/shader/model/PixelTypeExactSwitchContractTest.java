package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 267 under #1822: {@code PixelType.fromString} resolved
 * names with {@code valueOf} inside a try/catch, so every mistyped
 * pack spelling threw and caught an {@code IllegalArgumentException}
 * before being refused. The exact switch refuses without throwing;
 * canonical names, every other spelling, and null behave as before.
 */
class PixelTypeExactSwitchContractTest {

    @Test
    void everyCanonicalNameResolvesToItself() {
        for (PixelType type : PixelType.values()) {
            assertEquals(Optional.of(type),
                    PixelType.fromString(type.name()));
        }
        assertEquals(Optional.of(PixelType.BYTE),
                PixelType.fromString("BYTE"));
        assertEquals(Optional.of(PixelType.UNSIGNED_INT_5_9_9_9_REV),
                PixelType.fromString("UNSIGNED_INT_5_9_9_9_REV"));
    }

    @Test
    void nonCanonicalSpellingsStayEmpty() {
        for (String name : new String[] {
                "byte", "Byte", "UNSIGNED_BYTE_3_3_3", "FLOAT_",
                " FLOAT", "FLOAT ", "", "FLOAT\n",
                // Unicode lookalikes never fold onto a canonical name:
                // dotless i in UNSIGNED_INT, fullwidth F.
                "UNS\u0131GNED_INT", "\uFF26LOAT"}) {
            assertTrue(PixelType.fromString(name).isEmpty(), name);
        }
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> PixelType.fromString(null));
    }
}
