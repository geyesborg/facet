package org.soutalab.facet.vulkan;

import org.lwjgl.vulkan.KHRSynchronization2;
import org.lwjgl.vulkan.VK13;

/**
 * The translation of GL's {@code glMemoryBarrier} bitmask into one Vulkan memory barrier:
 * for every GL barrier bit, the pipeline stages and access masks on the producing side
 * (src) and the consuming side (dst) that the bit's ordering covers. Pure computation over
 * the bitmask - no device state - so the contract is unit-testable as-is.
 * <p>
 * GL's barrier is an execution and memory ordering over named access kinds: writes made
 * before it must be visible to the named kinds of access after it. The mapping therefore
 * gives the read-kind bits (uniform, texture fetch) a producing side of "any prior write"
 * and a consuming side of the stages that perform that read, and the write-kind bits
 * (shader storage, image access, atomic counter) shader stages on both sides. A bit this
 * table does not name widens both sides to all commands with full memory access: an
 * unknown ordering request is served by the strongest barrier, never dropped.
 * {@code GL_ALL_BARRIER_BITS} sets every named bit and lands on the same union.
 */
final class DirectGlBarrierMapping {

    // GL barrier bits (GL 4.5, glMemoryBarrier).
    private static final int VERTEX_ATTRIB_ARRAY = 0x00000001;
    private static final int ELEMENT_ARRAY = 0x00000002;
    private static final int UNIFORM = 0x00000004;
    private static final int TEXTURE_FETCH = 0x00000008;
    private static final int SHADER_IMAGE_ACCESS = 0x00000020;
    private static final int COMMAND = 0x00000040;
    private static final int PIXEL_BUFFER = 0x00000080;
    private static final int TEXTURE_UPDATE = 0x00000100;
    private static final int BUFFER_UPDATE = 0x00000200;
    private static final int FRAMEBUFFER = 0x00000400;
    private static final int TRANSFORM_FEEDBACK = 0x00000800;
    private static final int ATOMIC_COUNTER = 0x00001000;
    private static final int SHADER_STORAGE = 0x00002000;
    private static final int CLIENT_MAPPED_BUFFER = 0x00004000;
    private static final int QUERY_BUFFER = 0x00008000;

    private static final int KNOWN = VERTEX_ATTRIB_ARRAY | ELEMENT_ARRAY | UNIFORM | TEXTURE_FETCH
            | SHADER_IMAGE_ACCESS | COMMAND | PIXEL_BUFFER | TEXTURE_UPDATE | BUFFER_UPDATE
            | FRAMEBUFFER | TRANSFORM_FEEDBACK | ATOMIC_COUNTER | SHADER_STORAGE
            | CLIENT_MAPPED_BUFFER | QUERY_BUFFER;

    /** Every stage this converter's programs run on: the shader stages a barrier can name. */
    private static final long SHADER_STAGES = VK13.VK_PIPELINE_STAGE_2_COMPUTE_SHADER_BIT
            | VK13.VK_PIPELINE_STAGE_2_ALL_GRAPHICS_BIT;
    private static final long ALL_COMMANDS = VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT;
    private static final long TRANSFER = VK13.VK_PIPELINE_STAGE_2_ALL_TRANSFER_BIT;

    private static final long MEMORY_READ = VK13.VK_ACCESS_2_MEMORY_READ_BIT;
    private static final long MEMORY_WRITE = VK13.VK_ACCESS_2_MEMORY_WRITE_BIT;
    private static final long SHADER_STORAGE_READ = VK13.VK_ACCESS_2_SHADER_STORAGE_READ_BIT;
    private static final long SHADER_STORAGE_WRITE = VK13.VK_ACCESS_2_SHADER_STORAGE_WRITE_BIT;

    /**
     * {@return the barrier for one GL bitmask as {srcStageMask, srcAccessMask, dstStageMask,
     * dstAccessMask}}; all four are zero exactly when the bitmask is zero (GL's no-op).
     */
    static long[] map(int barrierBits) {
        return mapInto(barrierBits, new long[4]);
    }

