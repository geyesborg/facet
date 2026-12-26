package org.soutalab.facet.shader.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;

import org.junit.jupiter.api.Test;

/**
 * Perf seat 265 under #1822: {@code TextureType.fromString} resolved
 * names with {@code valueOf} inside a try/catch, so every mistyped
 * pack spelling threw and caught an {@code IllegalArgumentException}
 * before being refused. The exact switch refuses without throwing;
 * canonical names, every other spelling, and null behave as before.
 */
class TextureTypeExactSwitchContractTest {

    @Test
    void everyCanonicalNameResolvesToItself() {
        for (TextureType type : TextureType.values()) {
            assertEquals(Optional.of(type), TextureType.fromString(type.name()));
        }
        assertEquals(Optional.of(TextureType.TEXTURE_1D),
                TextureType.fromString("TEXTURE_1D"));
        assertEquals(Optional.of(TextureType.TEXTURE_RECTANGLE),
                TextureType.fromString("TEXTURE_RECTANGLE"));
    }

    @Test
    void nonCanonicalSpellingsStayEmpty() {
        for (String name : new String[] {
                "texture_2d", "Texture_2D", "TEXTURE2D", "TEXTURE_4D",
                " TEXTURE_2D", "TEXTURE_2D ", "", "TEXTURE_2D\n",
                // Unicode lookalikes never fold onto a canonical name.
                "TEXTURE_2\uFF24", "T\uFF25XTURE_2D"}) {
            assertTrue(TextureType.fromString(name).isEmpty(), name);
        }
    }

    @Test
    void nullStillThrows() {
        assertThrows(NullPointerException.class,
                () -> TextureType.fromString(null));
    }
}
