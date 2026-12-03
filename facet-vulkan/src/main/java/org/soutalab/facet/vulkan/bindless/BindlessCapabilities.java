package org.soutalab.facet.vulkan.bindless;

/**
 * Compatibility evaluation for the global {@link BindlessDescriptorArray}: captures both the
 * descriptor-indexing feature bits and the update-after-bind descriptor limits reported by the
 * physical device, so constrained environments (such as Intel UHD 630 or Mali r49p1 with
 * lower per-stage/per-set update-after-bind ceilings) either cap the array cleanly or fall back
 * to the per-texture descriptor path without violating Vulkan limits or failing device creation.
 *
 * <p>Pure value object with no Vulkan dependency so the tiering logic is unit-testable headlessly.
 */
public final class BindlessCapabilities {

    /**
     * Operating tier selected for the device:
     * <ul>
     *   <li>{@link #DISABLED}: missing a required descriptor-indexing feature bit or below
     *       {@link #MIN_USABLE_CAPACITY}; callers keep the per-texture fallback.</li>
     *   <li>{@link #CAPPED}: all required feature bits are present, but at least one
     *       update-after-bind limit is below {@link BindlessTextureTable#CAPACITY}; the bindless
     *       array is sized to {@link #effectiveCapacity()} and overflows fall back per texture.</li>
     *   <li>{@link #FULL}: full {@link BindlessTextureTable#CAPACITY} (4096) array supported.</li>
     * </ul>
     */
    public enum Tier {
        DISABLED,
        CAPPED,
        FULL
    }

    /** Below this many slots the overhead of an extra bindless layout is not worthwhile. */
    public static final int MIN_USABLE_CAPACITY = 256;

    /**
     * Sampler/sampled-image slots reserved for non-array descriptor sets sharing the same
     * {@code VkPipelineLayout} (e.g. {@code InstanceDataStore} set 1 lightmap binding and
     * shaderpack frame set 0 bindings), so {@code effectiveCapacity + nonArraySamplers} never
     * exceeds {@code maxPerStageDescriptorUpdateAfterBindSamplers/SampledImages}
     * (VUID-VkPipelineLayoutCreateInfo-pSetLayouts-03036).
     */
    public static final int NON_ARRAY_SAMPLER_HEADROOM = 64;

    /** Disabled sentinel used before device probing or on unsupported devices. */
    public static final BindlessCapabilities DISABLED = new BindlessCapabilities(
            Tier.DISABLED, 0, false, false, false, false, false, 0L, 0L, 0L, 0L);

    private final Tier tier;
    private final int effectiveCapacity;
    private final boolean nonUniformSampledImageIndexing;
    private final boolean runtimeDescriptorArray;
    private final boolean sampledImageUpdateAfterBind;
    private final boolean partiallyBound;
    private final boolean updateUnusedWhilePending;
    private final long maxPerStageUpdateAfterBindSampledImages;
    private final long maxSetUpdateAfterBindSampledImages;
    private final long maxPerStageUpdateAfterBindSamplers;
    private final long maxSetUpdateAfterBindSamplers;

    private BindlessCapabilities(Tier tier, int effectiveCapacity,
                                 boolean nonUniformSampledImageIndexing,
                                 boolean runtimeDescriptorArray,
                                 boolean sampledImageUpdateAfterBind,
                                 boolean partiallyBound,
                                 boolean updateUnusedWhilePending,
                                 long maxPerStageUpdateAfterBindSampledImages,
                                 long maxSetUpdateAfterBindSampledImages,
                                 long maxPerStageUpdateAfterBindSamplers,
                                 long maxSetUpdateAfterBindSamplers) {
        this.tier = tier;
        this.effectiveCapacity = effectiveCapacity;
        this.nonUniformSampledImageIndexing = nonUniformSampledImageIndexing;
        this.runtimeDescriptorArray = runtimeDescriptorArray;
        this.sampledImageUpdateAfterBind = sampledImageUpdateAfterBind;
        this.partiallyBound = partiallyBound;
        this.updateUnusedWhilePending = updateUnusedWhilePending;
        this.maxPerStageUpdateAfterBindSampledImages = maxPerStageUpdateAfterBindSampledImages;
        this.maxSetUpdateAfterBindSampledImages = maxSetUpdateAfterBindSampledImages;
        this.maxPerStageUpdateAfterBindSamplers = maxPerStageUpdateAfterBindSamplers;
        this.maxSetUpdateAfterBindSamplers = maxSetUpdateAfterBindSamplers;
    }

