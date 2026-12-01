package org.soutalab.facet.core.glcompat;

/** Primitive topologies a direct-GL draw can use, in facet's own vocabulary (VkPrimitiveTopology). */
public enum PrimitiveTopology {
    POINTS,
    LINES,
    LINE_STRIP,
    TRIANGLES,
    TRIANGLE_STRIP,
    TRIANGLE_FAN,
    LINES_ADJACENCY,
    LINE_STRIP_ADJACENCY,
    TRIANGLES_ADJACENCY,
    TRIANGLE_STRIP_ADJACENCY;

    /**
     * Whether this topology carries adjacency vertices. Vulkan only permits the
     * WITH_ADJACENCY topologies when the device enabled the geometryShader feature,
     * so a draw in one of these forms is gated on that feature at assembly time.
     */
    public boolean isAdjacency() {
        return switch (this) {
            case LINES_ADJACENCY, LINE_STRIP_ADJACENCY,
                    TRIANGLES_ADJACENCY, TRIANGLE_STRIP_ADJACENCY -> true;
            default -> false;
        };
    }
}