    /**
     * The same mapping as {@link #map(int)}, written into {@code out} (length at least 4)
     * instead of a fresh array: the sink's barrier entrance runs per guest
     * {@code glMemoryBarrier} call on the frame path and consumes the four masks
     * synchronously, so a caller-owned scratch removes the per-call {@code long[4]}.
     * Every slot is rewritten on each call, so no bits survive from a previous mapping.
     *
     * @return {@code out}, filled as {srcStageMask, srcAccessMask, dstStageMask, dstAccessMask}
     */
    static long[] mapInto(int barrierBits, long[] out) {
        long srcStage = 0;
        long srcAccess = 0;
        long dstStage = 0;
        long dstAccess = 0;
        if ((barrierBits & VERTEX_ATTRIB_ARRAY) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= VK13.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT;
            dstAccess |= VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT;
        }
        if ((barrierBits & ELEMENT_ARRAY) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= VK13.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT;
            dstAccess |= VK13.VK_ACCESS_2_INDEX_READ_BIT;
        }
        if ((barrierBits & UNIFORM) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= SHADER_STAGES;
            dstAccess |= VK13.VK_ACCESS_2_UNIFORM_READ_BIT;
        }
        if ((barrierBits & TEXTURE_FETCH) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= SHADER_STAGES;
            dstAccess |= VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT;
        }
        if ((barrierBits & SHADER_IMAGE_ACCESS) != 0) {
            srcStage |= SHADER_STAGES;
            srcAccess |= SHADER_STORAGE_WRITE;
            dstStage |= SHADER_STAGES;
            dstAccess |= SHADER_STORAGE_READ | SHADER_STORAGE_WRITE;
        }
        if ((barrierBits & COMMAND) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= VK13.VK_PIPELINE_STAGE_2_DRAW_INDIRECT_BIT;
            dstAccess |= VK13.VK_ACCESS_2_INDIRECT_COMMAND_READ_BIT;
        }
        if ((barrierBits & PIXEL_BUFFER) != 0) {
            srcStage |= TRANSFER;
            srcAccess |= VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
            dstStage |= TRANSFER;
            dstAccess |= VK13.VK_ACCESS_2_TRANSFER_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
        }
        if ((barrierBits & TEXTURE_UPDATE) != 0) {
            srcStage |= TRANSFER;
            srcAccess |= VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
            dstStage |= SHADER_STAGES | TRANSFER;
            dstAccess |= VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT | VK13.VK_ACCESS_2_TRANSFER_READ_BIT;
        }
        if ((barrierBits & BUFFER_UPDATE) != 0) {
            srcStage |= TRANSFER;
            srcAccess |= VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
            dstStage |= ALL_COMMANDS;
            dstAccess |= MEMORY_READ;
        }
        if ((barrierBits & FRAMEBUFFER) != 0) {
            srcStage |= VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
                    | VK13.VK_PIPELINE_STAGE_2_LATE_FRAGMENT_TESTS_BIT;
            srcAccess |= VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT
                    | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_WRITE_BIT;
            dstStage |= SHADER_STAGES | VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT
                    | VK13.VK_PIPELINE_STAGE_2_EARLY_FRAGMENT_TESTS_BIT;
            dstAccess |= VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT
                    | VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT
                    | VK13.VK_ACCESS_2_DEPTH_STENCIL_ATTACHMENT_READ_BIT;
        }
        if ((barrierBits & TRANSFORM_FEEDBACK) != 0) {
            // Transform feedback never entered the core sync2 namespace without its
            // extension suffix; LWJGL seats these two bits in KHRSynchronization2.
            srcStage |= KHRSynchronization2.VK_PIPELINE_STAGE_2_TRANSFORM_FEEDBACK_BIT_EXT;
            srcAccess |= KHRSynchronization2.VK_ACCESS_2_TRANSFORM_FEEDBACK_WRITE_BIT_EXT;
            dstStage |= VK13.VK_PIPELINE_STAGE_2_VERTEX_INPUT_BIT;
            dstAccess |= VK13.VK_ACCESS_2_VERTEX_ATTRIBUTE_READ_BIT;
        }
        if ((barrierBits & ATOMIC_COUNTER) != 0) {
            srcStage |= SHADER_STAGES;
            srcAccess |= SHADER_STORAGE_WRITE;
            dstStage |= SHADER_STAGES;
            dstAccess |= SHADER_STORAGE_READ | SHADER_STORAGE_WRITE;
        }
        if ((barrierBits & SHADER_STORAGE) != 0) {
            srcStage |= SHADER_STAGES;
            srcAccess |= SHADER_STORAGE_WRITE;
            dstStage |= SHADER_STAGES;
            dstAccess |= SHADER_STORAGE_READ | SHADER_STORAGE_WRITE;
        }
        if ((barrierBits & CLIENT_MAPPED_BUFFER) != 0) {
            srcStage |= VK13.VK_PIPELINE_STAGE_2_HOST_BIT;
            srcAccess |= VK13.VK_ACCESS_2_HOST_WRITE_BIT;
            dstStage |= ALL_COMMANDS;
            dstAccess |= MEMORY_READ;
        }
        if ((barrierBits & QUERY_BUFFER) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_WRITE;
            dstStage |= TRANSFER;
            dstAccess |= VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
        }
        if ((barrierBits & ~KNOWN) != 0) {
            srcStage |= ALL_COMMANDS;
            srcAccess |= MEMORY_READ | MEMORY_WRITE;
            dstStage |= ALL_COMMANDS;
            dstAccess |= MEMORY_READ | MEMORY_WRITE;
        }
        out[0] = srcStage;
        out[1] = srcAccess;
        out[2] = dstStage;
        out[3] = dstAccess;
        return out;
    }

    private DirectGlBarrierMapping() {
    }
}
