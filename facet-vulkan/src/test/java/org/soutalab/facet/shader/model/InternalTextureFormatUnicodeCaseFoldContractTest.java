package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Format names are ASCII: a Unicode case-fold spelling refuses as unknown
 * like any mistyped format, instead of landing as the canonical format
 * because {@code String.toUpperCase} folded it. ASCII spellings in any
 * case still resolve.
 */
class InternalTextureFormatUnicodeCaseFoldContractTest {

    @Test
    void unicodeCaseFoldSpellingsRefuse() {
        assertTrue(InternalTextureFormat.fromString("rgba8_ſnorm").isEmpty());
        assertTrue(InternalTextureFormat.fromString("RGBA8_ſNORM").isEmpty());
        assertTrue(InternalTextureFormat.fromString("rgba8ı").isEmpty());
        assertTrue(InternalTextureFormat.fromString("r16ı").isEmpty());
    }

    @Test
    void asciiSpellingsStillResolve() {
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("RGBA16F"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("rgba16f"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA8_SNORM),
                InternalTextureFormat.fromString("Rgba8_Snorm"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA8I),
                InternalTextureFormat.fromString("rgba8i"));
        assertEquals(Optional.of(InternalTextureFormat.R11F_G11F_B10F),
                InternalTextureFormat.fromString("r11f_g11f_b10f"));
    }

    @Test
    void garbageStillRefuses() {
        assertTrue(InternalTextureFormat.fromString("sometimes").isEmpty());
        assertTrue(InternalTextureFormat.fromString("").isEmpty());
        assertTrue(InternalTextureFormat.fromString(null).isEmpty());
        assertTrue(InternalTextureFormat.fromString(" rgba16f").isEmpty());
    }
}
