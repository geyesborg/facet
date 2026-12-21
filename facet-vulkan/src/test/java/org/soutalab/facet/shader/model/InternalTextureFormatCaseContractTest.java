package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Format tokens are fixed known names. {@code GAUX4FORMAT} and the
 * {@code shaders.properties} texture entries already recognise them in any
 * case, but the const-directive seat ({@code const int colortex0Format =
 * rgba16f;}, likewise {@code shadowcolor0Format}) went through
 * {@link InternalTextureFormat#fromString} exact-match, so a lower/mixed-case
 * format was warned about as unrecognized and the buffer kept the default
 * format.
 */
class InternalTextureFormatCaseContractTest {

    @Test
    void lowerAndMixedCaseFormatsAreRecognised() {
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("rgba16f"));
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("Rgba16F"));
        assertEquals(Optional.of(InternalTextureFormat.RGB10_A2),
                InternalTextureFormat.fromString("rgb10_a2"));
        assertEquals(Optional.of(InternalTextureFormat.R11F_G11F_B10F),
                InternalTextureFormat.fromString("r11f_g11f_b10f"));
    }

    @Test
    void canonicalAndUnknownFormatsAreUnchanged() {
        assertEquals(Optional.of(InternalTextureFormat.RGBA16F),
                InternalTextureFormat.fromString("RGBA16F"));
        assertTrue(InternalTextureFormat.fromString("RGBA99F").isEmpty());
        assertTrue(InternalTextureFormat.fromString("").isEmpty());
        assertTrue(InternalTextureFormat.fromString(null).isEmpty());
    }
}
