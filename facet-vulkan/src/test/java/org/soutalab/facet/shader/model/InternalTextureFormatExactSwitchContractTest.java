package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 270 under #1822: {@code InternalTextureFormat.fromString}
 * resolved names with {@code valueOf} inside a try/catch, so every
 * mistyped pack spelling threw and caught an
 * {@code IllegalArgumentException} before being refused. The exact
 * switch on the ASCII-uppered token refuses without throwing;
 * canonical, lower/mixed-case, padded, Unicode and null behaviour
 * are unchanged.
 */
class InternalTextureFormatExactSwitchContractTest {

    @Test
    void everyCanonicalAndCaseVariantResolves() {
        for (InternalTextureFormat format : InternalTextureFormat.values()) {
            assertEquals(Optional.of(format),
                    InternalTextureFormat.fromString(format.name()));
            assertEquals(Optional.of(format), InternalTextureFormat
                    .fromString(format.name().toLowerCase(Locale.ROOT)));
        }
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("Rgba16F"));
        assertEquals(Optional.of(InternalTextureFormat.R11F_G11F_B10F),
                InternalTextureFormat.fromString("r11f_g11f_b10f"));
    }

    @Test
    void unknownSpellingsStayEmpty() {
        for (String name : new String[] {
                "RGBA99F", "RGBA16F_", " RGBA16F", "RGBA16F ", "",
                "RGBA 16F", "RGB", "SRGB8_ALPHA8",
                // Unicode lookalikes never fold onto a canonical name:
                // long s in R8_SNORM, dotless i in R8I.
                "R8_\u017fNORM", "R8\u0131"}) {
            assertTrue(InternalTextureFormat.fromString(name).isEmpty(), name);
        }
    }

    @Test
    void nullStaysEmpty() {
        assertTrue(InternalTextureFormat.fromString(null).isEmpty());
    }
}
