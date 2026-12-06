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
        float sizeAdd) {}
