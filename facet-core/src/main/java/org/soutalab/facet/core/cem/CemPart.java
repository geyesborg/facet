package org.soutalab.facet.core.cem;

import java.util.List;
import java.util.Objects;

/**
 * Immutable value representation of one custom CEM part (or submodel).
 * {@code rotateX/Y/Z} are stored in radians (converted from JSON degrees at parse time);
 * {@code translateX/Y/Z}, {@code rotateX/Y/Z}, and {@code boxes}/{@code sprites} already reflect
 * {@code invertAxis}. {@code texture} is the part's effective sheet: its own {@code texture}
 * when declared, otherwise inherited from the parent part or the {@code .jem} root.
 * Child draw order is strictly {@code submodels} insertion order.
 */
public record CemPart(
        int index,
        int parentIndex,
        String id,
        float translateX,
        float translateY,
        float translateZ,
        float rotateX,
        float rotateY,
        float rotateZ,
        float scale,
        float offsetX,
        float offsetY,
        float offsetZ,
        int textureWidth,
        int textureHeight,
        boolean mirrorU,
        boolean mirrorV,
        String invertAxis,
        String texture,
        List<CemBox> boxes,
        List<CemSprite> sprites,
        List<CemPart> submodels) {

    public CemPart {
        if (index < 0) {
            throw new IllegalArgumentException("CemPart index must not be negative: " + index);
        }
        if (parentIndex < -1 || parentIndex >= index) {
            throw new IllegalArgumentException(
                    "CemPart parentIndex must be -1 or an earlier part slot: parentIndex="
                            + parentIndex + " index=" + index);
        }
        // As in CemBox/CemSprite: the parser refuses non-finite JSON numbers and
        // non-positive texture sizes, but a directly built part bypasses the
        // parser. Freeze only a transform that can actually be placed, on a
        // sheet with a real extent.
        requireFinite("translateX", translateX);
        requireFinite("translateY", translateY);
        requireFinite("translateZ", translateZ);
        requireFinite("rotateX", rotateX);
        requireFinite("rotateY", rotateY);
        requireFinite("rotateZ", rotateZ);
        requireFinite("scale", scale);
        requireFinite("offsetX", offsetX);
        requireFinite("offsetY", offsetY);
        requireFinite("offsetZ", offsetZ);
        if (textureWidth <= 0 || textureHeight <= 0) {
            throw new IllegalArgumentException(
                    "CemPart texture size must be positive: " + textureWidth + "x" + textureHeight);
        }
        // The parser always hands over real lists (possibly empty); a null
        // list or element died as an unnamed NPE inside List.copyOf, naming
        // neither the part nor which of its three tables was missing.
        boxes = copyNamed("boxes", boxes);
        sprites = copyNamed("sprites", sprites);
        submodels = copyNamed("submodels", submodels);
        // A submodel's parent slot is this part: the parser builds children
        // with parentIndex = the parent's index, and the flat part table
        // resolves the child through that slot. A child naming another slot
        // would draw under this part while keying its parent as that one.
        for (CemPart submodel : submodels) {
            if (submodel.parentIndex() != index) {
                throw new IllegalArgumentException(
                        "CemPart submodel parentIndex must be this part's index: submodel index="
                                + submodel.index() + " parentIndex=" + submodel.parentIndex()
                                + " index=" + index);
            }
        }
        invertAxis = invertAxis == null ? "" : invertAxis;
    }

    private static <T> List<T> copyNamed(String field, List<T> values) {
        Objects.requireNonNull(values, field);
        for (int i = 0; i < values.size(); i++) {
            Objects.requireNonNull(values.get(i), field + "[" + i + "]");
        }
        return List.copyOf(values);
    }

    private static void requireFinite(String field, float value) {
        if (!Float.isFinite(value)) {
            throw new IllegalArgumentException(
                    "CemPart " + field + " must be finite: " + value);
        }
    }
}
