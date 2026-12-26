package org.soutalab.facet.vulkan;

/**
 * The one mapping from an anisotropy request to the {@code VkSamplerCreateInfo} pair that
 * honours it (BH-32).
 * <p>
 * The request is the value the game recorded in {@code GL_TEXTURE_MAX_ANISOTROPY_EXT} for a
 * texture (see {@code TextureParameterRecord}: the float side-record carries the exact
 * fractional value). GL's initial value for the parameter is 1.0, and 1.0 is also
 * what every sampler in this engine was built with while the parameter went unread, so a
 * request of 1.0 - or an unrecorded parameter, which the readers fold to 1.0 - resolves to
 * exactly the historical configuration: {@code anisotropyEnable(false)} with
 * {@code maxAnisotropy(1.0f)}. Only a request above 1.0 can enable anything, and only when
 * the device was created with the {@code samplerAnisotropy} feature (see
 * {@link VulkanContext#samplerAnisotropyEnabled()}); the enabled value is clamped to the
 * device's {@code maxSamplerAnisotropy} limit.
 * <p>
 * A request the device cannot serve is not silently dropped: the resolution says so
 * ({@link Resolved#wantedButUnsupported()}), and the seat that sees it counts the fact
 * through {@link #noteWantedButUnsupported()} so a run's census can show that a texture
 * asked for filtering the device could not give.
 */
public final class SamplerAnisotropy {

    /** {@code GL_TEXTURE_MAX_ANISOTROPY_EXT}: the pname the request is recorded under. */
    public static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;

    /** GL's initial value for the parameter, and this engine's historical sampler value. */
    public static final float DISABLED = 1.0f;

    /**
     * The resolved sampler pair.
     *
     * @param enabled              whether {@code anisotropyEnable} is set on the sampler
     * @param maxAnisotropy        the {@code maxAnisotropy} the sampler is created with;
     *                             exactly 1.0 whenever {@code enabled} is false
     * @param wantedButUnsupported the request was above 1.0 but the device was not created
     *                             with the anisotropy feature, so nothing could be enabled
     */
    public record Resolved(boolean enabled, float maxAnisotropy, boolean wantedButUnsupported) {

        public Resolved {
            if (enabled) {
                if (!(maxAnisotropy > DISABLED) || !Float.isFinite(maxAnisotropy)) {
                    throw new IllegalArgumentException(
                            "enabled anisotropy requires a finite maxAnisotropy above 1.0: "
                                    + maxAnisotropy);
                }
                if (wantedButUnsupported) {
                    throw new IllegalArgumentException(
                            "enabled anisotropy cannot also be wantedButUnsupported");
                }
            } else if (maxAnisotropy != DISABLED) {
                throw new IllegalArgumentException(
                        "disabled anisotropy requires maxAnisotropy exactly 1.0: " + maxAnisotropy);
            }
        }
    }

    private static final Resolved OFF = new Resolved(false, DISABLED, false);

    private static final java.util.concurrent.atomic.AtomicLong WANTED_BUT_UNSUPPORTED =
            new java.util.concurrent.atomic.AtomicLong();

    private SamplerAnisotropy() {
    }

    /**
     * Resolves one request against the device facts.
     *
     * @param requested          the recorded request; values at or below 1.0 (and NaN, which
     *                           a record can never hold but a caller might compute) disable
     * @param featureEnabled     whether the device was created with samplerAnisotropy
     * @param deviceMaxAnisotropy the device's limit; a limit at or below 1.0 serves nothing
     */
    public static Resolved resolve(float requested, boolean featureEnabled, float deviceMaxAnisotropy) {
        if (!(requested > DISABLED)) {
            return OFF;
        }
        if (!featureEnabled) {
            return new Resolved(false, DISABLED, true);
        }
        float effective = Math.min(requested, deviceMaxAnisotropy);
        if (!(effective > DISABLED)) {
            return OFF;
        }
        return new Resolved(true, effective, false);
    }

    /**
     * Folds an already-resolved effective value (the answer a mirror hands to a second
     * sampler seat, e.g. the terrain frontend's atlas sampler) back into the pair: the
     * value carries the resolution with it, so the receiving seat applies it verbatim and
     * never re-decides against device facts it does not hold.
     */
    public static Resolved ofEffective(float effective) {
        return effective > DISABLED ? new Resolved(true, effective, false) : OFF;
    }

    /** Counts one request the device could not serve; read back by {@link #wantedButUnsupported()}. */
    public static void noteWantedButUnsupported() {
        WANTED_BUT_UNSUPPORTED.incrementAndGet();
    }

    /** {@return how many anisotropy requests the device could not serve in this process}. */
    public static long wantedButUnsupported() {
        return WANTED_BUT_UNSUPPORTED.get();
    }
}
