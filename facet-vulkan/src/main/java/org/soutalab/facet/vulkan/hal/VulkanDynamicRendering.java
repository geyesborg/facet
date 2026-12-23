package org.soutalab.facet.vulkan.hal;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VK13;
import org.lwjgl.vulkan.VkClearValue;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDependencyInfo;
import org.lwjgl.vulkan.VkMemoryBarrier2;
import org.lwjgl.vulkan.VkPipelineRenderingCreateInfo;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.shader.PackExecutionPlan;
import org.soutalab.facet.vulkan.BackendCallCounters;
import org.soutalab.facet.vulkan.VulkanDepthFormat;

import java.nio.IntBuffer;

import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_CLEAR;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_DONT_CARE;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_LOAD;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_STORE_OP_DONT_CARE;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_STORE_OP_STORE;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL;

/**
 * The thin Vulkan 1.3 dynamic-rendering surface the frame executor and the pack executor record
 * through (design section 2.2/2.4): {@code vkCmdBeginRendering} / {@code vkCmdEndRendering} built
 * from the core contract's {@link ActiveRenderTargets}, and the {@code synchronization2} memory
 * barrier built from a plan's precomputed {@link PackExecutionPlan.BarrierSpec}. There are no
 * render-pass or framebuffer objects anywhere in this HAL - this class is where that shows.
 * <p>
 * Clear values are the caller's: {@code clearColors} runs parallel to the target's colour
 * attachments (a null entry, or a short list, means that attachment is not cleared even when its
 * load op says CLEAR - the caller owns that consistency), and the depth/stencil clear applies
 * when the target has a depth attachment.
 */
public final class VulkanDynamicRendering {

    private VulkanDynamicRendering() {
    }

    public static void beginRendering(VkCommandBuffer cmd, MemoryStack stack, ActiveRenderTargets targets,
                                      float[][] clearColors, float clearDepth, int clearStencil) {
        beginRendering(cmd, stack, targets, clearColors, clearDepth, clearStencil,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_DEPTH_STENCIL_ATTACHMENT_OPTIMAL, false);
    }

    public static void beginRendering(VkCommandBuffer cmd, MemoryStack stack, ActiveRenderTargets targets,
                                      float[][] clearColors, float clearDepth, int clearStencil,
                                      int colorLayout, int depthLayout, boolean stencilAttached) {
        beginRendering(cmd, stack, targets, clearColors, clearDepth, clearStencil,
                colorLayout, depthLayout, stencilAttached, false);
    }

