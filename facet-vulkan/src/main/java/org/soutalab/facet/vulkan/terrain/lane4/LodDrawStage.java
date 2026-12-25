package org.soutalab.facet.vulkan.terrain.lane4;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.core.lod.LodPassKind;
import org.soutalab.facet.core.lod.LodQuad;
import org.soutalab.facet.core.lod.LodTileDesc;
import org.soutalab.facet.vulkan.VulkanHostBuffer;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;

/**
 * Builds and emits indirect draw commands ({@code vkCmdDrawIndirect}) for visible Lane 4 tiles
 * (DESIGN-LANE4 §2.3): one {@code VkDrawIndirectCommand} (16 bytes) per visible tile with
 * {@code vertexCount = quadCount * 6}, {@code firstVertex = (slabOffset / 12) * 6}, and
 * {@code firstInstance = tileSlot} so {@code gl_InstanceIndex} addresses {@code TileDescs[slot]}.
 */
public final class LodDrawStage {

    public static final int COMMAND_STRIDE = 16;

    private LodDrawStage() {
    }

    /**
     * Populates {@code indirectBuffer} starting at {@code baseCmdIndex} and records a single
     * {@code vkCmdDrawIndirect} call for all visible tiles in {@code kind}.
     *
     * @return number of indirect draw commands emitted
     */
    public static int recordPass(
            VkCommandBuffer cmd,
            VulkanHostBuffer indirectBuffer,
            int baseCmdIndex,
            int maxCommands,
            LodTileDesc[] descs,
            LodCullStage.VisibleSet visible,
            LodPassKind kind) {
        // Refuse a desynced table by name before writing any command: a null
        // kind used to silently mean translucent, a negative baseCmdIndex
        // wrote commands before the indirect buffer, and a count/slot past
        // its table threw unnamed after earlier commands were already in.
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        if (visible == null) {
            throw new IllegalArgumentException("visible must not be null");
        }
        if (descs == null) {
            throw new IllegalArgumentException("descs must not be null");
        }
        if (baseCmdIndex < 0 || maxCommands < 0 || baseCmdIndex > maxCommands) {
            throw new IllegalArgumentException("baseCmdIndex " + baseCmdIndex
                    + " outside 0.." + maxCommands + " maxCommands");
        }
        int[] slots = kind == LodPassKind.OPAQUE ? visible.opaqueSlots : visible.translucentSlots;
        int count = kind == LodPassKind.OPAQUE ? visible.opaqueCount : visible.translucentCount;
        if (slots == null) {
            throw new IllegalArgumentException(kind + " slots must not be null");
        }
        if (count < 0 || count > slots.length) {
            throw new IllegalArgumentException(kind + " count " + count
                    + " desynced from slots length " + slots.length);
        }
        if (count == 0) {
            return 0;
        }
        int drawCount = Math.min(count, maxCommands - baseCmdIndex);
        if (drawCount <= 0) {
            return 0;
        }
        for (int i = 0; i < drawCount; i++) {
            int slot = slots[i];
            if (slot < 0 || slot >= descs.length) {
                throw new IllegalArgumentException(kind + " slot " + slot
                        + " outside descs length " + descs.length);
            }
            if (descs[slot] == null) {
                throw new IllegalArgumentException(kind + " slot " + slot + " has a null desc");
            }
        }
        if (cmd == null) {
            throw new IllegalArgumentException("cmd must not be null");
        }
        if (indirectBuffer == null) {
            throw new IllegalArgumentException("indirectBuffer must not be null");
        }

        long baseOffset = (long) baseCmdIndex * COMMAND_STRIDE;
        MemorySegment seg = MemorySegment.ofAddress(indirectBuffer.mappedAddress() + baseOffset)
                .reinterpret((long) drawCount * COMMAND_STRIDE);

        int emitted = 0;
        for (int i = 0; i < drawCount; i++) {
            int slot = slots[i];
            LodTileDesc d = descs[slot];
            int quads = kind == LodPassKind.OPAQUE ? d.opaqueQuadCount() : d.translucentQuadCount();
            if (quads <= 0) {
                continue;
            }
            long slabOffset = kind == LodPassKind.OPAQUE ? d.opaqueOffset() : d.translucentOffset();
            int firstQuad = (int) (slabOffset / LodQuad.BYTE_SIZE);

            long off = (long) emitted * COMMAND_STRIDE;
            seg.set(ValueLayout.JAVA_INT, off, quads * 6);            // vertexCount
            seg.set(ValueLayout.JAVA_INT, off + 4L, 1);               // instanceCount
            seg.set(ValueLayout.JAVA_INT, off + 8L, firstQuad * 6);   // firstVertex
            seg.set(ValueLayout.JAVA_INT, off + 12L, slot);           // firstInstance = tileSlot
            emitted++;
        }

        if (emitted > 0) {
            VK10.vkCmdDrawIndirect(cmd, indirectBuffer.buffer(), baseOffset, emitted, COMMAND_STRIDE);
        }
        return emitted;
    }
}
