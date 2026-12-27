package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkFenceCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier;
import org.lwjgl.vulkan.VkPresentInfoKHR;
import org.lwjgl.vulkan.VkSemaphoreCreateInfo;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.soutalab.facet.vulkan.hal.SwapchainAccess;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.KHRSwapchain.*;
import static org.lwjgl.vulkan.VK10.*;

/**
 * Puts a loading picture on the window from the present worker while the client thread loads the game.
 * <p>
 * It shares nothing with the frame path but the queue and the swapchain, each behind its own guard: the command pool,
 * the staging buffers, the fences and the semaphores are its own. The picture is laid out at the swapchain's extent,
 * so it is copied straight into the acquired image. The client thread creates and deletes it; in between only the
 * worker uses it.
 */
final class LoadingFramePresenter {
    enum Result { PRESENTED, BUSY, STALE, FAILED }

    private static final int SLOTS = 2;
    private static final long WAIT_NANOS = 100_000_000L;

    private final VulkanContext context;
    private final SwapchainAccess swapchainAccess;
    private final long swapchain;
    private final long[] images;
    private final int width;
    private final int height;
    private final boolean bgra;
    private long commandPool;
    private final VkCommandBuffer[] commands = new VkCommandBuffer[SLOTS];
    private final long[] fences = new long[SLOTS];
    private final long[] acquired = new long[SLOTS];
    private final VulkanHostBuffer[] staging = new VulkanHostBuffer[SLOTS];
    private final long[] rendered;
    private int slot;
    /**
     * Set when a stage after a successful acquire fails, or a present leaves its wait semaphore or image
     * ownership undecided. Core Vulkan cannot hand an acquired image back, so no slot of this presenter may be
     * reused: the surface retires the swapchain and builds a fresh presenter.
     */
    private boolean poisoned;

    /** {@return whether a picture's bytes can be copied into this swapchain without a conversion}. */
    static boolean supports(int format, int usage) {
        return (format == VK_FORMAT_B8G8R8A8_UNORM || format == VK_FORMAT_R8G8B8A8_UNORM)
                && (usage & VK_IMAGE_USAGE_TRANSFER_DST_BIT) != 0;
    }

