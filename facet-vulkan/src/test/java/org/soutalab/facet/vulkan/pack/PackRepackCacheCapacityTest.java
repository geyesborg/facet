package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.PointerBuffer;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkApplicationInfo;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkDeviceCreateInfo;
import org.lwjgl.vulkan.VkDeviceQueueCreateInfo;
import org.lwjgl.vulkan.VkInstance;
import org.lwjgl.vulkan.VkInstanceCreateInfo;
import org.lwjgl.vulkan.VkPhysicalDevice;
import org.soutalab.facet.core.shader.PackVertexRepack;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.IntBuffer;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK13.*;

/**
 * A scene with more unchanging draws than {@link PackRepackCache} can hold must keep using the entries it has.
 * Evicting the oldest one instead rebuilt all of them every frame, one device memory allocation each. The cache runs
 * here against a real device, the way {@code PackLane2Windows} drives it.
 */
class PackRepackCacheCapacityTest {

    private static final int DRAWS = 70;
    private static final int CAPACITY = PackRepackCache.DEFAULT_MAX_PERSISTENT_ENTRIES;
    private static final List<PackVertexRepack.Attribute> ATTRIBUTES = List.of(
            new PackVertexRepack.Attribute("iris_Vertex", 3, PackVertexRepack.Scalar.FLOAT, 0));

    @Test
    void aSceneAboveTheCapacityKeepsItsEntries() {
        withCache((cache, repacked) -> {
            frame(cache, repacked, 0);
            frame(cache, repacked, 0);
            for (int i = 0; i < 20; i++) {
                assertEquals(CAPACITY, frame(cache, repacked, 0), "every entry is reused on frame " + i);
            }
            assertEquals(0L, cache.evictions());
        });
    }

    @Test
    void entriesNoDrawUsesAnyMoreMakeRoom() {
        withCache((cache, repacked) -> {
            frame(cache, repacked, 0);
            frame(cache, repacked, 0);
            for (int i = 0; i <= PackRepackCache.EVICTION_IDLE_FRAMES + 1; i++) {
                frame(cache, repacked, 1);
            }
            assertEquals(CAPACITY, frame(cache, repacked, 1), "the new scene took over the whole cache");
            assertEquals(CAPACITY, cache.evictions(), "each old entry was evicted once");
        });
    }

    @Test
    void anEntryUsedOnlyEveryFewFramesStays() {
        withCache((cache, repacked) -> {
            frame(cache, repacked, 0);
            frame(cache, repacked, 0);
            for (int i = 0; i < 6; i++) {
                frame(cache, repacked, 1);
                frame(cache, repacked, 1);
                assertEquals(CAPACITY, frame(cache, repacked, 0));
            }
        });
    }

    /** Draws one frame of {@code scene} and returns how many of its draws were served by the persistent tier. */
    private static long frame(PackRepackCache cache, MemorySegment repacked, int scene) {
        cache.beginFrame();
        long hits = cache.persistentHits();
        for (int draw = 0; draw < DRAWS; draw++) {
            byte[] source = new byte[128];
            source[0] = (byte) draw;
            source[1] = (byte) scene;
            var key = cache.buildKey(source, 8, PackVertexRepack.GL_QUADS, -1, -1,
                    PackVertexRepack.DrawConstants.NONE, ATTRIBUTES);
            if (cache.lookup(key) == null
                    && cache.storePersistentIfAdmitted(key, 36, repacked.byteSize(), repacked) == null) {
                cache.recordIntraFrame(key, 1L, 0L, 36);
            }
        }
        return cache.persistentHits() - hits;
    }

    private interface Body {
        void run(PackRepackCache cache, MemorySegment repacked);
    }

    private static void withCache(Body body) {
        VkInstance instance = null;
        VkDevice device = null;
        try (MemoryStack stack = MemoryStack.stackPush(); Arena arena = Arena.ofConfined()) {
            VkInstanceCreateInfo instanceInfo = VkInstanceCreateInfo.calloc(stack).sType$Default()
                    .pApplicationInfo(VkApplicationInfo.calloc(stack).sType$Default().apiVersion(VK_API_VERSION_1_3));
            PointerBuffer handle = stack.mallocPointer(1);
            int result;
            try {
                result = vkCreateInstance(instanceInfo, null, handle);
            } catch (Throwable error) {
                Assumptions.assumeTrue(false, "Vulkan loader unavailable: " + error.getMessage());
                return;
            }
            Assumptions.assumeTrue(result == VK_SUCCESS, "vkCreateInstance failed: " + result);
            instance = new VkInstance(handle.get(0), instanceInfo);
            IntBuffer count = stack.ints(0);
            vkEnumeratePhysicalDevices(instance, count, null);
            Assumptions.assumeTrue(count.get(0) > 0, "No Vulkan physical devices available");
            PointerBuffer devices = stack.mallocPointer(count.get(0));
            vkEnumeratePhysicalDevices(instance, count, devices);
            VkPhysicalDevice physical = new VkPhysicalDevice(devices.get(0), instance);
            VkDeviceQueueCreateInfo.Buffer queue = VkDeviceQueueCreateInfo.calloc(1, stack);
            queue.get(0).sType$Default().queueFamilyIndex(0).pQueuePriorities(stack.floats(1.0f));
            VkDeviceCreateInfo deviceInfo = VkDeviceCreateInfo.calloc(stack).sType$Default().pQueueCreateInfos(queue);
            assertEquals(VK_SUCCESS, vkCreateDevice(physical, deviceInfo, null, handle));
            device = new VkDevice(handle.get(0), physical, deviceInfo);
            try (PackRepackCache cache = new PackRepackCache(physical, device, 2,
                    PackRepackCache.DEFAULT_MIN_PERSISTENT_VERTICES, PackRepackCache.DEFAULT_MAX_PERSISTENT_BYTES,
                    CAPACITY, PackRepackCache.PersistentMode.HOST_VISIBLE)) {
                body.run(cache, arena.allocate(36L * 12L));
            }
        } finally {
            if (device != null) {
                vkDestroyDevice(device, null);
            }
            if (instance != null) {
                vkDestroyInstance(instance, null);
            }
        }
    }
}
