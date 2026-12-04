package org.soutalab.facet.vulkan.terrain.lane1;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.vulkan.VulkanBuffer;
import org.soutalab.facet.vulkan.VulkanContext;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * Reusable triangle-list indices for one terrain stream. Draws start at index zero and
 * shift the pattern to the slab range with vertexOffset, so capacity follows the largest
 * individual draw. Keeping each stream's original triangle order preserves the winding,
 * diagonal and provoking vertices in both the built-in and pack shaders.
 */
final class Lane1QuadIndices {
    private final VulkanContext context;
    private final boolean general;
    private VulkanBuffer buffer;
    private int capacity;

    Lane1QuadIndices(VulkanContext context, boolean general) {
        this.context = context;
        this.general = general;
    }

    void ensureCapacity(int quads) {
        if (buffer != null && quads <= capacity) {
            return;
        }
        int newCapacity = Math.max(1024, Math.max(quads, capacity * 2));
        int indexCount = newCapacity * 6;
        long bytes = (long) indexCount * Integer.BYTES;
        VulkanBuffer replacement = new VulkanBuffer(context, bytes, VK10.VK_BUFFER_USAGE_INDEX_BUFFER_BIT);
        try (Arena staging = Arena.ofConfined()) {
            MemorySegment pattern = staging.allocate(ValueLayout.JAVA_INT, indexCount);
            fill(pattern.asByteBuffer().order(ByteOrder.nativeOrder()).asIntBuffer(), newCapacity, general);
            replacement.write(0, pattern.address(), bytes);
        } catch (RuntimeException | Error failure) {
            replacement.delete();
            throw failure;
        }
        VulkanBuffer previous = buffer;
        buffer = replacement;
        capacity = newCapacity;
        if (previous != null) {
            context.facet$retireCleanup("lane1.quadIndices", previous::delete);
        }
    }

    static void fill(IntBuffer indices, int quads, boolean general) {
        int secondTriangleFirst = general ? 0 : 2;
        int secondTriangleSecond = general ? 2 : 1;
        for (int quad = 0; quad < quads; quad++) {
            int base = quad * 4;
            indices.put(base).put(base + 1).put(base + 2);
            indices.put(base + secondTriangleFirst).put(base + secondTriangleSecond).put(base + 3);
        }
    }

    void bind(VkCommandBuffer commandBuffer) {
        VK10.vkCmdBindIndexBuffer(commandBuffer, buffer.buffer(), 0L, VK10.VK_INDEX_TYPE_UINT32);
    }

    void delete() {
        if (buffer != null) {
            buffer.delete();
        }
    }
}
