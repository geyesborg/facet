package org.soutalab.facet.vulkan;

/**
 * The general device limits the DirectGL converter's state queries answer, supplied from
 * the Vulkan device's own {@code VkPhysicalDeviceLimits} - the {@link GlComputeLimits}
 * publication pattern extended to the non-compute family.
 * <p>
 * The seat this closes: the converter's state tracker answered GL_MAX_TEXTURE_SIZE,
 * GL_MAX_TEXTURE_IMAGE_UNITS and GL_MAX_VERTEX_ATTRIBS with fixed claims (16384 / 32 /
 * 16) and answered the scalar form of GL_MAX_VIEWPORT_DIMS with the current viewport's
 * width, none of which was the device's value. The limits are published once at device
 * creation from the same {@code VkPhysicalDeviceProperties} read as the compute limits;
 * nothing is invented per query. The point-size family (R-239 A-6) rides the same
 * publication: the effective range and granularity the point-size queries answer, derived
 * at creation from pointSizeRange and the largePoints enable - the capture router reads
 * the same values through the context, so the two query stacks cannot disagree.
 * <p>
 * When no device has published yet (a query racing device creation or arriving after
 * teardown), the answers fall back to the Vulkan 1.0 core required minimum limits - the
 * floor every conformant device meets or exceeds, so a fallback can keep a probing caller
 * functional but can never promise more than any real device delivers.
 */
public final class GlDeviceLimits {

    // Vulkan 1.0 core required minimum limits: every conformant device reports at least these.
    private static final int FALLBACK_MAX_IMAGE_DIMENSION_2D = 4096;
    private static final int FALLBACK_MAX_VIEWPORT_DIMENSION = 4096;
    private static final int FALLBACK_MAX_VERTEX_INPUT_ATTRIBUTES = 16;
    private static final int FALLBACK_MAX_TEXTURE_IMAGE_UNITS = 16;

    private record Snapshot(int maxImageDimension2D, int maxViewportWidth, int maxViewportHeight,
                            int maxVertexInputAttributes, int maxTextureImageUnits,
                            float pointSizeRangeMin, float pointSizeRangeMax, float pointSizeGranularity) {
    }

    private static volatile Snapshot snapshot;

    private GlDeviceLimits() {
    }

    /**
     * Publishes the created device's general limits. Called once from device creation with
     * values read out of that device's {@code VkPhysicalDeviceLimits}: maxImageDimension2D,
     * the maxViewportDimensions pair, maxVertexInputAttributes, and
     * maxPerStageDescriptorSampledImages (the per-stage sampled-image count
     * GL_MAX_TEXTURE_IMAGE_UNITS maps to). The point-size triple is the effective range and
     * granularity derived at creation (see {@link VulkanContext}): the device range with its
     * minimum lifted to 1.0 when largePoints is enabled, the collapsed [1.0, 1.0] when not.
     */
    public static void publish(int maxImageDimension2D, int maxViewportWidth, int maxViewportHeight,
                               int maxVertexInputAttributes, int maxTextureImageUnits,
                               float pointSizeRangeMin, float pointSizeRangeMax, float pointSizeGranularity) {
        snapshot = new Snapshot(clampUint(maxImageDimension2D), clampUint(maxViewportWidth),
                clampUint(maxViewportHeight), clampUint(maxVertexInputAttributes),
                clampUint(maxTextureImageUnits),
                pointSizeRangeMin, pointSizeRangeMax, pointSizeGranularity);
    }

    /** Drops the published snapshot (device teardown symmetry, and tests). */
    static void unpublish() {
        snapshot = null;
    }

    /** {@return the device's maxImageDimension2D, or the Vulkan floor when unpublished}. */
    public static int maxImageDimension2D() {
        Snapshot current = snapshot;
        return current != null ? current.maxImageDimension2D() : FALLBACK_MAX_IMAGE_DIMENSION_2D;
    }

    /** {@return the device's maxViewportDimensions[0], or the Vulkan floor when unpublished}. */
    public static int maxViewportWidth() {
        Snapshot current = snapshot;
        return current != null ? current.maxViewportWidth() : FALLBACK_MAX_VIEWPORT_DIMENSION;
    }

    /** {@return the device's maxViewportDimensions[1], or the Vulkan floor when unpublished}. */
    public static int maxViewportHeight() {
        Snapshot current = snapshot;
        return current != null ? current.maxViewportHeight() : FALLBACK_MAX_VIEWPORT_DIMENSION;
    }

    /** {@return the device's maxVertexInputAttributes, or the Vulkan floor when unpublished}. */
    public static int maxVertexInputAttributes() {
        Snapshot current = snapshot;
        return current != null ? current.maxVertexInputAttributes() : FALLBACK_MAX_VERTEX_INPUT_ATTRIBUTES;
    }

    /** {@return the device's per-stage sampled-image limit, or the Vulkan floor when unpublished}. */
    public static int maxTextureImageUnits() {
        Snapshot current = snapshot;
        return current != null ? current.maxTextureImageUnits() : FALLBACK_MAX_TEXTURE_IMAGE_UNITS;
    }

    /** {@return the effective point-size range minimum, or 1.0 when unpublished}. */
    public static float pointSizeRangeMin() {
        Snapshot current = snapshot;
        return current != null ? current.pointSizeRangeMin() : 1.0f;
    }

    /** {@return the effective point-size range maximum, or 1.0 when unpublished}. */
    public static float pointSizeRangeMax() {
        Snapshot current = snapshot;
        return current != null ? current.pointSizeRangeMax() : 1.0f;
    }

    /** {@return the device's point-size granularity, or 1.0 when unpublished}. */
    public static float pointSizeGranularity() {
        Snapshot current = snapshot;
        return current != null ? current.pointSizeGranularity() : 1.0f;
    }

    /** Vulkan limits are uint32; LWJGL hands them over as int bit patterns, so a value above 2^31-1 reads negative. */
    private static int clampUint(int value) {
        return value < 0 ? Integer.MAX_VALUE : value;
    }
}
