package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkCommandBufferAllocateInfo;
import org.lwjgl.vulkan.VkCommandBufferBeginInfo;
import org.lwjgl.vulkan.VkCommandPoolCreateInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceProperties;
import org.lwjgl.vulkan.VkPhysicalDeviceVulkan13Features;
import org.lwjgl.vulkan.VkQueue;
import org.lwjgl.vulkan.VkQueueFamilyProperties;
import org.lwjgl.vulkan.VkSubmitInfo;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.vulkan.hal.TransientAttachmentSlab;
import org.soutalab.facet.vulkan.hud.HudCacheRuntime;
import org.soutalab.facet.vulkan.hud.HudCacheTarget;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK13.*;

/**
 * Where a mod's own-program HUD drawing lands while the HUD cache captures, read back from a real device.
 * <p>
 * Such drawing goes through {@link VulkanDirectGlSink}, which used to know the frame's image alone: during a
 * rebuild it painted the frame, so its picture was on screen for one frame in every rebuild and missing from
 * the frames the cache served in between. The production sink and the recorder's production route to the cache
 * record here into real images. A clear stands for a draw: both reach the image through the same bracket, and
 * a clear needs no shader. What stays with an in-game leg is the draw's own viewport under the bracket.
 */
class DirectGlHudCaptureLavapipeTest {

    private static final int SIZE = 8;
    private static final int COLOR = VK_FORMAT_R8G8B8A8_UNORM;
    private static final int DEPTH = VK_FORMAT_D32_SFLOAT;
    private static final int RED = 0xFF0000FF;
    private static final int GREEN = 0xFF00FF00;
    private static final int BLUE = 0xFFFF0000;

    private Object previousAuthority;

    @BeforeEach
    void setUp() throws Exception {
        DirectGlFrameBridge.unbindFrame();
        this.previousAuthority = staticField(FrameCoordinator.class, "packWindowAuthority").get(null);
    }

    @AfterEach
    void tearDown() throws Exception {
        DirectGlFrameBridge.unbindFrame();
        staticField(FrameCoordinator.class, "packWindowAuthority").set(null, this.previousAuthority);
        Method reset = HudCacheRuntime.class.getDeclaredMethod("resetForTest");
        reset.setAccessible(true);
        reset.invoke(null);
    }

    @Test
    void hudDrawingLandsInTheCacheOnlyWhileItCaptures() throws Exception {
        try (Device gpu = Device.open()) {
            HudCacheTarget frame = gpu.target();
            HudCacheTarget cache = gpu.target();
            Lane2ImmediateRecorder recorder = TestInstances.allocate(Lane2ImmediateRecorder.class);
            field(Lane2ImmediateRecorder.class, "hudBackFacePass").set(recorder, new HudCacheRuntime.BackFacePass());
            staticField(HudCacheRuntime.class, "enabled").set(null, true);
            staticField(HudCacheRuntime.class, "target").set(null, cache);
            staticField(HudCacheRuntime.class, "backFaceNeedsClear").set(null, true);

            // The frame draws into the presented image, which is stored upside down.
            FrameCoordinator coordinator = new FrameCoordinator(null, null);
            FrameCoordinator.FlipLatch latch = (FrameCoordinator.FlipLatch)
                    field(FrameCoordinator.class, "mainTargetFlipLatch").get(coordinator);
            latch.latch(coordinator.frameId, true);

            var constructor = VulkanContext.class.getDeclaredConstructor();
            constructor.setAccessible(true);
            VulkanDirectGlSink sink = new VulkanDirectGlSink(constructor.newInstance(), null, null);

            gpu.record(cmd -> {
                gpu.toAttachment(cmd, frame.faceImage(HudCacheTarget.FRONT), VK_IMAGE_ASPECT_COLOR_BIT);
                gpu.toAttachment(cmd, frame.depthImage(), VK_IMAGE_ASPECT_DEPTH_BIT);
                DirectGlFrameBridge.bindFrame(cmd, targets(frame), new DirectGlFrameBridge.MainImages(
                        frame.faceImage(HudCacheTarget.FRONT), VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                        frame.depthImage(), VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, false));
                DirectGlFrameBridge.registerHudCaptureSource(new DirectGlFrameBridge.HudCaptureSource() {
                    @Override
                    public boolean active() {
                        return recorder.hudCacheRedirectActive;
                    }

                    @Override
                    public DirectGlFrameBridge.HudCapture open(VkCommandBuffer buffer, MemoryStack stack,
                                                               ActiveRenderTargets main) {
                        return recorder.facet$openHudCaptureForDirectGl(buffer, stack, main);
                    }
                });

                fill(sink, RED, 0, SIZE);
                recorder.hudCacheRedirectActive = true;
                fill(sink, GREEN, 0, 2);
                recorder.hudCacheRedirectActive = false;
                fill(sink, BLUE, 0, 2);
                // The same rebuild again: what the cache already holds stays.
                recorder.hudCacheRedirectActive = true;
                fill(sink, BLUE, 4, 1);
                sink.closeHeldMainRendering(cmd);
            });

            assertRows(gpu.rows(frame.faceImage(HudCacheTarget.FRONT)), "frame",
                    RED, RED, RED, RED, RED, RED, BLUE, BLUE);
            assertRows(gpu.rows(cache.faceImage(HudCacheTarget.BACK)), "cache",
                    GREEN, GREEN, 0, 0, BLUE, 0, 0, 0);
        }
    }

