package org.soutalab.facet.vulkan;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;

/**
 * One Lane 2 draw's GL stencil state (#1822), in Vulkan terms, immutable.
 * <p>
 * Lane 2 never honoured {@code GL_STENCIL_TEST}: the raster ledger held only the front write mask
 * the clear seats read, no immediate pipeline declared a stencil dynamic state, and the depth-stencil
 * state was calloc'd with {@code stencilTestEnable} false - so a Tessellator batch drawn under a
 * stencil test into a stencil-bearing target rendered unclipped and wrote no stencil, silently. The
 * ledger ({@link NativeRasterState}) now holds GL's full front/back stencil state; this is the value
 * a group captures from it and the draw seats issue as the VK 1.3 dynamic stencil states.
 * <p>
 * A capture of a disabled test is always {@link #DISABLED}, whatever func/op/mask the ledger holds:
 * with the test off none of them can reach a draw, so two captures that differ only there are equal
 * and a moved disabled-state value never splits a group (the constant-factor gate the blend colour
 * uses, same shape). The snapshot is rebuilt only when the ledger moves, so a group capture is one
 * reference copy and no allocation. Values are already mapped to Vulkan enums - through the Lane 3
 * tracker's own GL->VK tables, so the two lanes cannot disagree on a token.
 * <p>
 * The reference is stored and issued raw, unclamped: Lane 3 bakes {@code ext.stencilRef()} raw into
 * its pipelines, and Lane 2 follows that precedent so both lanes draw a given ref identically. (GL
 * clamps ref to {@code [0, 2^bits-1]} before masking; Vulkan masks it by the compare mask. The two
 * agree for every ref in 0..255, the whole range an 8-bit stencil can express.)
 */
public final class Lane2StencilState {

    static final int GL_FRONT = 0x0404;
    static final int GL_BACK = 0x0405;
    static final int GL_FRONT_AND_BACK = 0x0408;
    static final int GL_ALWAYS = 0x0207;
    static final int GL_KEEP = 0x1E00;

    /**
     * The test off, every face at GL's initial state (func ALWAYS, ref 0, masks all-ones, ops KEEP).
     * What a disabled capture is, and what a pass with no stencil attachment issues.
     */
    public static final Lane2StencilState DISABLED = new Lane2StencilState(false,
            VK10.VK_COMPARE_OP_ALWAYS, 0, 0xFFFFFFFF, 0xFFFFFFFF,
            VK10.VK_STENCIL_OP_KEEP, VK10.VK_STENCIL_OP_KEEP, VK10.VK_STENCIL_OP_KEEP,
            VK10.VK_COMPARE_OP_ALWAYS, 0, 0xFFFFFFFF, 0xFFFFFFFF,
            VK10.VK_STENCIL_OP_KEEP, VK10.VK_STENCIL_OP_KEEP, VK10.VK_STENCIL_OP_KEEP);

    public final boolean enabled;
    public final int frontCompareOp, frontReference, frontCompareMask, frontWriteMask;
    public final int frontFailOp, frontDepthFailOp, frontPassOp;
    public final int backCompareOp, backReference, backCompareMask, backWriteMask;
    public final int backFailOp, backDepthFailOp, backPassOp;

    Lane2StencilState(boolean enabled,
                      int frontCompareOp, int frontReference, int frontCompareMask, int frontWriteMask,
                      int frontFailOp, int frontDepthFailOp, int frontPassOp,
                      int backCompareOp, int backReference, int backCompareMask, int backWriteMask,
                      int backFailOp, int backDepthFailOp, int backPassOp) {
        this.enabled = enabled;
        this.frontCompareOp = frontCompareOp;
        this.frontReference = frontReference;
        this.frontCompareMask = frontCompareMask;
        this.frontWriteMask = frontWriteMask;
        this.frontFailOp = frontFailOp;
        this.frontDepthFailOp = frontDepthFailOp;
        this.frontPassOp = frontPassOp;
        this.backCompareOp = backCompareOp;
        this.backReference = backReference;
        this.backCompareMask = backCompareMask;
        this.backWriteMask = backWriteMask;
        this.backFailOp = backFailOp;
        this.backDepthFailOp = backDepthFailOp;
        this.backPassOp = backPassOp;
    }

