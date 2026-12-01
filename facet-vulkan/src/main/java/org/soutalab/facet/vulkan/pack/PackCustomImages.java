/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFormatProperties;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkImageSubresourceRange;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;

import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT;
import static org.lwjgl.vulkan.VK10.vkGetPhysicalDeviceFormatProperties;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_SHADER_READ_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_SHADER_WRITE_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_ASPECT_COLOR_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_LAYOUT_GENERAL;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_LAYOUT_UNDEFINED;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TILING_OPTIMAL;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_1D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_2D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_3D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_SAMPLED_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_STORAGE_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_VIEW_TYPE_1D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_VIEW_TYPE_2D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_VIEW_TYPE_3D;
import static org.lwjgl.vulkan.VK13.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT;
import static org.lwjgl.vulkan.VK13.VK_SAMPLE_COUNT_1_BIT;
import static org.lwjgl.vulkan.VK13.VK_SHARING_MODE_EXCLUSIVE;
import static org.lwjgl.vulkan.VK13.VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO;
import static org.lwjgl.vulkan.VK13.VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER;
import static org.lwjgl.vulkan.VK13.VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO;
import static org.lwjgl.vulkan.VK13.VK_SUCCESS;
import static org.lwjgl.vulkan.VK13.vkBindImageMemory;
import static org.lwjgl.vulkan.VK13.vkCmdClearColorImage;
import static org.lwjgl.vulkan.VK13.vkCmdPipelineBarrier;
import static org.lwjgl.vulkan.VK13.vkCreateImage;
import static org.lwjgl.vulkan.VK13.vkCreateImageView;
import static org.lwjgl.vulkan.VK13.vkDestroyImage;
import static org.lwjgl.vulkan.VK13.vkDestroyImageView;
import static org.lwjgl.vulkan.VK13.vkGetImageMemoryRequirements;

/**
 * The pack's custom images (the {@code image.*} directives) as real Vulkan
 * images. Unlike the frame's render targets these are long-lived resources:
 * each is created once per extent, transitioned to GENERAL on the frame's
 * command buffer, and never transitioned again - GENERAL serves storage
 * reads/writes and sampled reads alike, so no pass ever has to move one, and
 * a binding can never observe one in a layout its descriptor does not declare.
 * An image whose directive asks for a clear is zero-cleared at creation.
 * Programs address the images by their sampler name.
 * <p>
 * Backing memory is housed the {@link PackAttachments} way: this class owns one
 * {@link TransientAttachmentSlab} and every image is a sub-allocation of it -
 * no image carries a dedicated device-memory allocation of its own. The
 * acquisitions are resize-scoped, not frame-transient: each image holds its
 * range from creation until the next resize destroys it, so a live image's
 * range is never aliased by another image.
 * <p>
 * Addressing discipline: programs address images by sampler name, so the name
 * map is the only registration. A spec whose sampler name is {@code null} (the
 * directive grammar's {@code none} spelling) is created like any other but
 * registered nowhere - no program can address it, and it must never occupy a
 * map key. Two specs claiming one sampler name are a pack contradiction the
 * executor refuses by name rather than silently overwriting (the overwritten
 * image would leak and the name would resolve to the wrong resource). Every
 * created image is tracked in the live list independently of the name map, so
 * destruction never depends on registration.
 * <p>
 * Every image is created with storage usage, so the format must actually be a
 * storage-capable format on this device: creation validates the format's
 * optimal-tiling features and refuses by name when storage is unsupported,
 * instead of minting an image whose every storage access is undefined.
 */
final class PackCustomImages implements AutoCloseable {

    private static final class Owned {
        long image;
        TransientAttachmentSlab.Allocation allocation;
        long requirementSize;
        long requirementAlignment;
        long view;
        int width;
        int height;
        int depth;
    }

    private final VulkanContext context;
    private final List<PackExecutionPlan.CustomImageSpec> specs;
    private final TransientAttachmentSlab slab;
    private final Map<String, Owned> bySamplerName = new LinkedHashMap<>();
    /** Every live image, registered or not: the destruction list. */
    private final List<Owned> liveImages = new ArrayList<>();
    private int viewWidth = -1;
    private int viewHeight = -1;

    PackCustomImages(VulkanContext context, List<PackExecutionPlan.CustomImageSpec> specs) {
        this.context = context;
        this.specs = specs;
        int memoryType = context.memoryTypeIndex(0xFFFFFFFF,
                VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, "pack custom images");
        this.slab = new TransientAttachmentSlab(context.device(), memoryType);
    }

    boolean has(String samplerName) {
        return bySamplerName.containsKey(samplerName);
    }