    public static void beginRendering(VkCommandBuffer cmd, MemoryStack stack, ActiveRenderTargets targets,
                                      float[][] clearColors, float clearDepth, int clearStencil,
                                      int colorLayout, int depthLayout, boolean stencilAttached,
                                      boolean secondaryContents) {
        // Issue #1879, the 09592 first-cycle seat (the q-facet-v040-2078 leg's residue):
        // every begin funnelled through this helper on the render thread that attaches the
        // borrowed swapchain colour view must first record the present-borrow acquire into
        // this very buffer. PR #1944 covered the Lane 1 stream and the pipelined packet
        // buffer, while the render-thread begins recorded through here (the backend
        // adapter's pass begin/resume, the DirectGL sink's resume, and synchronous pack
        // stages over the seated swapchain targets) still began while the tracked layout
        // rested at PRESENT_SRC_KHR or UNDEFINED. The helper is both view-guarded and
        // owner-thread-guarded (issue #3973 pack-worker twin): off-thread workers such as
        // Facet-Pack-Worker (whose acquire was already settled on the render thread in
        // FrameCoordinator.beginPackRecording before submitDeferredPackBatch) are no-ops
        // here so they cannot race against facet$finishFrameBuffer's present fold.
        if (!targets.colorAttachments().isEmpty()) {
            org.soutalab.facet.vulkan.FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(
                    cmd, targets.colorAttachments().get(0).imageViewHandle());
        }
        VkRenderingAttachmentInfo.Buffer colourInfos = null;
        if (!targets.colorAttachments().isEmpty()) {
            colourInfos = VkRenderingAttachmentInfo.calloc(targets.colorAttachments().size(), stack);
            for (int i = 0; i < targets.colorAttachments().size(); i++) {
                ActiveRenderTargets.RenderTargetView view = targets.colorAttachments().get(i);
                VkRenderingAttachmentInfo info = colourInfos.get(i).sType$Default()
                        .imageView(view.imageViewHandle())
                        .imageLayout(colorLayout)
                        .loadOp(loadOp(view.loadOp()))
                        .storeOp(storeOp(view.storeOp()));
                if (view.loadOp() == ActiveRenderTargets.LoadOp.CLEAR
                        && clearColors != null && i < clearColors.length && clearColors[i] != null) {
                    VkClearValue clear = info.clearValue();
                    clear.color().float32(stack.floats(clearColors[i][0], clearColors[i][1],
                            clearColors[i][2], clearColors[i][3]));
                }
            }
        }
        VkRenderingInfo rendering = VkRenderingInfo.calloc(stack).sType$Default()
                .flags(secondaryContents ? VK13.VK_RENDERING_CONTENTS_SECONDARY_COMMAND_BUFFERS_BIT : 0)
                .renderArea(org.lwjgl.vulkan.VkRect2D.calloc(stack)
                        .offset(org.lwjgl.vulkan.VkOffset2D.calloc(stack).set(0, 0))
                        .extent(org.lwjgl.vulkan.VkExtent2D.calloc(stack)
                                .set(targets.width(), targets.height())))
                .layerCount(1)
                .pColorAttachments(colourInfos);
        if (targets.depthAttachment() != null) {
            ActiveRenderTargets.RenderTargetView depth = targets.depthAttachment();
            VkRenderingAttachmentInfo depthInfo = VkRenderingAttachmentInfo.calloc(stack).sType$Default()
                    .imageView(depth.imageViewHandle())
                    .imageLayout(depthLayout)
                    .loadOp(loadOp(depth.loadOp()))
                    .storeOp(storeOp(depth.storeOp()));
            if (depth.loadOp() == ActiveRenderTargets.LoadOp.CLEAR) {
                depthInfo.clearValue().depthStencil().set(clearDepth, clearStencil);
            }
            rendering.pDepthAttachment(depthInfo);
            if (stencilAttached) {
                rendering.pStencilAttachment(depthInfo);
            }
        }
        VK13.vkCmdBeginRendering(cmd, rendering);
        // #1494 Band B fix (K18 leg, q-facet-v040-2243): dynamic viewport/scissor
        // state persists across rendering instances inside one command buffer, and
        // this funnel never established it - a funnel window inherited whatever
        // rectangle a previous window in the same buffer left behind, and the
        // black frame's content window (seat OTHER, recorded through here) drew
        // under an effective area of zero (k18ContentArea=0 with draws=1).
        // Every funnel window therefore starts from the full render area; a
        // caller that draws under its own rectangle (Lane 1, the pack executor,
        // the DirectGL sink) re-issues its own before its draws, exactly as it
        // did when the inherited state happened to be the full area.
        // #2271: (1) secondary-contents instances forbid primary-CB dynamic state commands
        // (only vkCmdExecuteCommands is valid; secondary CBs set their own viewport/scissor);
        // (2) when attaching the borrowed present image, use the frame's latched PresentFlip
        // negative-height viewport so windows that inherit funnel state stay display-ordered;
        // (3) invalidate Lane 2 and DirectGL viewport/scissor dedup trackers so subsequent
        // callers never elide their own vkCmdSetViewport against stale pre-begin state.
        if (!secondaryContents && targets.width() > 0 && targets.height() > 0) {
            boolean flip = !targets.colorAttachments().isEmpty()
                    && org.soutalab.facet.vulkan.FrameCoordinator.facet$isBorrowedColorView(
                            targets.colorAttachments().get(0).imageViewHandle())
                    && org.soutalab.facet.vulkan.FrameCoordinator.mainTargetFlipLatchedAny();
            float vpY = flip
                    ? org.soutalab.facet.vulkan.PresentFlip.flipViewportY((float) targets.height(), 0.0f)
                    : 0.0f;
            float vpH = flip ? -(float) targets.height() : (float) targets.height();
            org.lwjgl.vulkan.VkViewport.Buffer funnelViewport =
                    org.lwjgl.vulkan.VkViewport.calloc(1, stack);
            funnelViewport.get(0).x(0.0f).y(vpY)
                    .width((float) targets.width()).height(vpH)
                    .minDepth(0.0f).maxDepth(1.0f);
            VK10.vkCmdSetViewport(cmd, 0, funnelViewport);
            org.lwjgl.vulkan.VkRect2D.Buffer funnelScissor =
                    org.lwjgl.vulkan.VkRect2D.calloc(1, stack);
            funnelScissor.get(0).offset(org.lwjgl.vulkan.VkOffset2D.calloc(stack).set(0, 0));
            funnelScissor.get(0).extent(org.lwjgl.vulkan.VkExtent2D.calloc(stack)
                    .set(targets.width(), targets.height()));
            VK10.vkCmdSetScissor(cmd, 0, funnelScissor);
            org.soutalab.facet.vulkan.FrameCoordinator.invalidateViewportScissorTrackersAny();
        }
        // #1494 K11: every funnel begin enters the CB attribution table (begin
        // CB x first colour attachment view x per-CB draw count), so the probe
        // can split an interval's draws by target at present time. The image
        // handle is resolved by the probe against the live borrow's view.
        if (!targets.colorAttachments().isEmpty()
                && org.soutalab.facet.vulkan.Discrim1494PresentProbe.enabled()) {
            org.soutalab.facet.vulkan.Discrim1494PresentProbe.noteK11Begin(cmd.address(), 0L,
                    targets.colorAttachments().get(0).imageViewHandle());
        }
        // #1494 K2: a real pass begin on the borrowed image through this shared funnel
        // (Lane 1 stream and pack executor stages) counts under the caller's seat hint,
        // extending the Lane 2-only begin count the discrimination leg reads.
        if (!targets.colorAttachments().isEmpty()
                && org.soutalab.facet.vulkan.Discrim1494PresentProbe.enabled()
                && org.soutalab.facet.vulkan.FrameCoordinator.facet$isBorrowedColorView(
                        targets.colorAttachments().get(0).imageViewHandle())) {
            org.soutalab.facet.vulkan.Discrim1494PresentProbe.noteBorrowPassBeginLoadOp(
                    loadOp(targets.colorAttachments().get(0).loadOp()),
                    org.soutalab.facet.vulkan.Discrim1494PresentProbe.declareSeatHint(), cmd.address(),
                    colorLayout, storeOp(targets.colorAttachments().get(0).storeOp()),
                    org.soutalab.facet.vulkan.FrameCoordinator.facet$borrowedColorImage(),
                    // #1494 K23b: the window's depth declaration (loadOp and the
                    // clear depth this begin carries), recorded with the window
                    // so the audit can name the content window's own depth side.
                    targets.depthAttachment() != null
                            ? loadOp(targets.depthAttachment().loadOp()) : -1,
                    targets.depthAttachment() != null ? clearDepth : -1.0f);
            // #1494 K18c: a funnel window's draw state is the full render area
            // this begin just established as its viewport/scissor (Band B fix
            // above). Until this wiring existed the K18c seat lived only in
            // Lane2ImmediateRecorder, so a funnel content window - the black
            // frame's was seat OTHER - reported area 0 from the probe's
            // defaults whether or not anything had set its rectangle.
            long funnelArea = (long) targets.width() * (long) targets.height();
            org.soutalab.facet.vulkan.Discrim1494PresentProbe.noteK18WindowDrawState(
                    cmd.address(), funnelArea, funnelArea);
        } else if (!targets.colorAttachments().isEmpty()
                && org.soutalab.facet.vulkan.Discrim1494PresentProbe.enabled()) {
            // #1494 K32 B1: record non-borrow Pair color-attachment begins into
            // the K32 Pair writer ledger so M32-D sees funnel-routed Pair passes.
            long k32DrawsStart = org.soutalab.facet.vulkan.Discrim1494PresentProbe.k32TotalDraws();
            for (int k32i = 0; k32i < targets.colorAttachments().size(); k32i++) {
                ActiveRenderTargets.RenderTargetView k32View = targets.colorAttachments().get(k32i);
                long k32PairImg = org.soutalab.facet.vulkan.FrameCoordinator
                        .facet$pairColorImageForView(k32View.imageViewHandle());
                if (k32PairImg != 0L) {
                    org.soutalab.facet.vulkan.Discrim1494PresentProbe.noteK32PairPassBegin(
                            k32PairImg, loadOp(k32View.loadOp()), k32DrawsStart,
                            org.soutalab.facet.vulkan.Discrim1494PresentProbe.K35_SEAT_FUNNEL);
                }
            }
        }
    }

