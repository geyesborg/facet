/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.soutalab.facet.shader.model.TextureType;
import org.soutalab.facet.shader.shaderpack.texture.CustomTextureData;
import org.soutalab.facet.shader.shaderpack.texture.TextureFilteringData;
import org.soutalab.facet.shader.texture.mipmap.CustomMipmapGenerator;
import org.soutalab.facet.shader.texture.mipmap.PixelImage;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.lang.foreign.ValueLayout;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;

import static org.lwjgl.vulkan.VK13.*;

/**
 * The executor's own texture model: the upload path {@link TextureType} deliberately does not
 * carry. Pack custom textures (PNG and raw) become Vulkan images here at activation time,
 * through a staging buffer and one-shot submissions; mip chains come from the pack model's
 * {@link CustomMipmapGenerator} contract when a generator applies, never from a GL call.
 * Also owns the samplers the descriptor manager binds and the 1x1 fallback texture used for
 * names the frame environment cannot resolve (atlas, lightmap, noise).
 * <p>
 * Every image created here is a sub-allocation of this class's own
 * {@link TransientAttachmentSlab} (the {@link PackAttachments} housing): no
 * texture carries a dedicated device-memory allocation of its own.
 */
final class PackTextures implements AutoCloseable {

    /** A resolved texture: everything a combined-image-sampler descriptor write needs. */
    record TextureImage(long image, long imageView, long sampler) {
    }

    private static final class OwnedImage {
        long image;
        long view;
        TransientAttachmentSlab.Allocation allocation;
    }

    private final VulkanContext context;
    private final PackSubmitter submitter;
    private final TransientAttachmentSlab slab;
    private final List<OwnedImage> ownedImages = new ArrayList<>();
    private final Map<String, Long> samplers = new LinkedHashMap<>();
    private final Map<String, TextureImage> customTextures = new LinkedHashMap<>();
    private TextureImage fallback;

    // The iris_centerDepthSmooth supply (diagnosis T0-5d): a dedicated 1x1 float
    // image whose single texel carries the frame state's smoothed centre depth.
    // The descriptor is written once per program; only the texel content is
    // re-uploaded, and only when the value actually changes. The re-upload is
    // recorded into the frame's own command buffer (ledger R-214): the supply
    // seat only marks the value pending, and the executor records the transfer
    // at the head of the frame, so no synchronous submission ever sits on the
    // frame path. The staging cells are per command-buffer slot - one 4-byte
    // cell per frame in flight in a single buffer, the same discipline
    // PackCenterDepthSampler's readback cells follow: a slot's cell is written
    // again only after the frame owner has waited on that slot.
    private final int framesInFlight;
    private OwnedImage centerDepthOwned;
    private TextureImage centerDepthTexture;
    private float centerDepthValue = Float.NaN;
    private boolean centerDepthUploaded;
    private boolean centerDepthUploadPending;
    private PackGpuBuffer centerDepthStaging;

    // The supply seat's verify readings (Wave 4 smoke pack section 4): the last
    // value the executor supplied from the frame state - mirrored at the supply
    // seat itself, so the summary prints the frame state's current value (its
    // standing default, 0.5, until the first frame supplies one) - and the count
    // of real texel uploads, which is how a leg reads the re-upload frequency
    // the change-only upload discipline produces. Exposure only: neither
    // reading feeds back into the supply.
    private static volatile float lastCenterDepthSmooth = 0.5f;
    private static final AtomicLong CENTER_DEPTH_UPLOADS = new AtomicLong();

    /** The frame state's current smoothed centre depth, as last supplied. */
    static float centerDepthSmoothValue() {
        return lastCenterDepthSmooth;
    }

    /** How many times the centre-depth texel has actually been uploaded. */
    static long centerDepthSmoothUploads() {
        return CENTER_DEPTH_UPLOADS.get();
    }

