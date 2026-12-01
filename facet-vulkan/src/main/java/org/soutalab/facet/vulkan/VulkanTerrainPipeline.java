package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkAttachmentDescription;
import org.lwjgl.vulkan.VkAttachmentReference;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkRenderPassCreateInfo;
import org.lwjgl.vulkan.VkSubpassDescription;

import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK10.*;

/**
 * The static factory for the frame-shaped {@code VkRenderPass} objects Lane 2 records into.
 * <p>
 * This class used to also be the per-terrain-pass graphics pipeline (one instance per terrain pass,
 * created through a {@code create(...)} factory). That instance side was production-dead: nothing in
 * the tree ever called the factory, the recorder's terrain argument was null at every seat, and every
 * window therefore opened with the standalone frame pass built here. The instance pipeline, its
 * descriptor machinery and its per-pass descriptions were removed in the legacy-zero refactor;
 * terrain itself is drawn by the Lane 1 frontend, which declares its own vertex input and
 * descriptor layout.
 * <p>
 * What remains is the render-pass factory the recorder and the frame target share: the frame pass,
 * the chain-pair pass and their format / attachment-count variants, all built by
 * {@link #buildFrameRenderPass}. The passes are shells on purpose - every attachment's
 * initialLayout equals its finalLayout (the colour layout is {@link #COLOR_ATTACHMENT_LAYOUT}, the
 * depth layout {@link #DEPTH_ATTACHMENT_LAYOUT}, both borrowed from {@code GllessFrameTarget} so
 * they cannot drift from the layouts its acquire and release barriers use) and no subpass
 * dependencies are declared, because all synchronisation lives in those barriers. See
 * {@link #buildFrameRenderPass} for the full reasoning.
 * <p>
 * Ownership: the handles built here are owned and destroyed by the backend
 * ({@code VulkanBackendAdapter}); this class keeps no state.
 */
public final class VulkanTerrainPipeline {

    private VulkanTerrainPipeline() {
    }

    /**
     * The classic frame colour attachment format. The frame's format is no longer always this constant:
     * since Stage 1's BGRA ignition it follows the surface (see
     * {@link VulkanContext#facet$frameColorFormat()}), and the default pass builders take it from the
     * context. This constant remains as the classic default - the format of an RGBA surface's frame, and
     * the value the decision returns before any surface has spoken.
     */
    public static final int COLOR_FORMAT = VK_FORMAT_R8G8B8A8_UNORM;

    /**
     * The terrain depth attachment format, matching the depth image of the interop frame target.
     */
    // The depth attachment's format is no longer a constant: it comes from VulkanDepthFormat, which asks the device
    // what it can use as a depth-stencil attachment that can also be sampled (see that class for why a fixed
    // format is wrong on one of the two GPUs this project verifies on).

    /**
     * The layout the color attachment is expected to be in when the render pass begins, and the layout it is left
     * in when the render pass ends.
     * <p>
     * This is {@code GllessFrameTarget.COLOR_RENDER_LAYOUT} by reference rather than by value: the frame target
     * transitions the shared color image from {@code VK_IMAGE_LAYOUT_GENERAL} (the layout OpenGL declares through
     * {@code GL_LAYOUT_GENERAL_EXT}) into this layout in {@code recordAcquireBarriers} and back in
     * {@code recordReleaseBarriers}. Reusing the constant makes a mismatch impossible; a literal here would be a
     * silent validation error the first time the frame target changes.
     */
    public static final int COLOR_ATTACHMENT_LAYOUT = GllessFrameTarget.COLOR_RENDER_LAYOUT;

    /**
     * The layout the depth attachment is expected to be in when the render pass begins, and the layout it is left
     * in when the render pass ends. See {@link #COLOR_ATTACHMENT_LAYOUT} for why this references the frame target.
     */
    public static final int DEPTH_ATTACHMENT_LAYOUT = GllessFrameTarget.DEPTH_RENDER_LAYOUT;


