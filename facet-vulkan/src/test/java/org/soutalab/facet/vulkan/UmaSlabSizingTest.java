package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.soutalab.facet.vulkan.hal.SlabAllocator;
import org.soutalab.facet.vulkan.hal.VulkanMemoryProfile;

import java.lang.reflect.Field;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * memred-m1 (issue #4619, PREREG-B): on a UMA device the context slab pools use 16 MiB slabs
 * with the slab cap scaled by four, so the per-band tail waste the memprofhd1 census measured
 * (664,350,720 bytes free inside slabs holding 140,955,648 bytes used) shrinks while every
 * pool's capacity ceiling (cap x slab size) stays exactly where it was. Non-UMA devices keep
 * the standard 64 MiB sizing. These tests execute the real pool factories against a shell
 * context, following {@link FrameTargetPoolSeparationTest}'s wiring.
 */
class UmaSlabSizingTest {

    private final VkPhysicalDeviceMemoryProperties memoryProperties =
            VkPhysicalDeviceMemoryProperties.calloc();

    @AfterEach
    void freeMemoryProperties() {
        this.memoryProperties.free();
    }

    private static void setField(Object target, String name, Object value)
            throws ReflectiveOperationException {
        Field field = VulkanContext.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object field(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static int intField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getInt(target);
    }

    private VulkanContext contextShell(VulkanMemoryProfile profile)
            throws ReflectiveOperationException {
        long base = this.memoryProperties.address();
        org.lwjgl.system.MemoryUtil.memPutInt(base + VkPhysicalDeviceMemoryProperties.MEMORYTYPECOUNT, 2);
        for (int i = 0; i < 2; i++) {
            org.lwjgl.system.MemoryUtil.memPutInt(base + VkPhysicalDeviceMemoryProperties.MEMORYTYPES
                    + (long) i * org.lwjgl.vulkan.VkMemoryType.SIZEOF
                    + org.lwjgl.vulkan.VkMemoryType.PROPERTYFLAGS,
                    VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT
                            | VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT
                            | VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        }
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        setField(context, "memoryProperties", this.memoryProperties);
        setField(context, "device", TestInstances.allocate(VkDevice.class));
        setField(context, "commandPool", 42L);
        setField(context, "usable", true);
        setField(context, "deviceLocalSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "hostVisibleSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "deviceLocalImageSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "frameTargetImageSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "deviceName", "test-device");
        setField(context, "memoryProfile", profile);
        return context;
    }

    @Test
    void umaPoolsUseQuarterSizeSlabsWithQuadrupledCaps() throws ReflectiveOperationException {
        VulkanContext context = contextShell(VulkanMemoryProfile.UMA_ZERO_COPY);

        SlabAllocator image = context.facet$deviceLocalImageSlabs(0x3);
        assertEquals(VulkanContext.UMA_SLAB_SIZE_BYTES, (long) field(image, "slabSizeBytes"),
                "UMA image pool slabs are 16 MiB");
        assertEquals(32, intField(image, "maxSlabs"),
                "UMA image pool cap scales by four, keeping the 512 MiB ceiling");

        SlabAllocator frameTarget = context.facet$frameTargetImageSlabs(0x3);
        assertEquals(VulkanContext.UMA_SLAB_SIZE_BYTES, (long) field(frameTarget, "slabSizeBytes"),
                "UMA frame-target pool slabs are 16 MiB");
        assertEquals(192, intField(frameTarget, "maxSlabs"),
                "UMA frame-target pool cap scales by four, keeping the 3 GiB ceiling");

        assertEquals(16L * 1024 * 1024, VulkanContext.UMA_SLAB_SIZE_BYTES,
                "the UMA slab size is the pre-registered 16 MiB constant");
        assertEquals(SlabAllocator.DEFAULT_SLAB_SIZE,
                VulkanContext.UMA_SLAB_SIZE_BYTES * VulkanContext.UMA_SLAB_CAP_MULTIPLIER,
                "size x multiplier reproduces the standard slab, so ceilings are preserved");
    }

    @Test
    void nonUmaPoolsKeepTheStandardSizing() throws ReflectiveOperationException {
        VulkanContext context = contextShell(VulkanMemoryProfile.DGPU_STAGED);

        SlabAllocator image = context.facet$deviceLocalImageSlabs(0x3);
        assertEquals(SlabAllocator.DEFAULT_SLAB_SIZE, (long) field(image, "slabSizeBytes"),
                "a staged discrete device keeps 64 MiB slabs");
        assertEquals(8, intField(image, "maxSlabs"),
                "a staged discrete device keeps the cap of 8");

        SlabAllocator frameTarget = context.facet$frameTargetImageSlabs(0x3);
        assertEquals(SlabAllocator.DEFAULT_SLAB_SIZE, (long) field(frameTarget, "slabSizeBytes"),
                "a staged discrete device keeps 64 MiB frame-target slabs");
        assertEquals(48, intField(frameTarget, "maxSlabs"),
                "a staged discrete device keeps the frame-target cap of 48");
    }
}
