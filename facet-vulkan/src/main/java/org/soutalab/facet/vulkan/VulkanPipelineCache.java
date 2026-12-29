package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;

import java.nio.LongBuffer;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

/**
 * One device's Vulkan pipeline cache: its on-disk persistence and the per-device registry of live caches,
 * split out of {@code VulkanContext} (#449). Behaviour is unchanged from the in-context original.
 */
final class VulkanPipelineCache {

    private long handle = VK_NULL_HANDLE;

    /**
     * The pipeline caches of every live device, keyed by device address.
     * <p>
     * Every pipeline used to be created with no cache: each first use of a state combination compiled from scratch, in
     * every session, on the frame that needed it. The cache is seeded from {@code facet/pipeline-cache.bin} under the
     * game directory and written back when the device is destroyed; the driver validates the header (vendor, device,
     * cache UUID) and ignores data from another device or driver version, so a stale file costs nothing.
     * <p>
     * A pipeline cache is a child object of the device that created it, so the registry is keyed by device: this used
     * to be a single static slot holding the most recently created context's cache, and the static pipeline creation
     * below paired it with whatever device the caller passed. With two contexts alive (the window backend beside a
     * world backend, or a second terrain backend, which gets its own device) one device's pipelines were created
     * through the other device's cache - a validation violation and undefined behaviour (BH10-06). Entries are
     * registered at creation and removed on every teardown path, so a destroyed or device-lost context's cache is
     * never served again, not even to a successor device that reuses the address.
     */
    /**
     * Primitive form of the registry above (perf seat 115 under #1822):
     * {@code cacheFor} runs on every graphics pipeline creation, and the boxed
     * {@code ConcurrentHashMap<Long, Long>} allocated a {@code Long} for the
     * device address on every probe and another for the handle on every hit.
     * The answers stay exact: an absent device reads {@code 0}, which is
     * exactly {@code VK_NULL_HANDLE}, and the conditional unregister keeps its
     * remove-only-if-it-still-names-this-cache meaning (a registered {@code 0}
     * handle is told from an absent entry by presence, as the boxed form told
     * it by a non-null value).
     * <p>
     * The most recently registered device sits in a volatile slot in front of
     * the table: one immutable {device, handle} pair, replaced whole under
     * the registry lock by register and cleared under the same lock by an
     * unregister or drop that removes that device's entry. {@code cacheFor}
     * reads the slot once - a hit needs no monitor, and the pair can never
     * tear, so a device is never handed another device's cache.
     * <p>
     * Behind the slot the registry is an immutable open-addressing snapshot
     * (second-round audit, seat 115), rebuilt on the cold register/unregister/
     * drop paths under the lock and published through a volatile reference,
     * so a lookup for any other live device - the window backend beside a
     * world backend, or a second terrain backend on its own device - probes
     * it lock-free instead of taking a monitor on every pipeline creation.
     * A lookup racing a teardown linearizes at its slot or snapshot read, the
     * same answer the locked table gave a lookup that won the lock first;
     * once unregister/drop returns, neither the slot nor the snapshot names
     * the removed device, so a successor device that reuses the address is
     * never served the dead cache. Lookups never write the slot, so rotating
     * devices pay no volatile write per lookup.
     */
    private static final Object REGISTRY_LOCK = new Object();

    /** The immutable registry snapshot; replaced whole under {@link #REGISTRY_LOCK}, probed lock-free. */
    private static volatile RegistrySnapshot snapshot = RegistrySnapshot.EMPTY;

    /** The last registered {deviceAddress, cacheHandle} pair, or null. Written only under the registry lock. */
    private static volatile long[] lastRegistered;

    static void register(long deviceAddress, long cacheHandle) {
        synchronized (REGISTRY_LOCK) {
            snapshot = snapshot.with(deviceAddress, cacheHandle);
            lastRegistered = new long[] {deviceAddress, cacheHandle};
        }
    }

    /** The pipeline cache created on {@code deviceAddress}, or {@code VK_NULL_HANDLE} if it has none. */
    static long cacheFor(long deviceAddress) {
        long[] last = lastRegistered;
        if (last != null && last[0] == deviceAddress) {
            return last[1];
        }
        return snapshot.get(deviceAddress);
    }

