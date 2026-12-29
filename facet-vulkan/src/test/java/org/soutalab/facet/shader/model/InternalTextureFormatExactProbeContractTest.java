package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;
import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Second-round perf audit, seat 270: {@code fromString} probed the
 * 58-case switch only after an ASCII-upper scan of every token, and a
 * lower/mixed spelling paid for a StringBuilder fold. Canonical
 * spellings now resolve on the exact probe with no scan; only a miss
 * folds (one char[] copy), and an unchanged fold refuses without a
 * second probe. Case, Unicode, padded and null rulings are unchanged.
 */
class InternalTextureFormatExactProbeContractTest {

    @Test
    void exactProbeResolvesOnlyCanonicalSpellings() {
        for (InternalTextureFormat format : InternalTextureFormat.values()) {
            assertEquals(format,
                    InternalTextureFormat.exactFormat(format.name()));
            assertNull(InternalTextureFormat.exactFormat(
                    format.name().toLowerCase(Locale.ROOT)));
        }
        assertNull(InternalTextureFormat.exactFormat("SRGB8_ALPHA8"));
        assertNull(InternalTextureFormat.exactFormat(""));
    }

    @Test
    void everySpellingStillResolvesThroughFromString() {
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
    void unknownUnicodePaddedAndNullStayEmpty() {
        for (String name : new String[] {
                "SRGB8_ALPHA8", "DEPTH24_STENCIL8", "RGBA99F", "",
                " RGBA16F", "RGBA16F ", "R8_ſNORM", "R8ı",
                "rgba8ı", "garbage"}) {
            assertTrue(InternalTextureFormat.fromString(name).isEmpty(),
                    name);
        }
        assertTrue(InternalTextureFormat.fromString(null).isEmpty());
    }
}