    // The fallback census (symptom-5 discrimination): every image binding the
    // executor could not resolve - answered with this class's 1x1 white
    // fallback, or, for a storage binding, the storage placeholder - is counted
    // here by the executor's terminal branch, split by why the resolution
    // failed, with the first frame that fell. The terrain gtexture's live
    // hypothesis is NULL_SUPPLY: the environment owns the atlas and lightmap
    // spellings, so an empty answer for one of those names means the frame's
    // supply itself was null (the backend's atlas mirror not yet established).
    // Exposure only: no reading feeds back into the resolution.
    /** Why one image binding fell to the executor's fallback. */
    enum FallbackReason {
        /** The name is environment-owned (atlas / lightmap) and the environment supplied nothing. */
        NULL_SUPPLY,
        /** The name is recorded, but no custom texture, plan target or environment entry answers it. */
        NAME_UNRESOLVED,
        /** The binding carries no recorded name, or the fall matches no supply seat. */
        OTHER
    }

    private static final AtomicLong FALLBACK_TOTAL = new AtomicLong();
    private static final AtomicLong FALLBACK_NULL_SUPPLY = new AtomicLong();
    private static final AtomicLong FALLBACK_NAME_UNRESOLVED = new AtomicLong();
    private static final AtomicLong FALLBACK_OTHER = new AtomicLong();
    private static final AtomicLong FALLBACK_FIRST_FRAME = new AtomicLong(-1L);

    /** Notes one binding's fall to the fallback, from the executor's terminal branch. */
    static void noteFallback(FallbackReason reason, long frameId) {
        FALLBACK_TOTAL.incrementAndGet();
        switch (reason) {
            case NULL_SUPPLY -> FALLBACK_NULL_SUPPLY.incrementAndGet();
            case NAME_UNRESOLVED -> FALLBACK_NAME_UNRESOLVED.incrementAndGet();
            case OTHER -> FALLBACK_OTHER.incrementAndGet();
        }
        FALLBACK_FIRST_FRAME.compareAndSet(-1L, frameId);
    }

    /** How many image bindings have fallen to the fallback, all reasons. */
    static long fallbackTotal() {
        return FALLBACK_TOTAL.get();
    }

    /** How many falls were an environment-owned name the environment supplied nothing for. */
    static long fallbackNullSupply() {
        return FALLBACK_NULL_SUPPLY.get();
    }

    /** How many falls were a recorded name nothing answers. */
    static long fallbackNameUnresolved() {
        return FALLBACK_NAME_UNRESOLVED.get();
    }

    /** How many falls match no supply seat (a binding with no recorded name, above all). */
    static long fallbackOther() {
        return FALLBACK_OTHER.get();
    }

    /** The first frame that fell to the fallback, or -1 when no binding has fallen yet. */
    static long fallbackFirstFrame() {
        return FALLBACK_FIRST_FRAME.get();
    }

    PackTextures(VulkanContext context, PackSubmitter submitter, int framesInFlight) {
        this.context = context;
        this.submitter = submitter;
        this.framesInFlight = Math.max(1, framesInFlight);
        int memoryType = context.memoryTypeIndex(0xFFFFFFFF,
                VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, "shader pack textures");
        this.slab = new TransientAttachmentSlab(context.device(), memoryType);
    }

    /** The 1x1 opaque-white texture bound for unresolved texture names. */
    TextureImage fallback() {
        if (fallback == null) {
            fallback = uploadRgba(TextureType.TEXTURE_2D, 1, 1, 1,
                    new byte[]{(byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF},
                    VK_FORMAT_R8G8B8A8_UNORM, new TextureFilteringData(false, true), null);
        }
        return fallback;
    }

    /** A sampler for the given filtering shape (cached; owned for the executor's lifetime). */
    long sampler(TextureFilteringData filtering, boolean comparison) {
        String key = (filtering.shouldBlur() ? "linear" : "nearest") + "|"
                + (filtering.shouldClamp() ? "clamp" : "repeat") + "|" + comparison;
        Long existing = samplers.get(key);
        if (existing != null) {
            return existing;
        }
        VkDevice device = context.device();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkSamplerCreateInfo samplerInfo = VkSamplerCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO)
                    .magFilter(filtering.shouldBlur() ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
                    .minFilter(filtering.shouldBlur() ? VK_FILTER_LINEAR : VK_FILTER_NEAREST)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_NEAREST)
                    .addressModeU(filtering.shouldClamp()
                            ? VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE : VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeV(filtering.shouldClamp()
                            ? VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE : VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .addressModeW(filtering.shouldClamp()
                            ? VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE : VK_SAMPLER_ADDRESS_MODE_REPEAT)
                    .compareEnable(comparison)
                    .compareOp(comparison ? VK_COMPARE_OP_LESS_OR_EQUAL : VK_COMPARE_OP_ALWAYS)
                    .maxLod(16.0f);
            LongBuffer handle = stack.mallocLong(1);
            int result = vkCreateSampler(device, samplerInfo, null, handle);
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateSampler failed: " + result);
            }
            samplers.put(key, handle.get(0));
            return handle.get(0);
        }
    }

