/*
 * Built-in shader pack engine for Celtium (LGPL-3.0).
 */
package org.soutalab.celtium.shader.features;

/**
 * Honest Vulkan 1.3 hardware capabilities reported to shader pack preprocessing and feature-flag
 * evaluation (design V040-FINAL-PLAN section 2.3, interface 2).
 *
 * <p>Celtium Vulkan 1.3 always supports compute shaders, SSBOs, image load/store and per-buffer
 * blending; tessellation defaults to false; geometry shaders reflect the physical device's actual
 * {@code VkPhysicalDeviceFeatures.geometryShader} bit.
 *
 * <p>The three clip/cull limits are the compiler seat's copy of the device facts the pipeline
 * factory's generation gate reads off {@code VulkanContext}: a compiled module whose declared
 * ClipDistance / CullDistance sizes exceed them is refused at generation time (the VUID 00710
 * shape), so the compiler trims a declaration to its proven-used size when reflection can prove
 * that is safe (see {@code SpirvClipCullTrim}). The defaults are the Vulkan specification's
 * required minimum limits - every conformant device reports at least 8 / 8 / 8 - so a module
 * trimmed against the defaults is valid on any device; {@link #withClipCullLimits} carries a
 * concrete device's larger limits when a caller has them.
 */
public record PackCompilerCapabilities(
        boolean supportsCompute,
        boolean supportsSSBO,
        boolean supportsImageLoadStore,
        boolean supportsBufferBlending,
        boolean supportsTesselation,
        boolean supportsGeometryShader,
        int maxGlslVersion,
        int maxClipDistances,
        int maxCullDistances,
        int maxCombinedClipAndCullDistances) {

    /** Default Vulkan 1.3 capabilities (with geometry shaders enabled). */
    public static final PackCompilerCapabilities DEFAULT_VULKAN_13 = new PackCompilerCapabilities(
            true, true, true, true, false, true, 450, 8, 8, 8);

    /** Returns a copy with the physical device's measured geometry-shader support. */
    public static PackCompilerCapabilities forDevice(boolean geometryShaderSupported) {
        return new PackCompilerCapabilities(
                true, true, true, true, false, geometryShaderSupported, 450, 8, 8, 8);
    }

    /** Returns a copy carrying one device's measured clip/cull limits. */
    public PackCompilerCapabilities withClipCullLimits(
            int maxClipDistances, int maxCullDistances, int maxCombinedClipAndCullDistances) {
        return new PackCompilerCapabilities(
                supportsCompute, supportsSSBO, supportsImageLoadStore, supportsBufferBlending,
                supportsTesselation, supportsGeometryShader, maxGlslVersion,
                maxClipDistances, maxCullDistances, maxCombinedClipAndCullDistances);
    }

    /** Active capabilities consulted by static {@link FeatureFlags} checks. */
    private static volatile PackCompilerCapabilities active = DEFAULT_VULKAN_13;

    public static PackCompilerCapabilities active() {
        return active;
    }

    public static void setActive(PackCompilerCapabilities capabilities) {
        active = capabilities == null ? DEFAULT_VULKAN_13 : capabilities;
    }
}
