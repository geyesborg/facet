package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkPhysicalDeviceMemoryProperties;
import org.soutalab.facet.vulkan.hal.SlabAllocator;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Prescription (f): the GL-less frame target's chain-pair population gets a slab pool of its own,
 * so a shader pack's framebuffer identities cannot starve the bounded image tenants again.
 * <p>
 * The pool factories are pure CPU wiring - they read the memory properties struct, pick the
 * device-local type, and cache one {@link SlabAllocator} per pool per type - so the separation
 * arithmetic is executed here against a real properties struct: the dedicated pool and the shared
 * pool come back as distinct, correctly named, correctly capped allocators for the same memory
 * type. What remains structural is the population marks inside {@code GllessFrameTarget}'s
 * device-bound allocation paths, documented per docs/test-contracts.md.
 */
class FrameTargetPoolSeparationTest {

    private final VkPhysicalDeviceMemoryProperties memoryProperties =
            VkPhysicalDeviceMemoryProperties.calloc();

    @AfterEach
    void freeMemoryProperties() {
        this.memoryProperties.free();
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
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

    /** A shell context whose memory properties advertise two device-local memory types. */
    private VulkanContext contextShell() throws ReflectiveOperationException {
        long base = this.memoryProperties.address();
        org.lwjgl.system.MemoryUtil.memPutInt(base + VkPhysicalDeviceMemoryProperties.MEMORYTYPECOUNT, 2);
        for (int i = 0; i < 2; i++) {
            org.lwjgl.system.MemoryUtil.memPutInt(base + VkPhysicalDeviceMemoryProperties.MEMORYTYPES
                    + (long) i * org.lwjgl.vulkan.VkMemoryType.SIZEOF
                    + org.lwjgl.vulkan.VkMemoryType.PROPERTYFLAGS,
                    VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        }
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        setField(context, "memoryProperties", this.memoryProperties);
        setField(context, "device", TestInstances.allocate(VkDevice.class));
        setField(context, "commandPool", 42L);
        setField(context, "usable", true);
        setField(context, "frameTargetImageSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "deviceLocalImageSlabsByType", new HashMap<Integer, SlabAllocator>());
        setField(context, "deviceName", "test-device");
        return context;
    }

    // ---- Execution tests ----------------------------------------------------------

    @Test
    void theContextOwnsADedicatedFrameTargetImagePoolCappedAt48() throws ReflectiveOperationException {
        VulkanContext context = contextShell();
        SlabAllocator dedicated = context.facet$frameTargetImageSlabs(0x3);

        assertEquals("frameTargetImage", dedicated.name(),
                "the dedicated pool is named frameTargetImage, so a refusal is attributable");
        assertEquals(48, intField(dedicated, "maxSlabs"),
                "the dedicated pool caps at 48 slabs");
        assertEquals(SlabAllocator.DEFAULT_SLAB_SIZE, (long) field(dedicated, "slabSizeBytes"),
                "the dedicated pool uses the standard 64 MiB slab");
        assertSame(dedicated, context.facet$frameTargetImageSlabs(0x3),
                "the dedicated pool is cached per memory type - a second ask does not mint another");
    }

    @Test
    void theSharedImagePoolKeepsItsCapOf8() throws ReflectiveOperationException {
        VulkanContext context = contextShell();
        SlabAllocator shared = context.facet$deviceLocalImageSlabs(0x3);

        assertEquals("deviceLocalImage", shared.name(),
                "separating the chain pairs does not rename the shared image pool");
        assertEquals(8, intField(shared, "maxSlabs"),
                "separating the chain pairs does not raise the shared image pool's cap");
        assertSame(shared, context.facet$deviceLocalImageSlabs(0x3),
                "the shared pool is cached per memory type");
    }

    @Test
    void theTwoPoolsAreSeparateLedgersForTheSameMemoryType() throws ReflectiveOperationException {
        VulkanContext context = contextShell();
        SlabAllocator dedicated = context.facet$frameTargetImageSlabs(0x3);
        SlabAllocator shared = context.facet$deviceLocalImageSlabs(0x3);

        assertNotSame(dedicated, shared,
                "the separation itself: one memory type answers two distinct pool ledgers,"
                        + " so chain-pair holdings cannot occupy the bounded tenants' slabs");
    }

    // ---- Documented structural exceptions (docs/test-contracts.md) -------------------

    /**
     * Structural exception: the pool-choice dispatch inside {@code allocateImage} and the
     * population marks (chain pairs and the shared depth store in the dedicated pool, the frame
     * itself and the default pair in the shared pool) sit inside device-bound image creation -
     * a slab allocation performs {@code vkAllocateMemory}, so no CPU-only run can observe which
     * pool a given image landed in. The pins below keep the marks and the dispatch legible.
     */
    @Test
    void theOneAllocatorDispatchesOnThePoolFlag() throws IOException {
        String allocator = methodSlice(frameTargetSource(),
                "private AllocatedImage allocateImage(boolean color", 7000);
        assertTrue(allocator.contains("boolean frameTargetPool"),
                "the allocator takes the pool choice as an argument, so there is still one creation path");
        assertTrue(allocator.contains("facet$frameTargetImageSlabs(requirements.memoryTypeBits())"),
                "the dedicated population allocates from the frame-target image pool");
        assertTrue(allocator.contains("facet$deviceLocalImageSlabs(requirements.memoryTypeBits())"),
                "the bounded population still allocates from the shared image pool");
    }

    @Test
    void chainPairsAndTheSharedDepthStoreAreTheDedicatedPopulation() throws IOException {
        String source = frameTargetSource();
        assertTrue(source.contains("new Pair(\"chain-\" + Long.toHexString(identity), true)"),
                "a chain pair is born marked for the dedicated pool");
        assertTrue(source.contains("new Pair(\"default\", false)"),
                "the default pair is born marked for the shared pool");
        String sharedDepth = methodSlice(source, "private AllocatedImage ensureSharedDepth", 2000);
        assertTrue(sharedDepth.contains(
                        "allocateImage(false, width, height, TargetFormatClass.RGBA8_UNORM, true)"),
                "the shared depth store allocates into the dedicated pool");
    }

    @Test
    void aPairsAllocationsFollowItsMark() throws IOException {
        String ensure = methodSlice(frameTargetSource(),
                "private void ensure(int requestedWidth, int requestedHeight, long sharedKey, "
                        + "AllocatedImage sharedDepth,\n", 4500);
        assertTrue(ensure.contains("wantedClass,\n                        this.dedicatedPool)"),
                "a pair's colour image follows the pair's pool mark");
        assertTrue(ensure.contains("TargetFormatClass.RGBA8_UNORM, this.dedicatedPool)"),
                "a pair's own depth image follows the pair's pool mark");
        String extras = methodSlice(frameTargetSource(), "private void ensureExtras(int attachments)", 2600);
        assertTrue(extras.contains("this.formatClass,\n                            this.dedicatedPool)"),
                "a pair's extra colour images follow the pair's pool mark");
    }

    @Test
    void theFrameItselfStaysInTheSharedPool() throws IOException {
        String create = methodSlice(frameTargetSource(), "public static GllessFrameTarget create", 2200);
        assertTrue(create.contains("target.allocateImage(true, width, height, target.frameFormatClass, false)"),
                "the frame's own colour allocates into the shared pool");
        assertTrue(create.contains("TargetFormatClass.RGBA8_UNORM,\n                    false)"),
                "the frame's own depth allocates into the shared pool");
    }

    @Test
    void theDedicatedPoolIsSummarisedCollectedAndDestroyedWithTheOthers() throws IOException {
        String context = contextSource();
        assertTrue(context.contains(
                        "appendSlabPoolSummary(summary, \"frameTargetImage\", "
                                + "this.frameTargetImageSlabsByType, first)"),
                "the per-pool census summary names the dedicated pool, so a refusal is attributable");
        String collect = methodSlice(context, "public void facet$collectSlabReleases()", 1800);
        assertTrue(collect.contains("this.frameTargetImageSlabsByType"),
                "deferred slab releases are collected from the dedicated pool too");
        assertTrue(context.contains("for (SlabAllocator allocator : this.frameTargetImageSlabsByType.values()) {\n"
                        + "                allocator.delete();"),
                "the dedicated pool's slabs are freed with the device, like the other pools'");
    }

    private static String contextSource() throws IOException {
        return readSource(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanContext.java");
    }

    private static String frameTargetSource() throws IOException {
        return readSource(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/GllessFrameTarget.java");
    }

    /**
     * Reads a production source for the contracts above. Line endings are
     * normalised to LF: several pinned shapes span a line break plus its
     * indentation, and a CRLF checkout (the Windows default) must pin the
     * same shapes as an LF one.
     */
    private static String readSource(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    /** A slice of one method, from its signature, long enough to cover the lines this pin reads. */
    private static String methodSlice(String source, String signature, int length) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "cannot find " + signature);
        return source.substring(start, Math.min(source.length(), start + length));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
