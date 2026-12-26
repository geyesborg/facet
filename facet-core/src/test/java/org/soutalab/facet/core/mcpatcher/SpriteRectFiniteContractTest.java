package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

/**
 * A sprite rect is normalized atlas UV space. The degenerate check
 * ({@code u1 > u0}, {@code v1 > v0}) already refuses NaN and empty or
 * inverted rects, but an infinite edge passes it, and finite edges at
 * opposite float extremes overflow the width to infinity; either way
 * {@code mapU}/{@code localU} then produce NaN or infinite UVs instead
 * of a point in the atlas. Refuse non-finite rects at construction.
 */
class SpriteRectFiniteContractTest {

    @Test
    void infiniteEdgesRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(0.0f, 0.0f, Float.POSITIVE_INFINITY, 1.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(Float.NEGATIVE_INFINITY, 0.0f, 1.0f, 1.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(0.0f, 0.0f, 1.0f, Float.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(0.0f, Float.NEGATIVE_INFINITY, 1.0f, 1.0f));
    }

    @Test
    void overflowingSpanRefused() {
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(-Float.MAX_VALUE, 0.0f, Float.MAX_VALUE, 1.0f));
        assertThrows(IllegalArgumentException.class,
                () -> new SpriteRect(0.0f, -Float.MAX_VALUE, 1.0f, Float.MAX_VALUE));
    }

    @Test
    void finiteRectStillMapsAndInverts() {
        SpriteRect rect = new SpriteRect(0.25f, 0.5f, 0.75f, 1.0f);
        assertEquals(0.5f, rect.mapU(0.5f));
        assertEquals(0.75f, rect.mapV(0.5f));
        assertEquals(0.5f, rect.localU(0.5f));
        assertEquals(0.5f, rect.localV(0.75f));
        // Degenerate and NaN rects stay refused, as before.
        assertThrows(IllegalArgumentException.class, () -> new SpriteRect(0.5f, 0.0f, 0.5f, 1.0f));
        assertThrows(IllegalArgumentException.class, () -> new SpriteRect(Float.NaN, 0.0f, 1.0f, 1.0f));
    }
}
