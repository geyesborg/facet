package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * {@code size.buffer} sizes are plain numbers, but the parsers accepted
 * Java spellings as canonical: {@code Float.parseFloat} takes hex
 * floats ({@code 0x1.0p1}), an {@code f}/{@code d} suffix
 * ({@code 0.5f}) and a leading {@code +}, and {@code Integer.parseInt}
 * takes {@code +512}. Those spellings refuse like other garbled
 * values; plain decimal and integer forms are unchanged.
 */
class TextureScaleOverrideNumericSpellingContractTest {

    @Test
    void javaNumericSpellingsRefuse() {
        for (String value : new String[] {"0x1.0p1", "0.5f", "0.5d", "+0.5", "-0.5"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new TextureScaleOverride(value, "1.0"), value);
            assertThrows(IllegalArgumentException.class,
                    () -> new TextureScaleOverride("1.0", value), value);
        }
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("+512", "512"), "+512");
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("512", "+256"), "+256");
    }

    @Test
    void plainFormsUnchanged() {
        TextureScaleOverride relative = new TextureScaleOverride("0.5", " 1.0 ");
        assertTrue(relative.isXRelative && relative.isYRelative);
        assertEquals(0.5f, relative.relativeX);
        assertEquals(1.0f, relative.relativeY);

        TextureScaleOverride dotted = new TextureScaleOverride(".5", "5.");
        assertEquals(0.5f, dotted.relativeX);
        assertEquals(5.0f, dotted.relativeY);

        TextureScaleOverride exponent = new TextureScaleOverride("1.0e1", "2.5E-1");
        assertEquals(10.0f, exponent.relativeX);
        assertEquals(0.25f, exponent.relativeY);

        TextureScaleOverride absolute = new TextureScaleOverride("512", "256");
        assertEquals(512, absolute.sizeX);
        assertEquals(256, absolute.sizeY);
    }
}