    private static void fill(VulkanDirectGlSink sink, int abgr, int y, int height) {
        sink.framebufferOps().clearFramebuffer(0L, new DirectGlVulkanSink.ClearSpec(
                DirectGlVulkanSink.COLOR_ASPECT, (abgr & 0xFF) / 255.0f, (abgr >> 8 & 0xFF) / 255.0f,
                (abgr >> 16 & 0xFF) / 255.0f, (abgr >>> 24) / 255.0f, 1.0f, 0, true, 0, y, SIZE, height));
    }

    private static void assertRows(int[] actual, String image, int... expected) {
        for (int row = 0; row < SIZE; row++) {
            assertEquals(Integer.toHexString(expected[row]), Integer.toHexString(actual[row]),
                    image + " image, row " + row);
        }
    }

    private static ActiveRenderTargets targets(HudCacheTarget images) {
        return new ActiveRenderTargets(
                List.of(new ActiveRenderTargets.RenderTargetView(images.faceView(HudCacheTarget.FRONT), COLOR,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE)),
                new ActiveRenderTargets.RenderTargetView(images.depthView(), DEPTH,
                        ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE), SIZE, SIZE);
    }

    private static Field field(Class<?> owner, String name) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Field staticField(Class<?> owner, String name) throws Exception {
        return field(owner, name);
    }

    private interface Recording {
        void run(VkCommandBuffer cmd) throws Exception;
    }

    /** The least a device needs to record these commands and read an image back. */
    private static final class Device implements AutoCloseable {
        private final VkInstance instance;
        private VkDevice device;
        private VkQueue queue;
        private VkPhysicalDeviceMemoryProperties memory;
        private long pool;
        private VkCommandBuffer cmd;
        private long buffer;
        private long bufferMemory;
        private final java.util.ArrayList<HudCacheTarget> targets = new java.util.ArrayList<>();
        private TransientAttachmentSlab slab;

        private Device(VkInstance instance) {
            this.instance = instance;
        }

        static Device open() {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VkInstanceCreateInfo info = VkInstanceCreateInfo.calloc(stack).sType$Default()
                        .pApplicationInfo(VkApplicationInfo.calloc(stack).sType$Default()
                                .apiVersion(VK_API_VERSION_1_3));
                PointerBuffer pointer = stack.mallocPointer(1);
                int result;
                try {
                    result = vkCreateInstance(info, null, pointer);
                } catch (Throwable unavailable) {
                    Assumptions.abort("Vulkan loader unavailable: " + unavailable.getMessage());
                    return null;
                }
                Assumptions.assumeTrue(result == VK_SUCCESS, "Vulkan unavailable: " + result);
                Device device = new Device(new VkInstance(pointer.get(0), info));
                try {
                    device.create(stack);
                } catch (Throwable failure) {
                    device.close();
                    throw failure;
                }
                return device;
            }
        }