    /** The image view bound for both storage and sampled access (GENERAL layout). */
    long view(String samplerName) {
        Owned owned = bySamplerName.get(samplerName);
        return owned == null ? 0L : owned.view;
    }

    /**
     * (Re)creates every image for the given view extent, recording the initial
     * layout transitions and clears on {@code cmd}. A no-op when the extent is
     * unchanged. Call only while no pack frame is in flight.
     */
    void resize(VkCommandBuffer cmd, int newViewWidth, int newViewHeight) {
        if (specs.isEmpty()) {
            return;
        }
        if (newViewWidth == viewWidth && newViewHeight == viewHeight && !liveImages.isEmpty()) {
            return;
        }
        requireSamplerNamesUnique(specs);
        destroyImages();
        viewWidth = newViewWidth;
        viewHeight = newViewHeight;
        List<Owned> created = new ArrayList<>();
        try {
            for (PackExecutionPlan.CustomImageSpec spec : specs) {
                created.add(createImage(spec));
            }
            // The slab grows only while nothing is live, so the whole set's footprint
            // is claimed and released once up front (the PackAttachments shape): that
            // single claim grows the slab to fit every image this resize will bind,
            // and the per-image claims in bindImage then fit without further growth.
            long footprint = 0L;
            for (Owned owned : created) {
                footprint += owned.requirementSize + owned.requirementAlignment;
            }
            if (footprint > 0L) {
                TransientAttachmentSlab.Allocation sizing = slab.acquire(footprint, 1L);
                slab.release(sizing);
            }
            for (int i = 0; i < specs.size(); i++) {
                PackExecutionPlan.CustomImageSpec spec = specs.get(i);
                Owned owned = created.get(i);
                bindImage(spec, owned);
                liveImages.add(owned);
                if (spec.samplerName() != null) {
                    bySamplerName.put(spec.samplerName(), owned);
                }
                transitionToGeneral(cmd, owned);
                if (spec.clear()) {
                    clear(cmd, owned);
                }
            }
        } catch (RuntimeException | Error failure) {
            // A half-created set must not leak: images that never went live are
            // destroyed here; the ones that did are the next resize's (or
            // close's) destroyImages to reap.
            for (Owned owned : created) {
                if (!liveImages.contains(owned)) {
                    destroyOne(owned);
                }
            }
            throw failure;
        }
    }

    /**
     * Refuses a spec set in which two images claim one sampler name: programs
     * address images by that name, so a shared claim has no honest resolution -
     * whichever image the map kept, the other would be unreachable and leaked.
     * Unaddressable images (a {@code null} sampler name) claim nothing and
     * never collide.
     */
    static void requireSamplerNamesUnique(List<PackExecutionPlan.CustomImageSpec> specs) {
        Map<String, String> claimedBy = new LinkedHashMap<>();
        for (PackExecutionPlan.CustomImageSpec spec : specs) {
            String samplerName = spec.samplerName();
            if (samplerName == null) {
                continue;
            }
            String previous = claimedBy.putIfAbsent(samplerName, spec.name());
            if (previous != null) {
                throw new IllegalStateException("custom images " + previous + " and "
                        + spec.name() + " both claim sampler name " + samplerName);
            }
        }
    }

    /** The Vulkan image type of one spec's declared dimensionality. */
    static int imageTypeFor(PackExecutionPlan.CustomImageSpec.Dimensionality dimensionality) {
        return switch (dimensionality) {
            case ONE -> VK_IMAGE_TYPE_1D;
            case TWO -> VK_IMAGE_TYPE_2D;
            case THREE -> VK_IMAGE_TYPE_3D;
        };
    }

    /** The Vulkan image view type of one spec's declared dimensionality. */
    static int viewTypeFor(PackExecutionPlan.CustomImageSpec.Dimensionality dimensionality) {
        return switch (dimensionality) {
            case ONE -> VK_IMAGE_VIEW_TYPE_1D;
            case TWO -> VK_IMAGE_VIEW_TYPE_2D;
            case THREE -> VK_IMAGE_VIEW_TYPE_3D;
        };
    }

    /** Whether a format's optimal-tiling features include storage-image support. */
    static boolean storageCapable(int optimalTilingFeatures) {
        return (optimalTilingFeatures & VK_FORMAT_FEATURE_STORAGE_IMAGE_BIT) != 0;
    }