    LoadingFramePresenter(VulkanContext context, long swapchain, long[] images, int width, int height, int format) {
        this.context = context;
        this.swapchainAccess = context.presentEngine().swapchainAccess();
        this.swapchain = swapchain;
        this.images = images;
        this.width = width;
        this.height = height;
        this.bgra = format == VK_FORMAT_B8G8R8A8_UNORM;
        this.rendered = new long[images.length];
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkDevice device = context.device();
            LongBuffer handle = stack.mallocLong(1);
            check(vkCreateCommandPool(device, VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT)
                    .queueFamilyIndex(context.queueFamilyIndex()), null, handle), "vkCreateCommandPool");
            this.commandPool = handle.get(0);
            var buffers = stack.mallocPointer(SLOTS);
            check(vkAllocateCommandBuffers(device, VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                    .commandPool(this.commandPool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY)
                    .commandBufferCount(SLOTS), buffers), "vkAllocateCommandBuffers");
            VkSemaphoreCreateInfo semaphore = VkSemaphoreCreateInfo.calloc(stack).sType$Default();
            for (int i = 0; i < SLOTS; i++) {
                this.commands[i] = new VkCommandBuffer(buffers.get(i), device);
                check(vkCreateFence(device, VkFenceCreateInfo.calloc(stack).sType$Default()
                        .flags(VK_FENCE_CREATE_SIGNALED_BIT), null, handle), "vkCreateFence");
                this.fences[i] = handle.get(0);
                check(vkCreateSemaphore(device, semaphore, null, handle), "vkCreateSemaphore");
                this.acquired[i] = handle.get(0);
                this.staging[i] = new VulkanHostBuffer(context, 4L * width * height, VK_BUFFER_USAGE_TRANSFER_SRC_BIT);
            }
            for (int i = 0; i < images.length; i++) {
                check(vkCreateSemaphore(device, semaphore, null, handle), "vkCreateSemaphore");
                this.rendered[i] = handle.get(0);
            }
        } catch (RuntimeException | LinkageError error) {
            delete();
            throw error;
        }
    }

    int width() {
        return this.width;
    }

    int height() {
        return this.height;
    }

    /** {@return whether a failure left this presenter unusable until the swapchain is rebuilt}. */
    boolean poisoned() {
        return this.poisoned;
    }

    /**
     * {@return whether a present result leaves its wait semaphore signalled or its image ownership undecided}.
     * The two success codes and the out-of-date code are the only results whose follow-up the surface owns.
     */
    static boolean presentLeavesSlotUnusable(int result) {
        return result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR && result != VK_ERROR_OUT_OF_DATE_KHR;
    }

    /** Worker only. {@code picture} is TYPE_INT_ARGB at this presenter's size. */
    Result present(BufferedImage picture) {
        if (this.poisoned) {
            return Result.FAILED;
        }
        VkDevice device = this.context.device();
        int current = this.slot;
        // The fence covers everything the slot owns: its staging bytes, its command buffer and its acquire semaphore.
        if (vkWaitForFences(device, this.fences[current], true, WAIT_NANOS) != VK_SUCCESS) {
            return Result.BUSY;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            IntBuffer index = stack.mallocInt(1);
            int result = VK_TIMEOUT;
            long deadline = System.nanoTime() + WAIT_NANOS;
            while ((result == VK_TIMEOUT || result == VK_NOT_READY) && System.nanoTime() < deadline) {
                this.swapchainAccess.lock();
                try {
                    result = vkAcquireNextImageKHR(device, this.swapchain, SwapchainAccess.ACQUIRE_SLICE_NANOS,
                            this.acquired[current], VK_NULL_HANDLE, index);
                } finally {
                    this.swapchainAccess.unlock();
                }
            }
            if (result == VK_TIMEOUT || result == VK_NOT_READY) {
                return Result.BUSY;
            }
            if (result == VK_ERROR_OUT_OF_DATE_KHR) {
                return Result.STALE;
            }
            if (result != VK_SUCCESS && result != VK_SUBOPTIMAL_KHR) {
                return Result.FAILED;
            }
            int image = index.get(0);
            try {
                fill(picture, this.staging[current].mappedAddress());
                VkCommandBuffer command = this.commands[current];
                check(vkBeginCommandBuffer(command, VkCommandBufferBeginInfo.calloc(stack).sType$Default()
                        .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)), "vkBeginCommandBuffer");
                barrier(stack, command, this.images[image], VK_IMAGE_LAYOUT_UNDEFINED,
                        VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, 0, VK_ACCESS_TRANSFER_WRITE_BIT,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT);
                VkBufferImageCopy.Buffer copy = VkBufferImageCopy.calloc(1, stack);
                copy.get(0).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
                copy.get(0).imageExtent().set(this.width, this.height, 1);
                vkCmdCopyBufferToImage(command, this.staging[current].buffer(), this.images[image],
                        VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, copy);
                barrier(stack, command, this.images[image], VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                        VK_IMAGE_LAYOUT_PRESENT_SRC_KHR, VK_ACCESS_TRANSFER_WRITE_BIT, 0,
                        VK_PIPELINE_STAGE_TRANSFER_BIT, VK_PIPELINE_STAGE_BOTTOM_OF_PIPE_BIT);
                check(vkEndCommandBuffer(command), "vkEndCommandBuffer");
                check(vkResetFences(device, this.fences[current]), "vkResetFences");
                VkSubmitInfo submit = VkSubmitInfo.calloc(stack).sType$Default()
                        .waitSemaphoreCount(1)
                        .pWaitSemaphores(stack.longs(this.acquired[current]))
                        .pWaitDstStageMask(stack.ints(VK_PIPELINE_STAGE_TRANSFER_BIT))
                        .pCommandBuffers(stack.pointers(command))
                        .pSignalSemaphores(stack.longs(this.rendered[image]));
                check(this.context.queueAccess().submit(this.context.queue(), submit, this.fences[current]),
                        "vkQueueSubmit (loading frame)");
                this.slot = (current + 1) % SLOTS;
                VkPresentInfoKHR present = VkPresentInfoKHR.calloc(stack).sType$Default()
                        .pWaitSemaphores(stack.longs(this.rendered[image]))
                        .swapchainCount(1)
                        .pSwapchains(stack.longs(this.swapchain))
                        .pImageIndices(index);
                this.swapchainAccess.lock();
                try {
                    result = this.context.queueAccess().present(this.context.queue(), present);
                } finally {
                    this.swapchainAccess.unlock();
                }
                if (result == VK_ERROR_OUT_OF_DATE_KHR) {
                    return Result.STALE;
                }
                if (presentLeavesSlotUnusable(result)) {
                    this.poisoned = true;
                    return Result.FAILED;
                }
                return Result.PRESENTED;
            } catch (RuntimeException | LinkageError error) {
                // The image is already acquired, so the acquire semaphore is signalled and the fence may have been
                // reset without a submission or the rendered semaphore signalled without a present. No slot can be
                // reused safely, and the acquired image can only be recovered by retiring the swapchain.
                this.poisoned = true;
                throw error;
            }
        }
    }

    private void fill(BufferedImage picture, long address) {
        int[] argb = ((DataBufferInt) picture.getRaster().getDataBuffer()).getData();
        IntBuffer out = MemoryUtil.memByteBuffer(address, 4 * this.width * this.height)
                .order(ByteOrder.LITTLE_ENDIAN).asIntBuffer();
        int[] row = new int[this.width];
        for (int y = 0; y < this.height; y++) {
            int source = y * this.width;
            for (int x = 0; x < this.width; x++) {
                int c = argb[source + x];
                row[x] = this.bgra ? c | 0xFF000000
                        : 0xFF000000 | (c & 0xFF) << 16 | c & 0xFF00 | c >>> 16 & 0xFF;
            }
            out.put(source, row);
        }
    }

    private static void barrier(MemoryStack stack, VkCommandBuffer command, long image, int from, int to,
            int sourceAccess, int targetAccess, int sourceStage, int targetStage) {
        VkImageMemoryBarrier.Buffer barrier = VkImageMemoryBarrier.calloc(1, stack);
        barrier.get(0).sType$Default().oldLayout(from).newLayout(to)
                .srcAccessMask(sourceAccess).dstAccessMask(targetAccess)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .image(image).subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1);
        BackendCallCounters.noteBarrier();
        vkCmdPipelineBarrier(command, sourceStage, targetStage, 0, null, null, barrier);
    }

    /** Client thread, with the worker stopped and the queue idle. */
    void delete() {
        VkDevice device = this.context.device();
        for (int i = 0; i < SLOTS; i++) {
            if (this.fences[i] != VK_NULL_HANDLE) vkDestroyFence(device, this.fences[i], null);
            if (this.acquired[i] != VK_NULL_HANDLE) vkDestroySemaphore(device, this.acquired[i], null);
            if (this.staging[i] != null) this.staging[i].delete();
            this.fences[i] = VK_NULL_HANDLE;
            this.acquired[i] = VK_NULL_HANDLE;
            this.staging[i] = null;
        }
        for (int i = 0; i < this.rendered.length; i++) {
            if (this.rendered[i] != VK_NULL_HANDLE) vkDestroySemaphore(device, this.rendered[i], null);
            this.rendered[i] = VK_NULL_HANDLE;
        }
        if (this.commandPool != VK_NULL_HANDLE) vkDestroyCommandPool(device, this.commandPool, null);
        this.commandPool = VK_NULL_HANDLE;
    }

    private static void check(int result, String call) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(call + " returned VkResult " + result);
        }
    }
}
