package org.soutalab.facet.core.cem;

/**
 * Immutable value representation of one sprite entry in a CEM part (after {@code invertAxis}
 * adjustment).
 */
public record CemSprite(
        int textureOffsetU,
        int textureOffsetV,
        float x,
        float y,
        float z,
        float width,
        float height,
        float depth,
        float sizeAdd) {

    public CemSprite {
        // As in CemBox: the invertAxis adjustment can overflow two finite parser
        // inputs to Infinity, and a directly built sprite bypasses the parser.
        requireFinite("x", x);
        requireFinite("y", y);
        requireFinite("z", z);
        requireFinite("width", width);
        requireFinite("height", height);
        requireFinite("depth", depth);
        requireFinite("sizeAdd", sizeAdd);
    }

    private static void requireFinite(String field, float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(
                    "CemSprite " + field + " must be finite: " + value);
        }
    }
}
