package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 115 under #1822: {@code cacheFor} runs on every graphics pipeline
 * creation, so the per-device pipeline-cache registry is primitive instead of
 * a boxed {@code ConcurrentHashMap<Long, Long>} that allocated a {@code Long}
 * for the device address on every probe. Behind the volatile last-registered
 * slot the registry is an immutable snapshot probed lock-free (second-round
 * audit), rebuilt on the cold register/unregister/drop paths, so a lookup for
 * any other live device takes no monitor. The answers stay exact: an absent device
 * reads {@code 0} ({@code VK_NULL_HANDLE}), a device only ever gets its own
 * cache, re-registration replaces, the conditional unregister removes only
 * the entry naming that cache - including a registered {@code 0} handle,
 * told from an absent entry by presence, not by value - and drop removes
 * whatever the entry names. Fake device addresses are this test's own, so
 * the static registry never leaks into other tests.
 */
class VulkanPipelineCachePrimitiveRegistryContractTest {

    private static long device(int n) {
        return 0xDE71CE100000L + n;
    }

    private static long cache(int n) {
        return 0xCA5E10000000L + n;
    }

    /** Whether the published snapshot holds an entry for {@code dev}, by scanning its occupied cells. */
    private static boolean snapshotHolds(long dev) throws Exception {
        Field field = VulkanPipelineCache.class.getDeclaredField("snapshot");
        field.setAccessible(true);
        Object snap = field.get(null);
        Field keysField = snap.getClass().getDeclaredField("keys");
        keysField.setAccessible(true);
        Field occupiedField = snap.getClass().getDeclaredField("occupied");
        occupiedField.setAccessible(true);
        long[] keys = (long[]) keysField.get(snap);
        boolean[] occupied = (boolean[]) occupiedField.get(snap);
        for (int i = 0; i < keys.length; i++) {
            if (occupied[i] && keys[i] == dev) {
                return true;
            }
        }
        return false;
    }

    @Test
    void registryBehindTheSlotIsAnImmutableSnapshot() throws Exception {
        Field field = VulkanPipelineCache.class.getDeclaredField("snapshot");
        assertTrue(java.lang.reflect.Modifier.isVolatile(field.getModifiers()),
                "the snapshot must be published through a volatile reference");
        assertTrue(field.getType().getSimpleName().equals("RegistrySnapshot"),
                "the registry behind the slot must be the snapshot type, was " + field.getType());
    }

    @Test
    void rotatingDevicesEachAnswerFromTheSnapshot() {
        long[] devs = {device(10), device(11), device(12)};
        try {
            for (int i = 0; i < devs.length; i++) {
                VulkanPipelineCache.register(devs[i], cache(10 + i));
            }
            // Only the last registration sits in the slot; the others answer
            // from the snapshot, each with its own cache.
            for (int round = 0; round < 3; round++) {
                for (int i = 0; i < devs.length; i++) {
                    assertEquals(cache(10 + i), VulkanPipelineCache.cacheFor(devs[i]));
                }
            }
            VulkanPipelineCache.drop(devs[1]);
            assertEquals(0L, VulkanPipelineCache.cacheFor(devs[1]));
            assertEquals(cache(10), VulkanPipelineCache.cacheFor(devs[0]),
                    "dropping one device leaves the surviving snapshot entries intact");
            assertEquals(cache(12), VulkanPipelineCache.cacheFor(devs[2]));
        } finally {
            for (long dev : devs) {
                VulkanPipelineCache.drop(dev);
            }
        }
    }

    @Test
    void absentDeviceReadsNoCacheAndOwnCacheOnly() {
        long mine = device(1);
        long other = device(2);
        try {
            assertEquals(0L, VulkanPipelineCache.cacheFor(mine),
                    "an unregistered device has no cache");
            VulkanPipelineCache.register(mine, cache(1));
            VulkanPipelineCache.register(other, cache(2));
            assertEquals(cache(1), VulkanPipelineCache.cacheFor(mine));
            assertEquals(cache(2), VulkanPipelineCache.cacheFor(other),
                    "a device must never be handed another device's cache");
            VulkanPipelineCache.register(mine, cache(3));
            assertEquals(cache(3), VulkanPipelineCache.cacheFor(mine),
                    "re-registration replaces the previous cache");
        } finally {
            VulkanPipelineCache.drop(mine);
            VulkanPipelineCache.drop(other);
        }
        assertEquals(0L, VulkanPipelineCache.cacheFor(mine),
                "drop removes the entry whatever it names");
    }

    @Test
    void lastRegisteredSlotNeverServesARemovedOrForeignDevice() {
        long mine = device(6);
        long other = device(7);
        try {
            // The slot names the last registration; the other device still
            // answers from the table, never from the slot.
            VulkanPipelineCache.register(mine, cache(6));
            VulkanPipelineCache.register(other, cache(7));
            assertEquals(cache(6), VulkanPipelineCache.cacheFor(mine));
            assertEquals(cache(7), VulkanPipelineCache.cacheFor(other));
            // Dropping the slotted device clears the slot: it reads no
            // cache, and the surviving device is unaffected.
            VulkanPipelineCache.drop(other);
            assertEquals(0L, VulkanPipelineCache.cacheFor(other),
                    "a dropped device is never served from the slot");
            assertEquals(cache(6), VulkanPipelineCache.cacheFor(mine));
            // An unregister naming a different cache removes nothing, slot
            // included; the matching unregister removes the entry for good,
            // so a successor reusing the address starts from no cache.
            VulkanPipelineCache.register(mine, cache(8));
            VulkanPipelineCache.unregister(mine, cache(6));
            assertEquals(cache(8), VulkanPipelineCache.cacheFor(mine),
                    "a non-matching unregister keeps the live entry");
            VulkanPipelineCache.unregister(mine, cache(8));
            assertEquals(0L, VulkanPipelineCache.cacheFor(mine),
                    "a successor reusing the address is not served the dead cache");
            VulkanPipelineCache.register(mine, cache(9));
            assertEquals(cache(9), VulkanPipelineCache.cacheFor(mine));
        } finally {
            VulkanPipelineCache.drop(mine);
            VulkanPipelineCache.drop(other);
        }
    }

    @Test
    void conditionalUnregisterRemovesOnlyTheEntryNamingThatCache() {
        long dev = device(4);
        try {
            VulkanPipelineCache.register(dev, cache(4));
            VulkanPipelineCache.unregister(dev, cache(99));
            assertEquals(cache(4), VulkanPipelineCache.cacheFor(dev),
                    "an unregister naming a different cache must not drop the live entry");
            VulkanPipelineCache.unregister(dev, cache(4));
            assertEquals(0L, VulkanPipelineCache.cacheFor(dev));
        } finally {
            VulkanPipelineCache.drop(dev);
        }
    }

    @Test
    void registeredZeroHandleUnregistersByPresenceNotValue() throws Exception {
        long dev = device(5);
        try {
            VulkanPipelineCache.register(dev, 0L);
            assertTrue(snapshotHolds(dev), "a registered 0 handle is a live entry");
            VulkanPipelineCache.unregister(dev, cache(5));
            assertTrue(snapshotHolds(dev),
                    "an unregister naming another cache keeps the 0-handle entry");
            VulkanPipelineCache.unregister(dev, 0L);
            assertTrue(!snapshotHolds(dev),
                    "an unregister naming the 0 handle removes its entry");
        } finally {
            VulkanPipelineCache.drop(dev);
        }
    }
}
