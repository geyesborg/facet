/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkClearColorValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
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

import static org.lwjgl.vulkan.VK13.VK_ACCESS_SHADER_READ_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_SHADER_WRITE_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_ASPECT_COLOR_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_LAYOUT_GENERAL;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_LAYOUT_UNDEFINED;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TILING_OPTIMAL;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_2D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_TYPE_3D;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_SAMPLED_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_STORAGE_BIT;
import static org.lwjgl.vulkan.VK13.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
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
        if (newViewWidth == viewWidth && newViewHeight == viewHeight && !bySamplerName.isEmpty()) {
            return;
        }
        destroyImages();
        viewWidth = newViewWidth;
        viewHeight = newViewHeight;
        List<Owned> created = new ArrayList<>();
        try {
            for (PackExecutionPlan.CustomImageSpec spec : specs) {
                createImage(spec, created);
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
                bySamplerName.put(spec.samplerName(), owned);
                transitionToGeneral(cmd, owned);
                if (spec.clear()) {
                    clear(cmd, owned);
                }
            }
        } catch (RuntimeException | Error failure) {
            // A half-created set must not leak: images that never reached the map
            // are destroyed here; the ones that did are the next resize's (or
            // close's) destroyImages to reap.
            for (Owned owned : created) {
                if (!bySamplerName.containsValue(owned)) {
                    destroyOne(owned);
                }
            }
            throw failure;
        }
    }

    /**
     * Creates one image and registers it in {@code created} the moment the
     * {@code VkImage} exists (BH6-1): the caller's failure path reaps exactly
     * that list, so a failure in a later step (the view creation) must not
     * leave the image as an unregistered local whose only handle is lost.
     */
    private Owned createImage(PackExecutionPlan.CustomImageSpec spec, List<Owned> created) {
        VkDevice device = context.device();
        Owned owned = new Owned();
        owned.width = spec.relativeWidth() > 0.0f
                ? Math.max(1, Math.round(viewWidth * spec.relativeWidth()))
                : spec.width();
        owned.height = spec.relativeHeight() > 0.0f
                ? Math.max(1, Math.round(viewHeight * spec.relativeHeight()))
                : spec.height();
        owned.depth = spec.depth();
        boolean threeDimensional = owned.depth > 1;
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkImageCreateInfo imageInfo = VkImageCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO)
                    .imageType(threeDimensional ? VK_IMAGE_TYPE_3D : VK_IMAGE_TYPE_2D)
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
            created.add(owned);

            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetImageMemoryRequirements(device, owned.image, requirements);
            owned.requirementSize = requirements.size();
            owned.requirementAlignment = requirements.alignment();

            VkImageViewCreateInfo viewInfo = VkImageViewCreateInfo.calloc(stack)
                    .sType(VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO)
                    .image(owned.image)
                    .viewType(threeDimensional ? VK_IMAGE_VIEW_TYPE_3D : VK_IMAGE_VIEW_TYPE_2D)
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
        for (Owned owned : bySamplerName.values()) {
            destroyOne(owned);
        }
        bySamplerName.clear();
    }

    @Override
    public void close() {
        destroyImages();
        slab.close();
    }
}