    /** Uploads every pack custom texture. Names resolve through {@link #custom(String)}. */
    void loadCustomTextures(Map<String, CustomTextureData> textures) {
        for (Map.Entry<String, CustomTextureData> entry : textures.entrySet()) {
            CustomTextureData data = entry.getValue();
            if (data instanceof CustomTextureData.PngData png) {
                customTextures.put(entry.getKey(), uploadPng(png));
            } else if (data instanceof CustomTextureData.RawData raw) {
                customTextures.put(entry.getKey(), uploadRaw(raw));
            }
            // LightmapMarker and ResourceData are host-resolved (lightmap / resource system);
            // the frame environment answers those names, not the pack model.
        }
    }

    TextureImage custom(String name) {
        return customTextures.get(name);
    }

    /** The side length of the generated noise texture (the Iris convention). */
    static final int NOISE_SIZE = 256;

    /**
     * Registers the pack's noise texture under the Iris name {@code noisetex}
     * (diagnosis T0-5c): the pack's own {@code texture.noise} image when it declares
     * one, a generated {@value #NOISE_SIZE}x{@value #NOISE_SIZE} procedural noise
     * field otherwise. Iris always provides a noise texture, so an executor without
     * this registration hands every {@code noisetex} sampler the 1x1 white fallback
     * and clouds, water ripples, dither and PCF jitter all read a constant.
     */
    void loadNoise(Optional<CustomTextureData> declared) {
        declared.ifPresent(data -> loadCustomTextures(Map.of("noisetex", data)));
        if (customTextures.containsKey("noisetex")) {
            return;
        }
        customTextures.put("noisetex", uploadRgba(TextureType.TEXTURE_2D,
                NOISE_SIZE, NOISE_SIZE, 1, proceduralNoiseRgba(NOISE_SIZE),
                VK_FORMAT_R8G8B8A8_UNORM, new TextureFilteringData(false, false), null));
    }

    /**
     * Deterministic procedural noise: a fixed-seed xorshift field, identical on
     * every run and every machine, so a pack that declares no noise texture still
     * samples stable per-texel randomness instead of a constant.
     */
    static byte[] proceduralNoiseRgba(int size) {
        byte[] rgba = new byte[size * size * 4];
        int state = 0x2545F491;
        for (int i = 0; i < rgba.length; i++) {
            state ^= state << 13;
            state ^= state >>> 17;
            state ^= state << 5;
            rgba[i] = (byte) (state >>> 24);
        }
        return rgba;
    }

    /**
     * Feeds the frame's smoothed centre depth (diagnosis T0-5d): creates the 1x1
     * {@code R32_SFLOAT} image on first use and marks its texel for re-upload
     * only when the value changed, so the write-once descriptor stays valid for
     * the executor's lifetime. The transfer itself is recorded by
     * {@link #recordCenterDepthUpload} at the head of the same frame - this
     * seat never submits anything (ledger R-214).
     */
    void setCenterDepthSmooth(float value) {
        lastCenterDepthSmooth = value;
        if (centerDepthTexture != null && Float.compare(value, centerDepthValue) == 0) {
            return;
        }
        centerDepthValue = value;
        if (centerDepthTexture == null) {
            createCenterDepthImage();
        }
        centerDepthUploadPending = true;
    }

    private TextureImage storagePlaceholder;

    /**
     * A 1x1 image that lives in GENERAL with storage usage: the write target of
     * a STORAGE_IMAGE binding whose name resolves to nothing the frame owns.
     * Writing the combined-sampler fallback into such a binding instead was a
     * descriptor-type violation (VUID-VkWriteDescriptorSet-descriptorType-00337);
     * a storage placeholder keeps the write type-correct and the shader's stores
     * harmless.
     */
    TextureImage storagePlaceholder() {
        if (storagePlaceholder == null) {
            storagePlaceholder = createStoragePlaceholder();
        }
        return storagePlaceholder;
    }

