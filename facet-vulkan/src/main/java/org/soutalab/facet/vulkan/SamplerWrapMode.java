package org.soutalab.facet.vulkan;

/**
 * The one mapping from a recorded GL wrap enum to the {@code VkSamplerAddressMode} a mirror
 * sampler is built with.
 * <p>
 * The request is the value the game recorded in {@code GL_TEXTURE_WRAP_S} / {@code GL_TEXTURE_WRAP_T}
 * for a texture (see {@code TextureParameterRecord}; an unrecorded wrap reads as GL's initial value,
 * {@code GL_REPEAT}). The mirror used to reduce it to a repeat boolean, so a texture set to
 * {@code GL_MIRRORED_REPEAT} or {@code GL_CLAMP_TO_BORDER} sampled clamped to the edge. The four
 * modes Vulkan core serves map one to one, the same table the direct route uses
 * ({@code VulkanDirectGlSink.facet$addressModeOf} delegates here).
 * <p>
 * {@code GL_MIRROR_CLAMP_TO_EDGE} is feature-gated (#2747): it answers
 * {@code VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE} only where the created device carries the
 * Vulkan 1.2 {@code samplerMirrorClampToEdge} feature (queried and enabled exactly as reported in
 * {@code VulkanContext}, published as {@code samplerMirrorClampToEdgeEnabled()}). Where the device
 * does not carry it - unreported, or pre-1.2 - the disclosed fallback is the historical
 * {@code CLAMP_TO_EDGE}, so such a device samples exactly as it did before the feature was enabled
 * anywhere. Answering the mirror-clamp mode without the feature would be invalid usage, which is
 * why every seat must supply the device state rather than this table guessing it.
 * <p>
 * Anything else keeps the mirror's historical answer, {@code CLAMP_TO_EDGE}, so nothing that sampled
 * clamped before changes: the legacy {@code GL_CLAMP} (no core Vulkan equivalent; its nearest
 * reading is clamp-to-edge), the mirror-clamp family members Vulkan has no mode for
 * ({@code GL_MIRROR_CLAMP}, {@code GL_MIRROR_CLAMP_TO_BORDER}), and invalid values.
 * <p>
 * The border colour is carried beside the wrap (#2760, see {@link SamplerBorderColor}):
 * a recorded {@code GL_TEXTURE_BORDER_COLOR} reaches sampler creation on both routes
 * where the device enabled {@code VK_EXT_custom_border_color}, and borders transparent
 * black - the disclosed fallback - where it did not.
 * <p>
 * The address modes are spelled as the spec's literal values rather than LWJGL constants, so this
 * class (like {@link SamplerLodRange} and {@link SamplerAnisotropy}) stays dependency-free and its
 * contract test runs without a device or native library.
 */
public final class SamplerWrapMode {

    /** {@code GL_REPEAT}: GL's initial wrap on every axis. */
    public static final int GL_REPEAT = 0x2901;
    /** {@code GL_CLAMP_TO_EDGE}. */
    public static final int GL_CLAMP_TO_EDGE = 0x812F;
    /** {@code GL_MIRRORED_REPEAT}. */
    public static final int GL_MIRRORED_REPEAT = 0x8370;
    /** {@code GL_CLAMP_TO_BORDER}. */
    public static final int GL_CLAMP_TO_BORDER = 0x812D;
    /** {@code GL_MIRROR_CLAMP_TO_EDGE}: served only where the device feature is enabled (#2747). */
    public static final int GL_MIRROR_CLAMP_TO_EDGE = 0x8743;

    /** {@code VK_SAMPLER_ADDRESS_MODE_REPEAT}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_REPEAT = 0;
    /** {@code VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT = 1;
    /** {@code VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE}: the mirror's historical address mode. */
    public static final int VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE = 2;
    /** {@code VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER = 3;
    /**
     * {@code VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE}: legal only on a device created with
     * {@code samplerMirrorClampToEdge} enabled.
     */
    public static final int VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE = 4;

    private SamplerWrapMode() {
    }

    /**
     * {@return the address mode a recorded GL wrap enum samples with}; an unserved or invalid value
     * keeps the historical {@code CLAMP_TO_EDGE}, as does {@code GL_MIRROR_CLAMP_TO_EDGE} where the
     * device does not carry the feature (the disclosed fallback, #2747).
     *
     * @param glWrap the recorded {@code GL_TEXTURE_WRAP_S} / {@code GL_TEXTURE_WRAP_T} value
     * @param samplerMirrorClampToEdgeEnabled whether the device was created with the
     *        {@code samplerMirrorClampToEdge} feature enabled (see
     *        {@code VulkanContext.samplerMirrorClampToEdgeEnabled()})
     */
    public static int addressModeOf(int glWrap, boolean samplerMirrorClampToEdgeEnabled) {
        return switch (glWrap) {
            case GL_REPEAT -> VK_SAMPLER_ADDRESS_MODE_REPEAT;
            case GL_CLAMP_TO_EDGE -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            case GL_MIRRORED_REPEAT -> VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            case GL_CLAMP_TO_BORDER -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
            case GL_MIRROR_CLAMP_TO_EDGE -> samplerMirrorClampToEdgeEnabled
                    ? VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE
                    : VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            default -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        };
    }

    /** {@return the diagnostic name of an address mode}; an unknown value is named by its number. */
    public static String nameOf(int addressMode) {
        return switch (addressMode) {
            case VK_SAMPLER_ADDRESS_MODE_REPEAT -> "REPEAT";
            case VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT -> "MIRRORED_REPEAT";
            case VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE -> "CLAMP_TO_EDGE";
            case VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER -> "CLAMP_TO_BORDER";
            case VK_SAMPLER_ADDRESS_MODE_MIRROR_CLAMP_TO_EDGE -> "MIRROR_CLAMP_TO_EDGE";
            default -> "UNKNOWN(" + addressMode + ")";
        };
    }
}