    /** An enabled snapshot from the ledger's GL values, mapped through the Lane 3 tracker's tables. */
    static Lane2StencilState enabledFromGl(
            int frontFunc, int frontRef, int frontCompareMask, int frontWriteMask,
            int frontFail, int frontZFail, int frontZPass,
            int backFunc, int backRef, int backCompareMask, int backWriteMask,
            int backFail, int backZFail, int backZPass) {
        return new Lane2StencilState(true,
                vkCompareOp(frontFunc), frontRef, frontCompareMask, frontWriteMask,
                vkStencilOp(frontFail), vkStencilOp(frontZFail), vkStencilOp(frontZPass),
                vkCompareOp(backFunc), backRef, backCompareMask, backWriteMask,
                vkStencilOp(backFail), vkStencilOp(backZFail), vkStencilOp(backZPass));
    }

    /** GL stencil func -> Vulkan compare op; the Lane 3 tracker's table, not a second one. */
    static int vkCompareOp(int glFunc) {
        return org.soutalab.facet.glcompat.backend.DirectGlStateTracker.compareOp(glFunc);
    }

    /** GL stencil op -> Vulkan stencil op; the Lane 3 tracker's table, not a second one. */
    static int vkStencilOp(int glOp) {
        return org.soutalab.facet.glcompat.backend.DirectGlStateTracker.stencilOp(glOp);
    }

    /**
     * Whether a draw into a pass of {@code passDepthFormat} may issue {@code stencilTestEnable=true}.
     * A pass whose depth format has no stencil plane has no stencil attachment, and the pipelines built
     * for it declare {@code stencilAttachmentFormat} UNDEFINED, so enabling the test there is
     * VUID-vkCmdDraw-stencilTestEnable. GL with no stencil buffer behaves as if the test always passes
     * and writes nothing - which is exactly the test off, so gating it off is GL's own semantics, not a
     * refusal.
     */
    public static boolean testIssued(boolean enabled, int passDepthFormat) {
        return enabled && VulkanDepthFormat.hasStencil(passDepthFormat);
    }

    /** {@return the state a draw into a pass of {@code passDepthFormat} issues}; see {@link #testIssued}. */
    public Lane2StencilState forPass(int passDepthFormat) {
        return testIssued(this.enabled, passDepthFormat) ? this : DISABLED;
    }

    /**
     * Issues {@code next} into {@code cmd}, deduped against {@code issued} (the last state this command
     * buffer saw; null when unknown - a fresh buffer, or after a foreign pipeline bind that did not
     * declare the stencil states dynamic). Each of the five dynamic states is re-issued only when it
     * moved, and a per-face value goes out as one FRONT_AND_BACK call when both faces agree and as two
     * calls when they differ. Callers resolve {@code next} through {@link #forPass} first.
     *
     * @return the state the buffer now holds, for the caller's tracker
     */
    public static Lane2StencilState issue(VkCommandBuffer cmd, Lane2StencilState next, Lane2StencilState issued) {
        if (next == issued || next.equals(issued)) {
            return issued;
        }
        boolean all = issued == null;
        if (all || issued.enabled != next.enabled) {
            VK13.vkCmdSetStencilTestEnable(cmd, next.enabled);
        }
        if (all || !next.sameOps(issued)) {
            if (next.frontOpsEqualBack()) {
                VK13.vkCmdSetStencilOp(cmd, VK10.VK_STENCIL_FACE_FRONT_AND_BACK, next.frontFailOp,
                        next.frontPassOp, next.frontDepthFailOp, next.frontCompareOp);
            } else {
                VK13.vkCmdSetStencilOp(cmd, VK10.VK_STENCIL_FACE_FRONT_BIT, next.frontFailOp,
                        next.frontPassOp, next.frontDepthFailOp, next.frontCompareOp);
                VK13.vkCmdSetStencilOp(cmd, VK10.VK_STENCIL_FACE_BACK_BIT, next.backFailOp,
                        next.backPassOp, next.backDepthFailOp, next.backCompareOp);
            }
        }
        if (all || issued.frontCompareMask != next.frontCompareMask
                || issued.backCompareMask != next.backCompareMask) {
            if (next.frontCompareMask == next.backCompareMask) {
                VK10.vkCmdSetStencilCompareMask(cmd, VK10.VK_STENCIL_FACE_FRONT_AND_BACK, next.frontCompareMask);
            } else {
                VK10.vkCmdSetStencilCompareMask(cmd, VK10.VK_STENCIL_FACE_FRONT_BIT, next.frontCompareMask);
                VK10.vkCmdSetStencilCompareMask(cmd, VK10.VK_STENCIL_FACE_BACK_BIT, next.backCompareMask);
            }
        }
        if (all || issued.frontWriteMask != next.frontWriteMask || issued.backWriteMask != next.backWriteMask) {
            if (next.frontWriteMask == next.backWriteMask) {
                VK10.vkCmdSetStencilWriteMask(cmd, VK10.VK_STENCIL_FACE_FRONT_AND_BACK, next.frontWriteMask);
            } else {
                VK10.vkCmdSetStencilWriteMask(cmd, VK10.VK_STENCIL_FACE_FRONT_BIT, next.frontWriteMask);
                VK10.vkCmdSetStencilWriteMask(cmd, VK10.VK_STENCIL_FACE_BACK_BIT, next.backWriteMask);
            }
        }
        if (all || issued.frontReference != next.frontReference || issued.backReference != next.backReference) {
            if (next.frontReference == next.backReference) {
                VK10.vkCmdSetStencilReference(cmd, VK10.VK_STENCIL_FACE_FRONT_AND_BACK, next.frontReference);
            } else {
                VK10.vkCmdSetStencilReference(cmd, VK10.VK_STENCIL_FACE_FRONT_BIT, next.frontReference);
                VK10.vkCmdSetStencilReference(cmd, VK10.VK_STENCIL_FACE_BACK_BIT, next.backReference);
            }
        }
        return next;
    }