    private Owned createImage(PackExecutionPlan.CustomImageSpec spec) {
        VkDevice device = context.device();
        Owned owned = new Owned();
        owned.width = spec.relativeWidth() > 0.0f
                ? Math.max(1, Math.round(viewWidth * spec.relativeWidth()))
                : spec.width();
        owned.height = spec.relativeHeight() > 0.0f
                ? Math.max(1, Math.round(viewHeight * spec.relativeHeight()))
                : spec.height();
        owned.depth = spec.depth();
        PackExecutionPlan.CustomImageSpec.Dimensionality dimensionality = spec.dimensionality();
        if (dimensionality == PackExecutionPlan.CustomImageSpec.Dimensionality.ONE) {
            // A 1D image's extent is its width alone (Vulkan requires the
            // other two extents to be 1).
            owned.height = 1;
            owned.depth = 1;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // Every custom image carries storage usage, so a format this
            // device cannot use as a storage image is refused by name here
            // rather than minted into undefined storage accesses.
            VkFormatProperties formatProperties = VkFormatProperties.calloc(stack);
            vkGetPhysicalDeviceFormatProperties(context.physicalDevice(), spec.format(),
                    formatProperties);
            if (!storageCapable(formatProperties.optimalTilingFeatures())) {
                throw new IllegalStateException("custom image " + spec.name()
                        + " declares VkFormat " + spec.format()
                        + ", which this device cannot use as a storage image");
            }
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(imageTypeFor(dimensionality))
                    .format(spec.format())
                    .mipLevels(1)
                    .arrayLayers(1)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    .tiling(VK_IMAGE_TILING_OPTIMAL)
                    .usage(VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_STORAGE_BIT
                            | VK_IMAGE_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE)
                    .initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
            imageInfo.extent().width(owned.width).height(owned.height).depth(owned.depth);
            LongBuffer handle = stack.mallocLong(1);
            if (vkCreateImage(device, imageInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImage for custom image "
                        + spec.name() + " failed");
            }
            owned.image = handle.get(0);

            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, owned.image, requirements);
            owned.requirementSize = requirements.size();
            owned.requirementAlignment = requirements.alignment();

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(owned.image)
                    .viewType(viewTypeFor(dimensionality))
                    .format(spec.format());
            viewInfo.subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            if (vkCreateImageView(device, viewInfo, null, handle) != VK_SUCCESS) {
                throw new IllegalStateException("vkCreateImageView for custom image "
                        + spec.name() + " failed");
            }
            owned.view = handle.get(0);
        }
        return owned;
    }

    /** Claims this image's range in the slab and binds the image to it. */
    private void bindImage(PackExecutionPlan.CustomImageSpec spec, Owned owned) {
        VkDevice device = context.device();
        owned.allocation = slab.acquire(owned.requirementSize, owned.requirementAlignment);
        if (vkBindImageMemory(device, owned.image, slab.memoryHandle(),
                owned.allocation.offset()) != VK_SUCCESS) {
            throw new IllegalStateException("vkBindImageMemory for custom image "
                    + spec.name() + " failed");
        }
    }

    private void transitionToGeneral(VkCommandBuffer cmd, Owned owned) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageMemoryBarrier.Buffer barriers = VkImageMemoryBarrier.calloc(1, stack);
            barriers.get(0)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER)
                    .oldLayout(VK_IMAGE_LAYOUT_UNDEFINED)
                    .newLayout(VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(org.lwjgl.vulkan.VK13.VK_QUEUE_FAMILY_IGNORED)
                    .dstQueueFamilyIndex(org.lwjgl.vulkan.VK13.VK_QUEUE_FAMILY_IGNORED)
                    .image(owned.image)
                    .srcAccessMask(0)
                    .dstAccessMask(VK_ACCESS_SHADER_READ_BIT | VK_ACCESS_SHADER_WRITE_BIT);
            barriers.get(0).subresourceRange()
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            vkCmdPipelineBarrier(cmd,
                    VK_PIPELINE_STAGE_TOP_OF_PIPE_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                    0, null, null, barriers);
            org.soutalab.facet.vulkan.BackendCallCounters.noteBarrier();
        }
    }

    private void clear(VkCommandBuffer cmd, Owned owned) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            // A zeroed clear value reads as 0 in every representation (float,
            // signed and unsigned), which is what the directives ask for.
            VkClearColorValue value = VkClearColorValue.calloc(stack);
            VkImageSubresourceRange range = VkImageSubresourceRange.calloc(stack)
                    .aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                    .baseMipLevel(0).levelCount(1).baseArrayLayer(0).layerCount(1);
            vkCmdClearColorImage(cmd, owned.image, VK_IMAGE_LAYOUT_GENERAL, value, range);
        }
    }

    private void destroyOne(Owned owned) {
        VkDevice device = context.device();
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

    private void destroyImages() {
        for (Owned owned : liveImages) {
            destroyOne(owned);
        }
        liveImages.clear();
        bySamplerName.clear();
    }

    @Override
    public void close() {
        destroyImages();
        slab.close();
    }
}