    /** Removes the entry for {@code deviceAddress} if it still names {@code cacheHandle}. */
    static void unregister(long deviceAddress, long cacheHandle) {
        synchronized (REGISTRY_LOCK) {
            if (snapshot.hasEntry(deviceAddress, cacheHandle)) {
                snapshot = snapshot.without(deviceAddress);
                long[] last = lastRegistered;
                if (last != null && last[0] == deviceAddress) {
                    lastRegistered = null;
                }
            }
        }
    }

    /** Removes whatever entry {@code deviceAddress} has; for teardown paths that must not serve the device again. */
    static void drop(long deviceAddress) {
        synchronized (REGISTRY_LOCK) {
            snapshot = snapshot.without(deviceAddress);
            long[] last = lastRegistered;
            if (last != null && last[0] == deviceAddress) {
                lastRegistered = null;
            }
        }
    }

    /**
     * One immutable generation of the registry: open addressing over primitive
     * arrays, load at most one half, presence kept apart from the value so a
     * registered {@code 0} handle and a {@code 0} device address both stay
     * exact. Rebuilt whole on every cold change; never mutated after publish.
     */
    private static final class RegistrySnapshot {

        static final RegistrySnapshot EMPTY =
                new RegistrySnapshot(new long[0], new long[0], new boolean[0]);

        private final long[] keys;
        private final long[] values;
        private final boolean[] occupied;

        private RegistrySnapshot(long[] keys, long[] values, boolean[] occupied) {
            this.keys = keys;
            this.values = values;
            this.occupied = occupied;
        }

        private static int slot(long deviceAddress, int mask) {
            return (int) ((deviceAddress * 0x9E3779B97F4A7C15L) >>> 32) & mask;
        }

        long get(long deviceAddress) {
            if (keys.length == 0) {
                return VK_NULL_HANDLE;
            }
            int mask = keys.length - 1;
            int cell = slot(deviceAddress, mask);
            while (occupied[cell]) {
                if (keys[cell] == deviceAddress) {
                    return values[cell];
                }
                cell = (cell + 1) & mask;
            }
            return VK_NULL_HANDLE;
        }

        boolean hasEntry(long deviceAddress, long cacheHandle) {
            if (keys.length == 0) {
                return false;
            }
            int mask = keys.length - 1;
            int cell = slot(deviceAddress, mask);
            while (occupied[cell]) {
                if (keys[cell] == deviceAddress) {
                    return values[cell] == cacheHandle;
                }
                cell = (cell + 1) & mask;
            }
            return false;
        }

        RegistrySnapshot with(long deviceAddress, long cacheHandle) {
            return rebuild(deviceAddress, cacheHandle, true);
        }

        RegistrySnapshot without(long deviceAddress) {
            // An absent drop changes nothing, so it republishes nothing.
            if (keys.length == 0) {
                return this;
            }
            int mask = keys.length - 1;
            int cell = slot(deviceAddress, mask);
            while (occupied[cell]) {
                if (keys[cell] == deviceAddress) {
                    return rebuild(deviceAddress, VK_NULL_HANDLE, false);
                }
                cell = (cell + 1) & mask;
            }
            return this;
        }

        private RegistrySnapshot rebuild(long deviceAddress, long cacheHandle, boolean keep) {
            int count = keep ? 1 : 0;
            for (int i = 0; i < keys.length; i++) {
                if (occupied[i] && keys[i] != deviceAddress) {
                    count++;
                }
            }
            if (count == 0) {
                return EMPTY;
            }
            int capacity = 8;
            while (capacity < count * 2) {
                capacity <<= 1;
            }
            long[] newKeys = new long[capacity];
            long[] newValues = new long[capacity];
            boolean[] newOccupied = new boolean[capacity];
            int mask = capacity - 1;
            for (int i = 0; i < keys.length; i++) {
                if (occupied[i] && keys[i] != deviceAddress) {
                    insert(newKeys, newValues, newOccupied, mask, keys[i], values[i]);
                }
            }
            if (keep) {
                insert(newKeys, newValues, newOccupied, mask, deviceAddress, cacheHandle);
            }
            return new RegistrySnapshot(newKeys, newValues, newOccupied);
        }

