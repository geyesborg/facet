package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Canonical format tokens are already upper-case, so upper-casing one
 * for the {@code valueOf} lookup must hand the input back unchanged
 * instead of building a StringBuilder and a fresh String per lookup.
 * Lower/mixed spellings still fold ASCII-only, and Unicode lookalikes
 * stay unfolded so they refuse as unknown exactly as before.
 */
class InternalTextureFormatAsciiUpperNoAllocContractTest {

    @Test
    void alreadyUpperCaseInputIsReturnedUnchanged() {
        String canonical = new String("RGBA16F");
        assertSame(canonical, InternalTextureFormat.asciiUpperCase(canonical));
        String digitsAndUnderscore = new String("R11F_G11F_B10F");
        assertSame(digitsAndUnderscore,
                InternalTextureFormat.asciiUpperCase(digitsAndUnderscore));
        String empty = new String("");
        assertSame(empty, InternalTextureFormat.asciiUpperCase(empty));
    }

    @Test
    void unicodeLookalikesAreNotFolded() {
        String longS = new String("RGBA8_ſNORM");
        assertSame(longS, InternalTextureFormat.asciiUpperCase(longS));
        assertTrue(InternalTextureFormat.fromString(longS).isEmpty());
        assertTrue(InternalTextureFormat.fromString("rgba8ı").isEmpty());
    }

    @Test
    void lowerAndMixedSpellingsStillFold() {
        assertEquals("RGBA16F", InternalTextureFormat.asciiUpperCase("rgba16f"));
        assertEquals("RGBA8_SNORM", InternalTextureFormat.asciiUpperCase("Rgba8_Snorm"));
        assertEquals("RGBA16F", InternalTextureFormat.asciiUpperCase("RGBA16f"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("rgba16f"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("RGBA16F"));
    }

    @Test
    void unknownAndNullAreUnchanged() {
        assertTrue(InternalTextureFormat.fromString("RGBA99F").isEmpty());
        assertTrue(InternalTextureFormat.fromString("").isEmpty());
        assertTrue(InternalTextureFormat.fromString(null).isEmpty());
        assertTrue(InternalTextureFormat.fromString(" rgba16f").isEmpty());
    }
}