    public static VkPipelineRenderingCreateInfo pipelineRenderingInfo(MemoryStack stack, int colorFormat,
                                                                       int colorCount, int depthFormat) {
        int[] colorFormats = new int[colorCount];
        java.util.Arrays.fill(colorFormats, colorFormat);
        return pipelineRenderingInfo(stack, colorFormats, depthFormat,
                VulkanDepthFormat.hasStencil(depthFormat) ? depthFormat : VK_FORMAT_UNDEFINED);
    }

    /** The per-attachment-format form, for targets whose colour attachments differ (MRT). */
    public static VkPipelineRenderingCreateInfo pipelineRenderingInfo(MemoryStack stack, int[] colorFormats,
                                                                       int depthFormat, int stencilFormat) {
        IntBuffer formats = stack.mallocInt(colorFormats.length);
        for (int i = 0; i < colorFormats.length; i++) {
            formats.put(i, colorFormats[i]);
        }
        return VkPipelineRenderingCreateInfo.calloc(stack).sType$Default()
                .colorAttachmentCount(colorFormats.length)
                .pColorAttachmentFormats(formats)
                .depthAttachmentFormat(depthFormat)
                .stencilAttachmentFormat(stencilFormat);
    }

    public static void endRendering(VkCommandBuffer cmd) {
        // #1494 K9: closing the funnel's pass also closes the probe's borrow-pass
        // draw window when this CB was the one a borrow begin opened.
        if (org.soutalab.facet.vulkan.Discrim1494PresentProbe.enabled()) {
            org.soutalab.facet.vulkan.Discrim1494PresentProbe.noteBorrowPassEnd(cmd.address());
        }
        VK13.vkCmdEndRendering(cmd);
    }