        private void create(MemoryStack stack) {
            IntBuffer count = stack.ints(0);
            vkEnumeratePhysicalDevices(this.instance, count, null);
            Assumptions.assumeTrue(count.get(0) > 0, "No Vulkan physical device");
            PointerBuffer devices = stack.mallocPointer(count.get(0));
            vkEnumeratePhysicalDevices(this.instance, count, devices);
            VkPhysicalDevice physical = null;
            int family = -1;
            for (int i = 0; i < devices.capacity(); i++) {
                VkPhysicalDevice candidate = new VkPhysicalDevice(devices.get(i), this.instance);
                VkPhysicalDeviceProperties properties = VkPhysicalDeviceProperties.calloc(stack);
                vkGetPhysicalDeviceProperties(candidate, properties);
                int graphics = graphicsFamily(stack, candidate);
                boolean software = properties.deviceType() == VK_PHYSICAL_DEVICE_TYPE_CPU;
                if (graphics >= 0 && (physical == null || software)) {
                    physical = candidate;
                    family = graphics;
                    if (software) {
                        break;
                    }
                }
            }
            Assumptions.assumeTrue(physical != null, "No graphics queue");
            this.memory = VkPhysicalDeviceMemoryProperties.calloc();
            vkGetPhysicalDeviceMemoryProperties(physical, this.memory);

            VkDeviceQueueCreateInfo.Buffer queues = VkDeviceQueueCreateInfo.calloc(1, stack);
            queues.get(0).sType$Default().queueFamilyIndex(family).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo info = VkDeviceCreateInfo.calloc(stack).sType$Default()
                    .pNext(VkPhysicalDeviceVulkan13Features.calloc(stack).sType$Default()
                            .dynamicRendering(true).synchronization2(true))
                    .pQueueCreateInfos(queues);
            PointerBuffer pointer = stack.mallocPointer(1);
            int result = vkCreateDevice(physical, info, null, pointer);
            Assumptions.assumeTrue(result == VK_SUCCESS, "No Vulkan 1.3 device: " + result);
            this.device = new VkDevice(pointer.get(0), physical, info);
            vkGetDeviceQueue(this.device, family, 0, pointer);
            this.queue = new VkQueue(pointer.get(0), this.device);

            LongBuffer handle = stack.mallocLong(1);
            check(vkCreateCommandPool(this.device, VkCommandPoolCreateInfo.calloc(stack).sType$Default()
                    .flags(VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT).queueFamilyIndex(family), null, handle));
            this.pool = handle.get(0);
            check(vkAllocateCommandBuffers(this.device, VkCommandBufferAllocateInfo.calloc(stack).sType$Default()
                    .commandPool(this.pool).level(VK_COMMAND_BUFFER_LEVEL_PRIMARY).commandBufferCount(1), pointer));
            this.cmd = new VkCommandBuffer(pointer.get(0), this.device);

            check(vkCreateBuffer(this.device, VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(SIZE * SIZE * 4L).usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT), null, handle));
            this.buffer = handle.get(0);
            VkMemoryRequirements needs = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(this.device, this.buffer, needs);
            check(vkAllocateMemory(this.device, VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(needs.size()).memoryTypeIndex(memoryType(needs.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT)),
                    null, handle));
            this.bufferMemory = handle.get(0);
            check(vkBindBufferMemory(this.device, this.buffer, this.bufferMemory, 0L));
            this.slab = new TransientAttachmentSlab(this.device,
                    memoryType(0xFFFFFFFF, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT));
        }

        private static int graphicsFamily(MemoryStack stack, VkPhysicalDevice candidate) {
            IntBuffer count = stack.ints(0);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, null);
            VkQueueFamilyProperties.Buffer families = VkQueueFamilyProperties.calloc(count.get(0), stack);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, count, families);
            for (int i = 0; i < families.capacity(); i++) {
                if ((families.get(i).queueFlags() & VK_QUEUE_GRAPHICS_BIT) != 0) {
                    return i;
                }
            }
            return -1;
        }

        private int memoryType(int bits, int wanted) {
            for (int i = 0; i < this.memory.memoryTypeCount(); i++) {
                if ((bits & 1 << i) != 0 && (this.memory.memoryTypes(i).propertyFlags() & wanted) == wanted) {
                    return i;
                }
            }
            throw new IllegalStateException("no memory type " + wanted);
        }

        /** Two colour images and a depth image of the test's size, made the way the cache makes its own. */
        HudCacheTarget target() {
            HudCacheTarget made = new HudCacheTarget(new HudCacheTarget.VulkanImages(this.device), this.slab,
                    COLOR, DEPTH);
            this.targets.add(made);
            made.allocate(SIZE, SIZE, COLOR, DEPTH);
            return made;
        }

        void record(Recording recording) throws Exception {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                check(vkResetCommandBuffer(this.cmd, 0));
                check(vkBeginCommandBuffer(this.cmd, VkCommandBufferBeginInfo.calloc(stack).sType$Default()
                        .flags(VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT)));
                recording.run(this.cmd);
                check(vkEndCommandBuffer(this.cmd));
                check(vkQueueSubmit(this.queue, VkSubmitInfo.calloc(stack).sType$Default()
                        .pCommandBuffers(stack.pointers(this.cmd)), VK_NULL_HANDLE));
                check(vkQueueWaitIdle(this.queue));
            }
        }

        void toAttachment(VkCommandBuffer cmd, long image, int aspect) {
            try (MemoryStack stack = MemoryStack.stackPush()) {
                FullscreenPassPipeline.transition(cmd, stack, image, aspect, VK_IMAGE_LAYOUT_UNDEFINED,
                        aspect == VK_IMAGE_ASPECT_COLOR_BIT ? VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL
                                : VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL,
                        VK_PIPELINE_STAGE_2_NONE, 0L,
                        VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_WRITE_BIT);
            }
        }

        /** {@return the first pixel of each row of an image resting in its attachment layout} */
        int[] rows(long image) throws Exception {
            record(cmd -> {
                try (MemoryStack stack = MemoryStack.stackPush()) {
                    FullscreenPassPipeline.transition(cmd, stack, image, VK_IMAGE_ASPECT_COLOR_BIT,
                            VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                            VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, VK_ACCESS_2_MEMORY_WRITE_BIT,
                            VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
                    VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
                    region.get(0).imageSubresource().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).layerCount(1);
                    region.get(0).imageExtent().set(SIZE, SIZE, 1);
                    vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, this.buffer, region);
                }
            });
            int[] rows = new int[SIZE];
            try (MemoryStack stack = MemoryStack.stackPush()) {
                PointerBuffer mapped = stack.mallocPointer(1);
                check(vkMapMemory(this.device, this.bufferMemory, 0L, VK_WHOLE_SIZE, 0, mapped));
                for (int row = 0; row < SIZE; row++) {
                    rows[row] = MemoryUtil.memGetInt(mapped.get(0) + row * SIZE * 4L);
                }
                vkUnmapMemory(this.device, this.bufferMemory);
            }
            return rows;
        }

        private static void check(int result) {
            if (result != VK_SUCCESS) {
                throw new IllegalStateException("Vulkan call failed with " + result);
            }
        }

        @Override
        public void close() {
            if (this.device != null) {
                vkDeviceWaitIdle(this.device);
                this.targets.forEach(HudCacheTarget::close);
                // The images retire into the shared queue; they must go before their device does.
                VulkanRetireQueue.flushFor(this.device.address());
                if (this.slab != null) {
                    this.slab.close();
                }
                vkDestroyBuffer(this.device, this.buffer, null);
                vkFreeMemory(this.device, this.bufferMemory, null);
                vkDestroyCommandPool(this.device, this.pool, null);
                vkDestroyDevice(this.device, null);
            }
            if (this.memory != null) {
                this.memory.free();
            }
            vkDestroyInstance(this.instance, null);
        }
    }
}