    /**
     * Builds a render pass compatible with the frame target's attachments without any terrain pipeline - the
     * standalone handle UI draws use when no terrain pass has run yet (the GL-less menu screen is the case: every
     * batch is immediate and no pass ever opens).
     */
    static long createFrameRenderPass(VulkanContext context) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, context.facet$frameColorFormat());
        }
    }

    /**
     * The frame-shaped pass (load/store, one colour) in a non-default colour format - the pass immediate and
     * mod-program pipelines for a non-{@code RGBA8_UNORM} chain pair are built against (QUEUE 404). It is
     * compatible with that class' one-colour chain pass: compatibility compares attachment formats, samples and
     * subpass references, not load/store operations, which is the same relation the frame pass has to the
     * ordinary chain pass.
     */
    static long createFrameRenderPass(VulkanContext context, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, 1, colorFormat);
        }
    }

    /** Multi-target load/store-depth render pass for shader-pack terrain passes (MRT gbuffers / shadow). */
    static long createFrameRenderPass(VulkanContext context, int colorAttachments, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), false, colorAttachments, colorFormat);
        }
    }

    /**
     * Builds the render pass a mod's own framebuffer draws through: the frame pass' attachments and subpass, with the
     * depth attachment cleared and discarded instead of loaded and stored.
     * <p>
     * <b>Why this is legal to use with the frame pass' pipelines.</b> Vulkan's render-pass compatibility rule compares
     * the attachment formats, samples and the subpass' attachment references - not the load and store operations
     * (VUID-vkCmdBeginRenderPass-renderPass-06045 and the "Render Pass Compatibility" section). So a pipeline built
     * against the frame pass may be bound inside this one, which is what lets the same immediate and mod-program
     * pipelines draw here.
     * <p>
     * <b>Why it is worth a second render pass.</b> A mod's bloom chain binds framebuffers that have no depth
     * attachment at all, so its passes never read or write depth. Under the frame pass every one of them loaded and
     * stored the pair's full depth image: measured on the KPI scene (legs {@code r15ab-on-amd} / {@code r15ab-off-amd},
     * same jar, {@code modPrograms} the only difference), drawing the chain costs 585 us a frame of which only 224 us
     * is the window recording - the rest is the passes themselves, and the depth traffic is the part the mod never
     * asked for. {@code CLEAR} is a fast clear (no read) and {@code DONT_CARE} writes nothing back, so the depth
     * traffic drops to the clear alone.
     * <p>
     * The picture is unchanged because the chain's draws have {@code depthWrite=false}: with the frame pass' LOAD the
     * depth held whatever the previous pass left (nothing wrote it), and with CLEAR it holds 1.0 - the same value a
     * fresh framebuffer has, and the value a {@code LESS} test at the quad's z passes against either way.
     */
    static long createChainPairRenderPass(VulkanContext context) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, context.facet$frameColorFormat());
        }
    }

    /**
     * The chain-pair pass for a multi-target framebuffer: {@code colorAttachments} colour attachments in the
     * frame pass' format and layout, then the depth in its discard form.
     * <p>
     * Unlike the one-colour chain pass this one is <em>not</em> compatible with the frame pass' pipelines:
     * render-pass compatibility compares the subpass' attachment count and references, so a pipeline drawn here
     * must have been built against this pass. That is the mod programs' case - a program that writes several
     * fragment outputs only ever draws into the framebuffer that attaches that many targets - and the mod-program
     * pipeline cache keys on the render pass for exactly this reason.
     */
    static long createChainPairRenderPass(VulkanContext context, int colorAttachments) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, colorAttachments,
                    context.facet$frameColorFormat());
        }
    }

    /**
     * The chain-pair pass for a pair allocated in a non-default colour format (QUEUE 404): the discard-depth
     * form above, with every colour attachment in {@code colorFormat}. A pass built for one format cannot attach
     * an image of another, so the (attachment count, format class) pair is the variant key the backend caches by.
     */
    static long createChainPairRenderPass(VulkanContext context, int colorAttachments, int colorFormat) {
        try (MemoryStack stack = MemoryStack.stackPush()) {
            return buildFrameRenderPass(stack, context.device(), true, colorAttachments, colorFormat);
        }
    }

    /**
     * The one-colour frame-shaped pass in the frame's own format (Stage 1 BGRA ignition): the format is a
     * parameter rather than the {@link #COLOR_FORMAT} constant because the frame's format follows the
     * surface - on a BGRA surface every default pass must declare B8G8R8A8, or the framebuffers built over
     * the frame's views name a format the pass does not. {@link #COLOR_FORMAT} remains the classic
     * default the context's decision returns on an RGBA surface.
     */
    private static long buildFrameRenderPass(MemoryStack stack, VkDevice device, boolean discardDepth,
            int colorFormat) {
        return buildFrameRenderPass(stack, device, discardDepth, 1, colorFormat);
    }

    private static long buildFrameRenderPass(MemoryStack stack, VkDevice device, boolean discardDepth,
            int colorAttachments, int colorFormat) {
        int colors = Math.max(1, colorAttachments);
        VkAttachmentDescription.Buffer attachments = VkAttachmentDescription.calloc(colors + 1, stack);
        for (int index = 0; index < colors; index++) {
            VkAttachmentDescription color = attachments.get(index);
            color.format(colorFormat)
                    .samples(VK_SAMPLE_COUNT_1_BIT)
                    // LOAD, not CLEAR: the frame target is shared with OpenGL, which has already cleared it and may
                    // already have drawn into it, so clearing here would erase that work.
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .initialLayout(COLOR_ATTACHMENT_LAYOUT)
                    .finalLayout(COLOR_ATTACHMENT_LAYOUT);
        }
        VkAttachmentDescription depth = attachments.get(colors);
        // The attachment must be the format the frame target's depth image was created with, and that is now chosen
        // from the device's capabilities rather than fixed. A render pass declared with one depth format over an image
        // created with another is invalid, which is why the two sites share one decision.
        depth.format(VulkanDepthFormat.chosen())
                .samples(VK_SAMPLE_COUNT_1_BIT)
                .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE)
                // The chosen format carries a stencil plane (D32_SFLOAT_S8_UINT first), and a pass
                // whose stencil operations are DONT_CARE is licensed to discard that plane - so the
                // stencil is loaded and stored with the depth, keeping whatever an earlier pass or a
                // stencil-using draw left there. On a stencil-less fallback format the two operations
                // name no aspect and are ignored, as they were when the format was fixed.
                .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                .stencilStoreOp(VK_ATTACHMENT_STORE_OP_STORE)
                .initialLayout(DEPTH_ATTACHMENT_LAYOUT)
                .finalLayout(DEPTH_ATTACHMENT_LAYOUT);
        if (discardDepth) {
            // The mod's own framebuffer has no depth attachment, so nothing reads what a previous pass left and
            // nothing reads what this one writes. CLEAR is a fast clear and DONT_CARE writes nothing back; the
            // attachment format, samples and reference are unchanged, which is what keeps the frame pass' pipelines
            // compatible with this pass. The stencil plane is discarded with the depth.
            depth.loadOp(VK_ATTACHMENT_LOAD_OP_CLEAR).storeOp(VK_ATTACHMENT_STORE_OP_DONT_CARE)
                    .stencilLoadOp(VK_ATTACHMENT_LOAD_OP_DONT_CARE)
                    .stencilStoreOp(VK_ATTACHMENT_STORE_OP_DONT_CARE);
        }

        VkAttachmentReference.Buffer colorReferences = VkAttachmentReference.calloc(colors, stack);
        for (int index = 0; index < colors; index++) {
            colorReferences.get(index).attachment(index).layout(COLOR_ATTACHMENT_LAYOUT);
        }
        VkAttachmentReference depthReference = VkAttachmentReference.calloc(stack)
                .attachment(colors).layout(DEPTH_ATTACHMENT_LAYOUT);
        VkSubpassDescription.Buffer subpasses = VkSubpassDescription.calloc(1, stack);
        subpasses.get(0).pipelineBindPoint(VK_PIPELINE_BIND_POINT_GRAPHICS)
                .colorAttachmentCount(colors)
                .pColorAttachments(colorReferences)
                .pDepthStencilAttachment(depthReference);

        // No subpass dependencies are declared, for two reasons. First, this render pass performs no layout
        // transition of its own: initialLayout and finalLayout are the same attachment layouts, and
        // GllessFrameTarget.recordAcquireBarriers / recordReleaseBarriers do the transitions outside the pass.
        // Second, those two barriers already carry every dependency this pass needs: both use
        // VK_PIPELINE_STAGE_ALL_COMMANDS_BIT on both sides with the attachment read and write access masks, so the
        // GL blit written into the shared images is available and visible to the attachment loads, and the terrain
        // writes are available for the release barrier that hands the images back to OpenGL. That barrier-driven
        // pattern is the one the interop probe was validated with on both target GPUs. The implicit external
        // dependencies Vulkan adds carry no access masks, so declaring narrower explicit dependencies on top would
        // only add ways to get the stage masks wrong.
        VkRenderPassCreateInfo create = VkRenderPassCreateInfo.calloc(stack).sType$Default()
                .pAttachments(attachments)
                .pSubpasses(subpasses);
        LongBuffer handle = stack.mallocLong(1);
        check(vkCreateRenderPass(device, create, null, handle), "vkCreateRenderPass");
        return handle.get(0);
    }

    private static void check(int result, String operation) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(operation + " returned " + result);
        }
    }
}
