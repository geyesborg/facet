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
 * Anything else keeps the mirror's historical answer, {@code CLAMP_TO_EDGE}, so nothing that sampled
 * clamped before changes: the legacy {@code GL_CLAMP} (no core Vulkan equivalent; its nearest
 * reading is clamp-to-edge), {@code GL_MIRROR_CLAMP_TO_EDGE} (needs the
 * {@code samplerMirrorClampToEdge} feature, which this engine does not enable), and invalid values.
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

    /** {@code VK_SAMPLER_ADDRESS_MODE_REPEAT}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_REPEAT = 0;
    /** {@code VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT = 1;
    /** {@code VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE}: the mirror's historical address mode. */
    public static final int VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE = 2;
    /** {@code VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER}. */
    public static final int VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER = 3;

    private SamplerWrapMode() {
    }

    /**
     * {@return the address mode a recorded GL wrap enum samples with}; an unserved or invalid value
     * keeps the historical {@code CLAMP_TO_EDGE}.
     *
     * @param glWrap the recorded {@code GL_TEXTURE_WRAP_S} / {@code GL_TEXTURE_WRAP_T} value
     */
    public static int addressModeOf(int glWrap) {
        return switch (glWrap) {
            case GL_REPEAT -> VK_SAMPLER_ADDRESS_MODE_REPEAT;
            case GL_CLAMP_TO_EDGE -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
            case GL_MIRRORED_REPEAT -> VK_SAMPLER_ADDRESS_MODE_MIRRORED_REPEAT;
            case GL_CLAMP_TO_BORDER -> VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_BORDER;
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
            default -> "UNKNOWN(" + addressMode + ")";
        };
    }
}