    /**
     * Bakes GL's initial stencil state into a pipeline's depth-stencil block: test off, compare ALWAYS,
     * ops KEEP, masks all-ones, reference 0, both faces. Every pipeline that calls this also declares
     * the five stencil states dynamic, so the draw seats' issue overrides all of it; the bake exists so
     * the state is defined rather than calloc zero (compare NEVER, masks 0) on any path that would read it.
     */
    public static void bakeGlDefaults(VkPipelineDepthStencilStateCreateInfo depth) {
        depth.stencilTestEnable(false);
        depth.front().failOp(VK10.VK_STENCIL_OP_KEEP).passOp(VK10.VK_STENCIL_OP_KEEP)
                .depthFailOp(VK10.VK_STENCIL_OP_KEEP).compareOp(VK10.VK_COMPARE_OP_ALWAYS)
                .compareMask(0xFFFFFFFF).writeMask(0xFFFFFFFF).reference(0);
        depth.back().failOp(VK10.VK_STENCIL_OP_KEEP).passOp(VK10.VK_STENCIL_OP_KEEP)
                .depthFailOp(VK10.VK_STENCIL_OP_KEEP).compareOp(VK10.VK_COMPARE_OP_ALWAYS)
                .compareMask(0xFFFFFFFF).writeMask(0xFFFFFFFF).reference(0);
    }

    private boolean frontOpsEqualBack() {
        return this.frontFailOp == this.backFailOp && this.frontPassOp == this.backPassOp
                && this.frontDepthFailOp == this.backDepthFailOp && this.frontCompareOp == this.backCompareOp;
    }

    private boolean sameOps(Lane2StencilState o) {
        return this.frontFailOp == o.frontFailOp && this.frontPassOp == o.frontPassOp
                && this.frontDepthFailOp == o.frontDepthFailOp && this.frontCompareOp == o.frontCompareOp
                && this.backFailOp == o.backFailOp && this.backPassOp == o.backPassOp
                && this.backDepthFailOp == o.backDepthFailOp && this.backCompareOp == o.backCompareOp;
    }

    @Override
    public boolean equals(Object other) {
        if (this == other) {
            return true;
        }
        if (!(other instanceof Lane2StencilState o)) {
            return false;
        }
        return this.enabled == o.enabled && sameOps(o)
                && this.frontReference == o.frontReference && this.backReference == o.backReference
                && this.frontCompareMask == o.frontCompareMask && this.backCompareMask == o.backCompareMask
                && this.frontWriteMask == o.frontWriteMask && this.backWriteMask == o.backWriteMask;
    }

    @Override
    public int hashCode() {
        int h = Boolean.hashCode(this.enabled);
        h = 31 * h + this.frontCompareOp;
        h = 31 * h + this.frontReference;
        h = 31 * h + this.frontCompareMask;
        h = 31 * h + this.frontWriteMask;
        h = 31 * h + this.frontFailOp;
        h = 31 * h + this.frontDepthFailOp;
        h = 31 * h + this.frontPassOp;
        h = 31 * h + this.backCompareOp;
        h = 31 * h + this.backReference;
        h = 31 * h + this.backCompareMask;
        h = 31 * h + this.backWriteMask;
        h = 31 * h + this.backFailOp;
        h = 31 * h + this.backDepthFailOp;
        h = 31 * h + this.backPassOp;
        return h;
    }

    /**
     * {@return whether an open group captured under {@code open} must split for an offer under
     * {@code live}} - the merge predicates' term. Both are captures, so a disabled test on both sides is
     * {@link #DISABLED} twice and never splits, however the disabled-state values moved.
     */
    public static boolean splits(Lane2StencilState open, Lane2StencilState live) {
        return open != live && !open.equals(live);
    }
}
