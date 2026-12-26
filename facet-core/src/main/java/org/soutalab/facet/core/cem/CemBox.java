package org.soutalab.facet.core.cem;

/**
 * Immutable value representation of one box in a CEM part, supporting both {@code textureOffset}
 * (where width/height/depth are cast to integer per G5) and per-face UV rectangles (where
 * dimensions stay float). Coordinates are stored after {@code invertAxis} adjustment.
 */
public record CemBox(
        float x,
        float y,
        float z,
        float width,
        float height,
        float depth,
        float sizeAdd,
        boolean perFaceUv,
        int textureOffsetU,
        int textureOffsetV,
        FaceUvs faceUvs,
        boolean mirrorU,
        boolean mirrorV) {

    public CemBox {
        // The parser refuses non-finite JSON numbers, but the invertAxis adjustment
        // (-coordinate - size) can overflow two finite inputs to Infinity, and a
        // directly built box bypasses the parser entirely. Freeze only geometry that
        // can actually be placed, in the mode its face UVs describe.
        requireFinite("x", x);
        requireFinite("y", y);
        requireFinite("z", z);
        requireFinite("width", width);
        requireFinite("height", height);
        requireFinite("depth", depth);
        requireFinite("sizeAdd", sizeAdd);
        if (perFaceUv != (faceUvs != null)) {
            throw new IllegalArgumentException(
                    "CemBox perFaceUv=" + perFaceUv + " disagrees with faceUvs=" + faceUvs);
        }
    }

    private static void requireFinite(String field, float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException("CemBox " + field + " must be finite: " + value);
        }
    }

    public record FaceUv(float u1, float v1, float u2, float v2) {
        public FaceUv {
            requireFinite("u1", u1);
            requireFinite("v1", v1);
            requireFinite("u2", u2);
            requireFinite("v2", v2);
        }
    }

    public record FaceUvs(
            FaceUv north,
            FaceUv south,
            FaceUv east,
            FaceUv west,
            FaceUv up,
            FaceUv down) {}
}