    /**
     * Evaluates the device's descriptor-indexing features and update-after-bind limits.
     *
     * <p>All limit arguments are treated as unsigned 32-bit quantities (callers pass
     * {@code Integer.toUnsignedLong(...)} from Vulkan structs so values above
     * {@link Integer#MAX_VALUE} never sign-extend negative).
     *
     * <p>Note: {@code descriptorBindingVariableDescriptorCount} is deliberately NOT required:
     * {@link BindlessDescriptorArray} uses a fixed descriptor count per device, so requiring or
     * enabling that feature bit on drivers that omit it would fail device creation for nothing.
     */
    public static BindlessCapabilities evaluate(boolean nonUniformSampledImageIndexing,
                                                boolean runtimeDescriptorArray,
                                                boolean sampledImageUpdateAfterBind,
                                                boolean partiallyBound,
                                                boolean updateUnusedWhilePending,
                                                long maxPerStageUpdateAfterBindSampledImages,
                                                long maxSetUpdateAfterBindSampledImages,
                                                long maxPerStageUpdateAfterBindSamplers,
                                                long maxSetUpdateAfterBindSamplers) {
        boolean featuresOk = nonUniformSampledImageIndexing
                && runtimeDescriptorArray
                && sampledImageUpdateAfterBind
                && partiallyBound
                && updateUnusedWhilePending;
        long bindingLimit = Math.min(
                Math.min(maxPerStageUpdateAfterBindSampledImages, maxSetUpdateAfterBindSampledImages),
                Math.min(maxPerStageUpdateAfterBindSamplers, maxSetUpdateAfterBindSamplers));
        long available = bindingLimit - NON_ARRAY_SAMPLER_HEADROOM;
        if (!featuresOk || available < MIN_USABLE_CAPACITY) {
            return new BindlessCapabilities(Tier.DISABLED, 0,
                    nonUniformSampledImageIndexing, runtimeDescriptorArray,
                    sampledImageUpdateAfterBind, partiallyBound, updateUnusedWhilePending,
                    maxPerStageUpdateAfterBindSampledImages, maxSetUpdateAfterBindSampledImages,
                    maxPerStageUpdateAfterBindSamplers, maxSetUpdateAfterBindSamplers);
        }
        int effective = (int) Math.min(BindlessTextureTable.CAPACITY, available);
        Tier tier = effective >= BindlessTextureTable.CAPACITY ? Tier.FULL : Tier.CAPPED;
        return new BindlessCapabilities(tier, effective,
                nonUniformSampledImageIndexing, runtimeDescriptorArray,
                sampledImageUpdateAfterBind, partiallyBound, updateUnusedWhilePending,
                maxPerStageUpdateAfterBindSampledImages, maxSetUpdateAfterBindSampledImages,
                maxPerStageUpdateAfterBindSamplers, maxSetUpdateAfterBindSamplers);
    }

    public Tier tier() {
        return this.tier;
    }

    public boolean supported() {
        return this.tier != Tier.DISABLED;
    }

    public int effectiveCapacity() {
        return this.effectiveCapacity;
    }

    public boolean nonUniformSampledImageIndexing() {
        return this.nonUniformSampledImageIndexing;
    }

    public boolean runtimeDescriptorArray() {
        return this.runtimeDescriptorArray;
    }

    public boolean sampledImageUpdateAfterBind() {
        return this.sampledImageUpdateAfterBind;
    }

    public boolean partiallyBound() {
        return this.partiallyBound;
    }

    public boolean updateUnusedWhilePending() {
        return this.updateUnusedWhilePending;
    }

    public long maxPerStageUpdateAfterBindSampledImages() {
        return this.maxPerStageUpdateAfterBindSampledImages;
    }

    public long maxSetUpdateAfterBindSampledImages() {
        return this.maxSetUpdateAfterBindSampledImages;
    }

    public long maxPerStageUpdateAfterBindSamplers() {
        return this.maxPerStageUpdateAfterBindSamplers;
    }

    public long maxSetUpdateAfterBindSamplers() {
        return this.maxSetUpdateAfterBindSamplers;
    }
}