    /**
     * A global memory barrier from a plan's precomputed spec ({@code vkCmdPipelineBarrier2}):
     * the deferred/composite chain's edges are memory dependencies only - image layout transitions
     * ride on the attachment declarations of the passes themselves.
     */
    public static void pipelineBarrier2Memory(VkCommandBuffer cmd, MemoryStack stack,
                                              PackExecutionPlan.BarrierSpec spec) {
        VkMemoryBarrier2.Buffer barriers = VkMemoryBarrier2.calloc(1, stack);
        barriers.get(0).sType$Default()
                .srcStageMask(spec.srcStageMask())
                .srcAccessMask(spec.srcAccessMask())
                .dstStageMask(spec.dstStageMask())
                .dstAccessMask(spec.dstAccessMask());
        VkDependencyInfo dependency = VkDependencyInfo.calloc(stack).sType$Default()
                .pMemoryBarriers(barriers);
        BackendCallCounters.noteBarrier();
        VK13.vkCmdPipelineBarrier2(cmd, dependency);
    }

    private static int loadOp(ActiveRenderTargets.LoadOp op) {
        return switch (op) {
            case LOAD -> VK_ATTACHMENT_LOAD_OP_LOAD;
            case CLEAR -> VK_ATTACHMENT_LOAD_OP_CLEAR;
            case DONT_CARE -> VK_ATTACHMENT_LOAD_OP_DONT_CARE;
        };
    }

    private static int storeOp(ActiveRenderTargets.StoreOp op) {
        return switch (op) {
            case STORE -> VK_ATTACHMENT_STORE_OP_STORE;
            case DONT_CARE -> VK_ATTACHMENT_STORE_OP_DONT_CARE;
            case NONE -> VK13.VK_ATTACHMENT_STORE_OP_NONE;
        };
    }
}
