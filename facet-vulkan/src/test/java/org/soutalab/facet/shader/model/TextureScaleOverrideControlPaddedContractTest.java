package org.soutalab.facet.shader.model;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A control-padded relative {@code size.buffer} value must refuse like the
 * integer form and an em-space pad already do: {@code Float.parseFloat}
 * trims every control at or below space itself, so the pad used to land
 * as the canonical relative size.
 */
class TextureScaleOverrideControlPaddedContractTest {

    @Test
    void controlPaddedRelativeSizeRefuses() {
        for (String pad : new String[] {"\u001c", "\u001d", "\u001e", "\u001f", "\u0001"}) {
            assertThrows(IllegalArgumentException.class,
                    () -> new TextureScaleOverride(pad + "0.5", "1.0"), "x pad");
            assertThrows(IllegalArgumentException.class,
                    () -> new TextureScaleOverride("1.0", "0.5" + pad), "y pad");
        }
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("\u20030.5", "1.0"), "em-space pad");
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("\u001c512", "512"), "integer pad");
    }

    @Test
    void canonicalFormsUnchanged() {
        TextureScaleOverride relative = new TextureScaleOverride("0.5", " 1.0 ");
        assertTrue(relative.isXRelative && relative.isYRelative);
        assertEquals(0.5f, relative.relativeX);
        assertEquals(1.0f, relative.relativeY);
        TextureScaleOverride absolute = new TextureScaleOverride("512", "256");
        assertEquals(512, absolute.sizeX);
        assertEquals(256, absolute.sizeY);
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("0.0", "1.0"), "zero");
        assertThrows(IllegalArgumentException.class,
                () -> new TextureScaleOverride("-0.5", "1.0"), "negative");
    }
}
