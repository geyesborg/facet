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

    public record FaceUv(float u1, float v1, float u2, float v2) {}

    public record FaceUvs(
            FaceUv north,
            FaceUv south,
            FaceUv east,
            FaceUv west,
            FaceUv up,
            FaceUv down) {}
}
