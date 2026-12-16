package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.lwjgl.vulkan.VK10.*;

/**
 * The output attachment's load operation chosen by {@code PassExecutor.recordPass} (#1822), judged by
 * the return value of the pure helper the recording path calls.
 * <p>
 * A non-clearing colour output used to load as DONT_CARE unconditionally. A blending pass then blended
 * over undefined destination texels, and a partial write mask left its unwritten channels undefined - a
 * CLEAR_ON_CREATE target hit this from its second frame on. Only an opaque, full-mask colour pass may
 * let the old contents go; everything else that does not clear must load.
 */
class PassExecutorAttachmentLoadOpTest {

    private static final int PARTIAL_MASK = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT
            | VK_COLOR_COMPONENT_B_BIT;

    private static VulkanColorBlendState opaque(int writeMask) {
        return VulkanColorBlendState.of(false, 0, 0, 0, 0, VK_BLEND_OP_ADD, VK_BLEND_OP_ADD, writeMask);
    }

    private static VulkanColorBlendState blending(int writeMask) {
        return VulkanColorBlendState.of(true, VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
                VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA, VK_BLEND_OP_ADD, VK_BLEND_OP_ADD,
                writeMask);
    }

    @Test
    void anOwedClearOnAColourOutputClears() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_CLEAR,
                PassExecutor.attachmentLoadOp(true, false, blending(VulkanColorBlendState.allChannels())));
        assertEquals(VK_ATTACHMENT_LOAD_OP_CLEAR,
                PassExecutor.attachmentLoadOp(true, false, opaque(VulkanColorBlendState.allChannels())));
    }

    @Test
    void anOwedClearOnADepthOutputClears() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_CLEAR,
                PassExecutor.attachmentLoadOp(true, true, opaque(VulkanColorBlendState.allChannels())));
    }

    @Test
    void aNonClearingDepthOutputLoads() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD,
                PassExecutor.attachmentLoadOp(false, true, opaque(VulkanColorBlendState.allChannels())));
    }

    // Was DONT_CARE: the blend read undefined destination texels.
    @Test
    void aNonClearingBlendingFullMaskColourOutputLoads() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD,
                PassExecutor.attachmentLoadOp(false, false, blending(VulkanColorBlendState.allChannels())));
    }

    // Was DONT_CARE: the unwritten alpha channel was left undefined.
    @Test
    void aNonClearingOpaquePartialMaskColourOutputLoads() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD,
                PassExecutor.attachmentLoadOp(false, false, opaque(PARTIAL_MASK)));
    }

    // Was DONT_CARE on both counts.
    @Test
    void aNonClearingBlendingPartialMaskColourOutputLoads() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD,
                PassExecutor.attachmentLoadOp(false, false, blending(PARTIAL_MASK)));
    }

    @Test
    void aNonClearingOpaqueFullMaskColourOutputMayDiscard() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_DONT_CARE,
                PassExecutor.attachmentLoadOp(false, false, opaque(VulkanColorBlendState.allChannels())));
    }

    // The registry's real pass shapes, as recordPass passes them in.
    @Test
    void theAlphaBlendFullscreenPassStateLoads() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_LOAD, PassExecutor.attachmentLoadOp(false, false,
                NativePassRegistry.PassState.alphaBlendFullscreen().colorBlend()));
    }

    @Test
    void theOpaqueFullscreenPassStateMayDiscard() {
        assertEquals(VK_ATTACHMENT_LOAD_OP_DONT_CARE, PassExecutor.attachmentLoadOp(false, false,
                NativePassRegistry.PassState.opaqueFullscreen().colorBlend()));
    }
}