        private static void insert(long[] keys, long[] values, boolean[] occupied, int mask,
                long deviceAddress, long cacheHandle) {
            int cell = slot(deviceAddress, mask);
            while (occupied[cell]) {
                cell = (cell + 1) & mask;
            }
            occupied[cell] = true;
            keys[cell] = deviceAddress;
            values[cell] = cacheHandle;
        }
    }

    private static final java.nio.file.Path PIPELINE_CACHE_FILE = resolvePipelineCacheFile();

    private static java.nio.file.Path resolvePipelineCacheFile() {
        String configured = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.vulkan.pipelineCacheFile");
        return configured != null ? java.nio.file.Paths.get(configured)
                : java.nio.file.Paths.get(System.getProperty("user.dir"), "facet", "pipeline-cache.bin");
    }

    private static java.nio.file.Path pipelineCacheFile() {
        return PIPELINE_CACHE_FILE;
    }

    void create(org.lwjgl.vulkan.VkDevice device, boolean disabled) {
        if (disabled) {
            return;
        }
        byte[] seed = null;
        try {
            java.nio.file.Path file = pipelineCacheFile();
            if (java.nio.file.Files.isRegularFile(file)) {
                seed = java.nio.file.Files.readAllBytes(file);
            }
        } catch (java.io.IOException | RuntimeException error) {
            System.out.println("[Facet] FACET_PIPELINE_CACHE unreadable, starting empty: " + error);
        }
        java.nio.ByteBuffer initial = seed == null || seed.length == 0 ? null : MemoryUtil.memAlloc(seed.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (initial != null) {
                initial.put(seed).flip();
            }
            org.lwjgl.vulkan.VkPipelineCacheCreateInfo info = org.lwjgl.vulkan.VkPipelineCacheCreateInfo.calloc(stack)
                    .sType$Default().pInitialData(initial);
            LongBuffer handle = stack.mallocLong(1);
            int result = org.lwjgl.vulkan.VK10.vkCreatePipelineCache(device, info, null, handle);
            if (result != VK_SUCCESS && initial != null) {
                // A rejected seed is not a reason to have no cache at all.
                info.pInitialData(null);
                result = org.lwjgl.vulkan.VK10.vkCreatePipelineCache(device, info, null, handle);
            }
            if (result == VK_SUCCESS) {
                this.handle = handle.get(0);
                register(device.address(), this.handle);
                System.out.println("[Facet] FACET_PIPELINE_CACHE created seedBytes=" + (seed == null ? 0 : seed.length));
            }
        } finally {
            if (initial != null) {
                MemoryUtil.memFree(initial);
            }
        }
    }

    /** Writes the cache back (atomically) and destroys it; called before the device is destroyed. */
    void saveAndDestroy(org.lwjgl.vulkan.VkDevice device) {
        if (this.handle == VK_NULL_HANDLE) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            org.lwjgl.PointerBuffer size = stack.mallocPointer(1);
            if (org.lwjgl.vulkan.VK10.vkGetPipelineCacheData(device, this.handle, size, null) == VK_SUCCESS
                    && size.get(0) > 0) {
                java.nio.ByteBuffer data = MemoryUtil.memAlloc((int) size.get(0));
                try {
                    if (org.lwjgl.vulkan.VK10.vkGetPipelineCacheData(device, this.handle, size, data)
                            == VK_SUCCESS) {
                        byte[] bytes = new byte[(int) size.get(0)];
                        data.get(bytes);
                        java.nio.file.Path file = pipelineCacheFile();
                        java.nio.file.Files.createDirectories(file.getParent());
                        java.nio.file.Path temporary = file.resolveSibling(file.getFileName() + ".tmp");
                        java.nio.file.Files.write(temporary, bytes);
                        java.nio.file.Files.move(temporary, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                                java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                    }
                } finally {
                    MemoryUtil.memFree(data);
                }
            }
        } catch (java.io.IOException | RuntimeException error) {
            System.out.println("[Facet] FACET_PIPELINE_CACHE not saved: " + error);
        } finally {
            org.lwjgl.vulkan.VK10.vkDestroyPipelineCache(device, this.handle, null);
            unregister(device.address(), this.handle);
            this.handle = VK_NULL_HANDLE;
        }
    }

}
