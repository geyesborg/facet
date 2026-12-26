package org.soutalab.facet.core.mcpatcher;

/**
 * A sprite's rectangle in the block atlas, in normalized atlas UV
 * space. This is the consumer-side notion of "atlas resolution": a
 * {@link TileRef} names a texture, the atlas builder (outside this
 * seat) assigns it a rect, and the face-UV rewriter maps a face's
 * local UVs into that rect.
 */
public record SpriteRect(float u0, float v0, float u1, float v1) {

    public SpriteRect {
        if (!Float.isFinite(u0) || !Float.isFinite(v0)
                || !Float.isFinite(u1) || !Float.isFinite(v1)
                || !Float.isFinite(u1 - u0) || !Float.isFinite(v1 - v0)) {
            throw new IllegalArgumentException(
                    "non-finite sprite rect (" + u0 + ", " + v0 + ")-(" + u1 + ", " + v1 + ")");
        }
        if (!(u1 > u0) || !(v1 > v0)) {
            throw new IllegalArgumentException(
                    "degenerate sprite rect (" + u0 + "," + v0 + ")-(" + u1 + "," + v1 + ")");
        }
    }

    /** Maps a unit-square local UV into this rect. */
    public float mapU(float localU) {
        return u0 + localU * (u1 - u0);
    }

    public float mapV(float localV) {
        return v0 + localV * (v1 - v0);
    }

    /** Local U of an atlas-space U inside this rect (inverse of {@link #mapU}). */
    public float localU(float atlasU) {
        return (atlasU - u0) / (u1 - u0);
    }

    public float localV(float atlasV) {
        return (atlasV - v0) / (v1 - v0);
    }
}