    /**
     * Claims one image's range in this class's slab and binds the image to it.
     * Acquisitions live until {@link #close()}: these are activation-scoped
     * resident images, so a live range is never aliased by another image. The
     * slab's first backing allocation (32 MiB) covers a pack's texture set;
     * growth beyond it follows the slab's own between-creations discipline,
     * the same shape the direct-GL sink's framebuffer attachments accept.
     */
    private void bindToSlab(VkDevice device, OwnedImage owned, VkMemoryRequirements requirements) {
        owned.allocation = slab.acquire(requirements.size(), requirements.alignment());
        vkBindImageMemory(device, owned.image, slab.memoryHandle(), owned.allocation.offset());
    }

    private TextureImage createStoragePlaceholder() {
        VkDevice device = context.device();
        OwnedImage owned = new OwnedImage();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT
                            | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(1).height(1).depth(1);
            LongBuffer handle = stack.mallocLong(1);
            if (vkCreateImage(device, imageInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImage for storage placeholder failed");
            }
            owned.image = handle.get(0);

            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, owned.image, requirements);
            bindToSlab(device, owned, requirements);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(owned.image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R8G8B8A8_UNORM);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            if (vkCreateImageView(device, viewInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImageView for storage placeholder failed");
            }
            owned.view = handle.get(0);
        }
        ownedImages.add(owned);
        long image = owned.image;
        submitter.submitAndWait("storage placeholder layout", cmd -> {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
                barrier.get(0)
                        .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                        .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                        .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                        .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                        .image(image)
                        .srcAccessMask(0)
                        .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
                barrier.get(0).subresourceRange()
                        .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                        .baseMipLevel(0).levelCount(1)
                        .baseArrayLayer(0).layerCount(1);
                vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                        VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, null, null, barrier);
                org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
            }
        });
        return new TextureImage(owned.image, owned.view, fallback().sampler());
    }

    /**
     * The 1x1 centre-depth texture, created with the frame state's default if
     * never fed. Creation only marks the initial texel pending; the executor's
     * head-of-frame supply runs before any descriptor resolution in a frame,
     * so the recorded upload always precedes the first sampling of the view
     * this getter hands out.
     */
    TextureImage centerDepthSmooth() {
        if (centerDepthTexture == null) {
            setCenterDepthSmooth(Float.isNaN(centerDepthValue) ? 0.5f : centerDepthValue);
        }
        return centerDepthTexture;
    }

    private void createCenterDepthImage() {
        VkDevice device = context.device();
        OwnedImage owned = new OwnedImage();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(VK_IMAGE_TYPE_2D)
                    .format(VK_FORMAT_R32_SFLOAT)
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(1).height(1).depth(1);
            LongBuffer handle = stack.mallocLong(1);
            if (vkCreateImage(device, imageInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImage for centerDepthSmooth failed");
            }
            owned.image = handle.get(0);

            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, owned.image, requirements);
            bindToSlab(device, owned, requirements);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(owned.image)
                    .viewType(VK_IMAGE_VIEW_TYPE_2D)
                    .format(VK_FORMAT_R32_SFLOAT);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            if (vkCreateImageView(device, viewInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImageView for centerDepthSmooth failed");
            }
            owned.view = handle.get(0);
        }
        ownedImages.add(owned);
        centerDepthOwned = owned;
        centerDepthTexture = new TextureImage(owned.image, owned.view,
                sampler(new TextureFilteringData(false, true), false));
        centerDepthUploaded = false;
    }

    /**
     * The entry barrier's source half for one centre-depth upload, as
     * {srcStageMask, srcAccessMask}. The first upload has no reader yet, so
     * TOP_OF_PIPE beside an empty access mask is both legal and sufficient. A
     * re-upload must wait on the stages that read the value - the fragment and
     * compute consumers of the centre-depth texture: TOP_OF_PIPE supports no
     * access mask, so pairing it with SHADER_READ was VUID-02819, and as an
     * ordering claim it waited for nothing, leaving the rewrite free to race
     * the previous frame's sampling (diagnosis seat D). The upload's own prior
     * transfer needs no seat here: the previous upload's exit barrier made its
     * write available to the reading stages this barrier waits on, and queue
     * submission order chains the two, so the earlier transfer is complete
     * before this one begins.
     */
    static int[] centerDepthUploadEntryBarrier(boolean firstUpload) {
        if (firstUpload) {
            return new int[]{VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, 0};
        }
        return new int[]{
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_SHADER_READ_BIT};
    }

    /**
     * The exit barrier's destination half for one centre-depth upload, as
     * {dstStageMask, dstAccessMask}: the written texel becomes visible to both
     * consumer families, the fragment and the compute readers. The synchronous
     * form of this upload named only the fragment stage here, so a compute
     * consumer's read had no ordering against the transfer that fed it
     * (ledger R-214).
     */
    static int[] centerDepthUploadExitBarrier() {
        return new int[]{
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT | VK_PIPELINE_STAGE_COMPUTE_SHADER_BIT,
                VK_ACCESS_SHADER_READ_BIT};
    }

    /** Bytes of one centre-depth staging cell: the single float texel. */
    private static final long CENTER_DEPTH_SLOT_BYTES = 4L;

    /**
     * Records the pending centre-depth upload into the frame's own command
     * buffer (ledger R-214): the value travels through this frame slot's
     * staging cell, so the transfer the frame's passes are about to consume is
     * part of the frame's own submission - no command pool is created, nothing
     * is submitted and nothing waits. A no-op unless {@link
     * #setCenterDepthSmooth} marked a changed value since the last recorded
     * upload. Called by the executor at the head of {@code executeFrame},
     * after the supply seat and before any pass binds the texture.
     */
    void recordCenterDepthUpload(VkCommandBuffer cmd, int slot) {
        if (centerDepthTexture == null || !centerDepthUploadPending) {
            return;
        }
        if (centerDepthStaging == null) {
            centerDepthStaging = new PackGpuBuffer(context.physicalDevice(), context.device(),
                    CENTER_DEPTH_SLOT_BYTES * framesInFlight, PackGpuBuffer.USAGE_TRANSFER_SRC);
        }
        int cell = Math.floorMod(slot, framesInFlight);
        long offset = cell * CENTER_DEPTH_SLOT_BYTES;
        centerDepthStaging.mapped().set(ValueLayout.JAVA_FLOAT, offset, centerDepthValue);

        CENTER_DEPTH_UPLOADS.incrementAndGet();
        boolean firstUpload = !centerDepthUploaded;
        long image = centerDepthOwned.image;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            int[] entryBarrier = centerDepthUploadEntryBarrier(firstUpload);
            VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
            barrier.get(0)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(firstUpload
                            ? VK_IMAGE_LAYOUT_UNDEFINED
                            : VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(image)
                    .srcAccessMask(entryBarrier[1])
                    .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
            barrier.get(0).subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1)
                    .baseArrayLayer(0).layerCount(1);
            vkCmdPipelineBarrier(cmd, entryBarrier[0],
                    VK_PIPELINE_STAGE_TRANSFER_BIT, 0, null, null, barrier);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();

            VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(1, stack);
            regions.get(0)
                    .bufferOffset(offset)
                    .bufferRowLength(0)
                    .bufferImageHeight(0);
            regions.get(0).imageSubresource()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .mipLevel(0)
                    .baseArrayLayer(0)
                    .layerCount(1);
            regions.get(0).imageExtent().width(1).height(1).depth(1);
            vkCmdCopyBufferToImage(cmd, centerDepthStaging.bufferHandle(), image,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, regions);

            int[] exitBarrier = centerDepthUploadExitBarrier();
            barrier.get(0)
                    .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                    .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                    .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                    .dstAccessMask(exitBarrier[1]);
            vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                    exitBarrier[0], 0, null, null, barrier);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
        }
        centerDepthUploaded = true;
        centerDepthUploadPending = false;
    }

    private TextureImage uploadPng(CustomTextureData.PngData png) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(png.getContent()));
            if (image == null) {
                throw new IllegalStateException("pack custom texture is not a readable PNG");
            }
            int width = image.getWidth();
            int height = image.getHeight();
            byte[] rgba = new byte[width * height * 4];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = image.getRGB(x, y);
                    int i = (y * width + x) * 4;
                    rgba[i] = (byte) (argb >>> 16);
                    rgba[i + 1] = (byte) (argb >>> 8);
                    rgba[i + 2] = (byte) argb;
                    rgba[i + 3] = (byte) (argb >>> 24);
                }
            }
            return uploadRgba(TextureType.TEXTURE_2D, width, height, 1, rgba,
                    VK_FORMAT_R8G8B8A8_UNORM, png.getFilteringData(), null);
        } catch (IOException e) {
            throw new IllegalStateException("failed to decode pack custom texture", e);
        }
    }

    private TextureImage uploadRaw(CustomTextureData.RawData raw) {
        // Raw pack textures are uploaded byte-for-byte in their declared internal format; the
        // definition's dimensions live on the matching TextureDefinition, whose sizes the
        // caller folds into the data's content length for the common RGBA8 case. Only the
        // 2D RGBA-family shapes are materialised here; exotic raw shapes resolve to the
        // fallback rather than a malformed image.
        int vkFormat = raw.getInternalFormat().getVkFormat();
        byte[] content = raw.getContent();
        int bytesPerPixel = 4;
        int pixels = content.length / bytesPerPixel;
        int side = (int) Math.sqrt(pixels);
        if (side * side != pixels || vkFormat != VK_FORMAT_R8G8B8A8_UNORM
                && vkFormat != VK_FORMAT_R8G8B8A8_SRGB) {
            return fallback();
        }
        return uploadRgba(TextureType.TEXTURE_2D, side, side, 1, content, vkFormat,
                raw.getFilteringData(), null);
    }

    /**
     * The {@link TextureType} upload path: 1D/2D/3D/rectangle map to the matching Vulkan image
     * and view types (rectangle is a plain 2D image in Vulkan), pixels are staged and copied,
     * and the image is left in SHADER_READ_ONLY_OPTIMAL.
     */
    TextureImage uploadRgba(TextureType type, int width, int height, int depth, byte[] rgba,
                            int vkFormat, TextureFilteringData filtering,
                            CustomMipmapGenerator mipmapGenerator) {
        VkDevice device = context.device();
        int imageType = switch (type) {
            case TEXTURE_1D -> VK_IMAGE_TYPE_1D;
            case TEXTURE_2D, TEXTURE_RECTANGLE -> VK_IMAGE_TYPE_2D;
            case TEXTURE_3D -> VK_IMAGE_TYPE_3D;
        };
        int viewType = switch (type) {
            case TEXTURE_1D -> VK_IMAGE_VIEW_TYPE_1D;
            case TEXTURE_2D, TEXTURE_RECTANGLE -> VK_IMAGE_VIEW_TYPE_2D;
            case TEXTURE_3D -> VK_IMAGE_VIEW_TYPE_3D;
        };

        PixelImage[] levels = null;
        int mipLevels = 1;
        if (mipmapGenerator != null && width > 1 && height > 1) {
            PixelImage base = toPixelImage(rgba, width, height);
            int maxLevel = 31 - Integer.numberOfLeadingZeros(Math.min(width, height));
            levels = mipmapGenerator.generateMipLevels(base, maxLevel);
            mipLevels = levels.length;
        }

        OwnedImage owned = new OwnedImage();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(imageType)
                    .format(vkFormat)
                    .mipLevels(mipLevels)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(width).height(height).depth(Math.max(depth, 1));
            LongBuffer handle = stack.mallocLong(1);
            if (vkCreateImage(device, imageInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImage for pack texture failed");
            }
            owned.image = handle.get(0);

            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, owned.image, requirements);
            bindToSlab(device, owned, requirements);

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(owned.image)
                    .viewType(viewType)
                    .format(vkFormat);
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(mipLevels).baseArrayLayer(0).layerCount(1);
            if (vkCreateImageView(device, viewInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImageView for pack texture failed");
            }
            owned.view = handle.get(0);
        }
        ownedImages.add(owned);

        long totalBytes = 0L;
        List<byte[]> levelBytes = new ArrayList<>();
        if (levels != null) {
            for (PixelImage level : levels) {
                byte[] bytes = fromPixelImage(level);
                levelBytes.add(bytes);
                totalBytes += bytes.length;
            }
        } else {
            levelBytes.add(rgba);
            totalBytes = rgba.length;
        }
        PackGpuBuffer staging = new PackGpuBuffer(context.physicalDevice(), device,
                Math.max(totalBytes, 4L), PackGpuBuffer.USAGE_TRANSFER_SRC);
        try {
            long offset = 0L;
            for (byte[] bytes : levelBytes) {
                staging.mapped().asSlice(offset, bytes.length)
                        .copyFrom(java.lang.foreign.MemorySegment.ofArray(bytes));
                offset += bytes.length;
            }
            int finalMipLevels = mipLevels;
            List<byte[]> finalLevels = levelBytes;
            submitter.submitAndWait("pack texture upload", cmd -> {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
                    barrier.get(0)
                            .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                            .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                            .newLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                            .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                            .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                            .image(owned.image)
                            .srcAccessMask(0)
                            .dstAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT);
                    barrier.get(0).subresourceRange()
                            .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                            .baseMipLevel(0).levelCount(finalMipLevels)
                            .baseArrayLayer(0).layerCount(1);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT,
                            VK_PIPELINE_STAGE_TRANSFER_BIT, 0, null, null, barrier);
                    org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();

                    long bufferOffset = 0L;
                    for (int level = 0; level < finalLevels.size(); level++) {
                        VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(1, stack);
                        regions.get(0)
                                .bufferOffset(bufferOffset)
                                .bufferRowLength(0)
                                .bufferImageHeight(0);
                        regions.get(0).imageSubresource()
                                .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                                .mipLevel(level)
                                .baseArrayLayer(0)
                                .layerCount(1);
                        regions.get(0).imageExtent()
                                .width(Math.max(1, width >> level))
                                .height(Math.max(1, height >> level))
                                .depth(1);
                        vkCmdCopyBufferToImage(cmd, staging.bufferHandle(), owned.image,
                                VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, regions);
                        bufferOffset += finalLevels.get(level).length;
                    }

                    barrier.get(0)
                            .oldLayout(VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL)
                            .newLayout(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)
                            .srcAccessMask(VK_ACCESS_TRANSFER_WRITE_BIT)
                            .dstAccessMask(VK_ACCESS_SHADER_READ_BIT);
                    vkCmdPipelineBarrier(cmd, VK_PIPELINE_STAGE_TRANSFER_BIT,
                            VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, 0, null, null, barrier);
                    org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
                }
            });
        } finally {
            staging.close();
        }
        return new TextureImage(owned.image, owned.view, sampler(filtering, false));
    }

    private static PixelImage toPixelImage(byte[] rgba, int width, int height) {
        PixelImage image = new PixelImage(width, height, true);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = (y * width + x) * 4;
                int value = ((rgba[i + 3] & 0xFF) << 24) | ((rgba[i] & 0xFF) << 16)
                        | ((rgba[i + 1] & 0xFF) << 8) | (rgba[i + 2] & 0xFF);
                image.setPixelRGBA(x, y, value);
            }
        }
        return image;
    }

    private static byte[] fromPixelImage(PixelImage image) {
        int width = image.getWidth();
        int height = image.getHeight();
        byte[] rgba = new byte[width * height * 4];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int value = image.getPixelRGBA(x, y);
                int i = (y * width + x) * 4;
                rgba[i] = (byte) (value >>> 16);
                rgba[i + 1] = (byte) (value >>> 8);
                rgba[i + 2] = (byte) value;
                rgba[i + 3] = (byte) (value >>> 24);
            }
        }
        return rgba;
    }

    @Override
    public void close() {
        if (centerDepthStaging != null) {
            centerDepthStaging.close();
            centerDepthStaging = null;
        }
        VkDevice device = context.device();
        for (long sampler : samplers.values()) {
            vkDestroySampler(device, sampler, null);
        }
        samplers.clear();
        for (OwnedImage owned : ownedImages) {
            if (owned.view != 0L) {
                vkDestroyImageView(device, owned.view, null);
            }
            if (owned.image != 0L) {
                vkDestroyImage(device, owned.image, null);
            }
            if (owned.allocation != null) {
                slab.release(owned.allocation);
                owned.allocation = null;
            }
        }
        ownedImages.clear();
        slab.close();
    }
}
