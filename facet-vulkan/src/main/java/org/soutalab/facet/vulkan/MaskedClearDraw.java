package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkGraphicsPipelineCreateInfo;
import org.lwjgl.vulkan.VkPipelineColorBlendAttachmentState;
import org.lwjgl.vulkan.VkPipelineColorBlendStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDepthStencilStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineDynamicStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineInputAssemblyStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineLayoutCreateInfo;
import org.lwjgl.vulkan.VkPipelineMultisampleStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineRasterizationStateCreateInfo;
import org.soutalab.facet.vulkan.hal.VulkanDynamicRendering;
import org.lwjgl.vulkan.VkPipelineShaderStageCreateInfo;
import org.lwjgl.vulkan.VkStencilOpState;
import org.lwjgl.vulkan.VkPipelineVertexInputStateCreateInfo;
import org.lwjgl.vulkan.VkPipelineViewportStateCreateInfo;
import org.lwjgl.vulkan.VkPushConstantRange;
import org.lwjgl.vulkan.VkRect2D;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkShaderModuleCreateInfo;
import org.lwjgl.vulkan.VkViewport;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;
import java.util.HashMap;
import java.util.Map;

import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_LOAD;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_STORE_OP_STORE;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_A_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_B_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_G_BIT;
import static org.lwjgl.vulkan.VK10.VK_COLOR_COMPONENT_R_BIT;
import static org.lwjgl.vulkan.VK10.VK_CULL_MODE_NONE;
import static org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS;
import static org.lwjgl.vulkan.VK10.VK_DYNAMIC_STATE_SCISSOR;
import static org.lwjgl.vulkan.VK10.VK_DYNAMIC_STATE_STENCIL_REFERENCE;
import static org.lwjgl.vulkan.VK10.VK_DYNAMIC_STATE_VIEWPORT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED;
import static org.lwjgl.vulkan.VK10.VK_FRONT_FACE_COUNTER_CLOCKWISE;
import static org.lwjgl.vulkan.VK10.VK_NULL_HANDLE;
import static org.lwjgl.vulkan.VK10.VK_PIPELINE_BIND_POINT_GRAPHICS;
import static org.lwjgl.vulkan.VK10.VK_POLYGON_MODE_FILL;
import static org.lwjgl.vulkan.VK10.VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
import static org.lwjgl.vulkan.VK10.VK_SAMPLE_COUNT_1_BIT;
import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_FRAGMENT_BIT;
import static org.lwjgl.vulkan.VK10.VK_STENCIL_FACE_FRONT_AND_BACK;
import static org.lwjgl.vulkan.VK10.VK_STENCIL_OP_REPLACE;
import static org.lwjgl.vulkan.VK10.VK_SHADER_STAGE_VERTEX_BIT;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.vkCmdBindPipeline;
import static org.lwjgl.vulkan.VK10.vkCmdDraw;
import static org.lwjgl.vulkan.VK10.vkCmdPushConstants;
import static org.lwjgl.vulkan.VK10.vkCmdSetScissor;
import static org.lwjgl.vulkan.VK10.vkCmdSetStencilReference;
import static org.lwjgl.vulkan.VK10.vkCmdSetViewport;
import static org.lwjgl.vulkan.VK10.vkCreatePipelineLayout;
import static org.lwjgl.vulkan.VK10.vkCreateShaderModule;
import static org.lwjgl.vulkan.VK10.vkDestroyPipeline;
import static org.lwjgl.vulkan.VK10.vkDestroyPipelineLayout;
import static org.lwjgl.vulkan.VK10.vkDestroyShaderModule;
import static org.lwjgl.vulkan.VK13.vkCmdBeginRendering;
import static org.lwjgl.vulkan.VK13.vkCmdEndRendering;

/**
 * The masked form of a {@code glClear}: the clear a partial {@code glColorMask} asks for.
 * <p>
 * Vulkan has no per-channel clear - {@code vkCmdClearAttachments} and
 * {@code vkCmdClearColorImage} erase every channel of the attachments they name - so a clear
 * issued under a partial channel mask (the anaglyph passes are the named real-world user:
 * clear colour with only red, then only green/blue, writable) cannot ride the native path
 * without erasing channels GL said to keep. The honest form is a draw: a fullscreen triangle
 * whose fragment stage outputs the clear colour, on a pipeline whose colour write mask is
 * exactly the GL channel mask, so the masked-off channels keep their texels. The full-mask
 * case never reaches this class - every seat keeps the native clear byte-identical there
 * ({@link #requiresMaskedForm} is the routing decision the seats and the tests share).
 * <p>
 * Two flavours share one pipeline layout and one shader pair: an in-pass flavour (a classic
 * render-pass pipeline, for the seats that record inside an open pass) and a dynamic-rendering
 * flavour (for the seats that clear an image outside any pass, where the native form was
 * {@code vkCmdClearColorImage}). Depth is never this class's business: the depth half of a
 * clear stays native everywhere, because {@code glDepthMask} is already folded into the
 * buffer mask by {@code FramebufferClearState.effectiveClearMask}.
 * <p>
 * Lifetimes: pipelines are created lazily per (pass or format, attachment count, channel
 * mask, active slot) and destroyed through {@link VulkanRetireQueue}, which the backend
 * drains only after a successful wait; {@link #destroyIdle} clears the caches, so a draw
 * after a drain simply recreates what it needs. The exception is an instance whose draws
 * are recorded into command buffers that are re-submitted indefinitely (the present
 * blit's alpha fill): destroying its pipeline at an idle drain would leave those buffers
 * naming a destroyed pipeline - and, once the handle is reused, an unrelated one - at
 * their next submit (issue #1606). Such an instance is created with
 * {@code retireOnIdle} false and its owner destroys it explicitly, after the buffers
 * that name it are gone.
 */
final class MaskedClearDraw {

    /** The widest attachment set the fragment stage declares outputs for. */
    static final int MAX_ATTACHMENTS = 8;

    private final VulkanContext context;
    private final VkDevice device;

    private long layout;
    private long vertexModule;
    /** Fragment modules per attachment count (index 1..MAX_ATTACHMENTS), lazily created. */
    private final long[] fragmentModules = new long[MAX_ATTACHMENTS + 1];
    private boolean retireRegistered;
    private final boolean retireOnIdle;

    /**
     * The dynamic-flavour pipeline key: colour format, attachment count, depth format,
     * channel mask and active slot, all by value - the record this replaces. Mutable so
     * one probe instance can answer every lookup (see {@link #dynamicProbe}); a stored
     * key is never re-set after insertion, so its hash cannot move under the map.
     */
    private static final class DynamicKey {
        int colorFormat;
        int attachmentCount;
        int depthFormat;
        int channelMask;
        int activeSlot;

        DynamicKey() {
        }

        DynamicKey(int colorFormat, int attachmentCount, int depthFormat, int channelMask, int activeSlot) {
            this.set(colorFormat, attachmentCount, depthFormat, channelMask, activeSlot);
        }

        void set(int colorFormat, int attachmentCount, int depthFormat, int channelMask, int activeSlot) {
            this.colorFormat = colorFormat;
            this.attachmentCount = attachmentCount;
            this.depthFormat = depthFormat;
            this.channelMask = channelMask;
            this.activeSlot = activeSlot;
        }

        @Override
        public boolean equals(Object other) {
            return other instanceof DynamicKey k
                    && this.colorFormat == k.colorFormat
                    && this.attachmentCount == k.attachmentCount
                    && this.depthFormat == k.depthFormat
                    && this.channelMask == k.channelMask
                    && this.activeSlot == k.activeSlot;
        }

        @Override
        public int hashCode() {
            int h = this.colorFormat;
            h = 31 * h + this.attachmentCount;
            h = 31 * h + this.depthFormat;
            h = 31 * h + this.channelMask;
            return 31 * h + this.activeSlot;
        }
    }

    private final Map<DynamicKey, Long> dynamicPipelines = new HashMap<>();

    /** Reusable lookup probe for {@link #dynamicPipelines}; never stored in the map. */
    private final DynamicKey dynamicProbe = new DynamicKey();

    /** Pipelines for the per-attachment-format form (the Lane 3 sink seat). */
    private final Map<String, Long> multiFormatPipelines = new HashMap<>();

    private long maskedDraws;

    MaskedClearDraw(VulkanContext context) {
        this(context, true);
    }

    MaskedClearDraw(VulkanContext context, boolean retireOnIdle) {
        this.context = context;
        this.device = context.device();
        this.retireOnIdle = retireOnIdle;
    }

    // ------------------------------------------------------------ pure decisions

    /**
     * {@return whether a colour clear issued under {@code channelMask} must take the masked
     * form}: the mask names some but not all channels. The full mask stays on the native
     * path, and an all-off mask never reaches application at all - the effective buffer mask
     * drops the colour bit before any seat sees the clear.
     */
    static boolean requiresMaskedForm(int channelMask) {
        int channels = channelMask & 0xF;
        return channels != 0 && channels != 0xF;
    }

    /**
     * {@return whether a stencil clear issued under {@code stencilWriteMask} must
     * take the masked form}: the mask names some but not all stencil bits. The full
     * mask stays native and an all-off mask drops the aspect before any seat, the
     * same routing as colour (q-facet-v040-1153).
     */
    static boolean requiresMaskedStencilForm(int stencilWriteMask) {
        int bits = stencilWriteMask & 0xFF;
        return bits != 0 && bits != 0xFF;
    }

    /**
     * Maps the GL channel mask (NativeRasterState bits R=1, G=2, B=4, A=8) to the Vulkan
     * colour-component mask a pipeline's blend state carries. Written out bit by bit rather
     * than copied: the two numberings agree today, and the mapping is the contract a test
     * pins, not a coincidence to lean on.
     */
    static int vkComponentMask(int channelMask) {
        int mask = 0;
        if ((channelMask & 1) != 0) {
            mask |= VK_COLOR_COMPONENT_R_BIT;
        }
        if ((channelMask & 2) != 0) {
            mask |= VK_COLOR_COMPONENT_G_BIT;
        }
        if ((channelMask & 4) != 0) {
            mask |= VK_COLOR_COMPONENT_B_BIT;
        }
        if ((channelMask & 8) != 0) {
            mask |= VK_COLOR_COMPONENT_A_BIT;
        }
        return mask;
    }

    /**
     * The per-attachment Vulkan write masks for one masked draw. {@code activeSlot} names the
     * one attachment that receives the clear - the in-pass queued-clear seat uses it to mirror
     * the native {@code vkCmdClearAttachments} footprint, which names attachment 0 only - or
     * is negative when every attachment receives it, which is what the native image clear and
     * the deferred pair clear both do (one colour, every slot).
     */
    static int[] writeMasks(int attachmentCount, int channelMask, int activeSlot) {
        int[] masks = new int[attachmentCount];
        int vk = vkComponentMask(channelMask);
        if (activeSlot < 0) {
            java.util.Arrays.fill(masks, vk);
        } else if (activeSlot < attachmentCount) {
            masks[activeSlot] = vk;
        }
        return masks;
    }

    /** {@return how many masked clear draws this instance has recorded}. */
    long maskedDraws() {
        return this.maskedDraws;
    }

    // ------------------------------------------------------------ recording

    /**
     * Records the masked form inside an open render pass, over the clear rect
     * ({@code x}, {@code y}, {@code width}, {@code height}).
     * <p>
     * The draw sets the dynamic viewport and scissor to the rect; both are dynamic state the
     * caller owns, so a caller whose pass continues afterwards restores them (the queued-clear
     * seat re-sets the window's own state; the pass-begin seat is followed by the window's own
     * viewport setup before anything draws).
     */
    void recordInPassDynamic(VkCommandBuffer cmd, MemoryStack stack, int colorFormat, int attachmentCount,
                             int depthFormat, int activeSlot, int channelMask, float[] rgba,
                             int x, int y, int width, int height) {
        long pipeline = dynamicPipeline(colorFormat, attachmentCount, depthFormat, channelMask, activeSlot);
        recordDraw(cmd, stack, pipeline, rgba, x, y, width, height);
    }

    /**
     * The Lane 3 sink form: every attachment in {@code colorFormats} receives the
     * masked clear (the native Lane 3 clear names every routed attachment, unlike
     * the queued-clear seat's attachment 0), and the formats may differ per
     * attachment (an MRT framebuffer), so the pipeline carries each one.
     * {@code stencilFormat} is explicit because a depth format with stencil bits
     * does not always mean the rendering instance carries a stencil attachment.
     * A non-negative {@code activeSlot} narrows the clear to that one draw-buffer
     * slot (the {@code glClearBufferfv} form, q-facet-v040-1155); the other
     * slots' write masks are zero, so their texels survive.
     */
    void recordInPassDynamicFormats(VkCommandBuffer cmd, MemoryStack stack, int[] colorFormats,
                                    int depthFormat, int stencilFormat, int channelMask, float[] rgba,
                                    int stencilWriteMask, int stencilClearValue,
                                    int x, int y, int width, int height, int activeSlot) {
        int stencilMask = requiresMaskedStencilForm(stencilWriteMask) ? stencilWriteMask & 0xFF : 0;
        String key = java.util.Arrays.toString(colorFormats) + '/' + depthFormat + '/'
                + stencilFormat + '/' + channelMask + '/' + stencilMask + '/' + activeSlot;
        Long cached = this.multiFormatPipelines.get(key);
        long pipeline;
        if (cached != null) {
            pipeline = cached;
        } else {
            pipeline = buildPipeline(colorFormats, depthFormat, stencilFormat,
                    writeMasks(colorFormats.length, channelMask, activeSlot), stencilMask);
            this.multiFormatPipelines.put(key, pipeline);
        }
        recordDraw(cmd, stack, pipeline, rgba, stencilMask == 0 ? -1 : stencilClearValue & 0xFF,
                x, y, width, height);
    }

    private void recordDraw(VkCommandBuffer cmd, MemoryStack stack, long pipeline, float[] rgba,
                            int x, int y, int width, int height) {
        recordDraw(cmd, stack, pipeline, rgba, -1, x, y, width, height);
    }

    private void recordDraw(VkCommandBuffer cmd, MemoryStack stack, long pipeline, float[] rgba,
                            int stencilReference, int x, int y, int width, int height) {
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        setViewportAndScissor(cmd, stack, x, y, width, height);
        if (stencilReference >= 0) {
            vkCmdSetStencilReference(cmd, VK_STENCIL_FACE_FRONT_AND_BACK, stencilReference);
        }
        vkCmdPushConstants(cmd, this.layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0,
                stack.floats(rgba[0], rgba[1], rgba[2], rgba[3]));
        VulkanPushCache.SHARED.invalidate();
        vkCmdDraw(cmd, 3, 1, 0, 0);
        this.maskedDraws++;
    }

    /**
     * Records the masked form over images that rest outside any pass, as one dynamic-rendering
     * instance over {@code colorViews} (all of one format, all already in
     * {@code imageLayout} - GENERAL at every seat that uses this flavour, which dynamic
     * rendering accepts as an attachment layout). Load op is LOAD: the masked-off channels
     * keep their texels because the write mask never names them, and the masked-on channels
     * are overwritten wholesale, so nothing needs the clear the load op would name.
     * <p>
     * Ordering against earlier and later work is the caller's, exactly as it was for the
     * {@code vkCmdClearColorImage} this replaces: the caller records the barriers that
     * published the image to its consumers, with this draw's colour-attachment writes as the
     * source side where the native clear's transfer writes used to be.
     */
    void recordDynamic(VkCommandBuffer cmd, MemoryStack stack, long[] colorViews, int colorFormat,
                       int imageLayout, int channelMask, float[] rgba, int width, int height) {
        long pipeline = dynamicPipeline(colorFormat, colorViews.length, VK_FORMAT_UNDEFINED, channelMask, -1);
        VkRenderingAttachmentInfo.Buffer attachments = VkRenderingAttachmentInfo.calloc(colorViews.length, stack);
        for (int i = 0; i < colorViews.length; i++) {
            attachments.get(i).sType$Default()
                    .imageView(colorViews[i])
                    .imageLayout(imageLayout)
                    .loadOp(VK_ATTACHMENT_LOAD_OP_LOAD)
                    .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        }
        VkRenderingInfo rendering = VkRenderingInfo.calloc(stack).sType$Default()
                .renderArea(VkRect2D.calloc(stack)
                        .offset(org.lwjgl.vulkan.VkOffset2D.calloc(stack).set(0, 0))
                        .extent(org.lwjgl.vulkan.VkExtent2D.calloc(stack).set(width, height)))
                .layerCount(1)
                .pColorAttachments(attachments);
        // Issue #1879, the 09592 residue after PR #1950: a masked clear that declares
        // COLOR_ATTACHMENT_OPTIMAL over the borrowed present view must carry the
        // present-borrow acquire in this very buffer first, exactly as PR #1950's
        // funnels do. The GENERAL seats are untouched: the acquire would move the
        // image to the render layout, which a GENERAL begin does not declare. The
        // helper is view-guarded, so owned views never touch the borrow.
        if (imageLayout == org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL) {
            for (long colorView : colorViews) {
                org.soutalab.facet.vulkan.FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(
                        cmd, colorView);
            }
        }
        vkCmdBeginRendering(cmd, rendering);
        vkCmdBindPipeline(cmd, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline);
        setViewportAndScissor(cmd, stack, 0, 0, width, height);
        vkCmdPushConstants(cmd, this.layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0,
                stack.floats(rgba[0], rgba[1], rgba[2], rgba[3]));
        VulkanPushCache.SHARED.invalidate();
        vkCmdDraw(cmd, 3, 1, 0, 0);
        vkCmdEndRendering(cmd);
        this.maskedDraws++;
    }

    private static void setViewportAndScissor(VkCommandBuffer cmd, MemoryStack stack,
                                              int x, int y, int width, int height) {
        VkViewport.Buffer viewport = VkViewport.calloc(1, stack);
        viewport.get(0).set(x, y, width, height, 0.0f, 1.0f);
        vkCmdSetViewport(cmd, 0, viewport);
        VkRect2D.Buffer scissor = VkRect2D.calloc(1, stack);
        scissor.get(0).offset().set(x, y);
        scissor.get(0).extent().set(width, height);
        vkCmdSetScissor(cmd, 0, scissor);
    }

    // ------------------------------------------------------------ pipeline factory

    private long dynamicPipeline(int colorFormat, int attachmentCount, int depthFormat, int channelMask, int activeSlot) {
        // One probe re-set per lookup instead of a fresh key per masked clear, hit
        // included; an insertion files its own key so re-setting the probe cannot
        // move an installed pipeline. Recording is render-thread only, like the
        // rest of this class, so the probe needs no synchronisation.
        this.dynamicProbe.set(colorFormat, attachmentCount, depthFormat, channelMask, activeSlot);
        Long cached = this.dynamicPipelines.get(this.dynamicProbe);
        if (cached != null) {
            return cached;
        }
        long pipeline = buildPipeline(colorFormat, attachmentCount, depthFormat,
                writeMasks(attachmentCount, channelMask, activeSlot));
        this.dynamicPipelines.put(
                new DynamicKey(colorFormat, attachmentCount, depthFormat, channelMask, activeSlot), pipeline);
        return pipeline;
    }

    /** Builds a pipeline whose blend state carries one write mask per color attachment. */
    private long buildPipeline(int colorFormat, int attachmentCount, int depthFormat, int[] masks) {
        int[] colorFormats = new int[attachmentCount];
        java.util.Arrays.fill(colorFormats, colorFormat);
        int stencilFormat = org.soutalab.facet.vulkan.VulkanDepthFormat.hasStencil(depthFormat)
                ? depthFormat : VK_FORMAT_UNDEFINED;
        return buildPipeline(colorFormats, depthFormat, stencilFormat, masks, 0);
    }

    private long buildPipeline(int[] colorFormats, int depthFormat, int stencilFormat, int[] masks,
                               int stencilWriteMask) {
        int attachmentCount = colorFormats.length;
        ensureLayoutAndModules();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            VkPipelineShaderStageCreateInfo.Buffer stages = VkPipelineShaderStageCreateInfo.calloc(2, stack);
            stages.get(0).sType$Default().stage(VK_SHADER_STAGE_VERTEX_BIT)
                    .module(this.vertexModule).pName(stack.UTF8("main"));
            stages.get(1).sType$Default().stage(VK_SHADER_STAGE_FRAGMENT_BIT)
                    .module(fragmentModule(attachmentCount)).pName(stack.UTF8("main"));
            VkPipelineVertexInputStateCreateInfo vertexInput =
                    VkPipelineVertexInputStateCreateInfo.calloc(stack).sType$Default();
            VkPipelineInputAssemblyStateCreateInfo assembly =
                    VkPipelineInputAssemblyStateCreateInfo.calloc(stack).sType$Default()
                            .topology(VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST);
            VkPipelineViewportStateCreateInfo viewport =
                    VkPipelineViewportStateCreateInfo.calloc(stack).sType$Default()
                            .viewportCount(1).scissorCount(1);
            VkPipelineRasterizationStateCreateInfo raster =
                    VkPipelineRasterizationStateCreateInfo.calloc(stack).sType$Default()
                            .polygonMode(VK_POLYGON_MODE_FILL).lineWidth(1.0f)
                            .cullMode(VK_CULL_MODE_NONE).frontFace(VK_FRONT_FACE_COUNTER_CLOCKWISE);
            VkPipelineMultisampleStateCreateInfo multisample =
                    VkPipelineMultisampleStateCreateInfo.calloc(stack).sType$Default()
                            .rasterizationSamples(VK_SAMPLE_COUNT_1_BIT);
            // Depth stays out of the masked form entirely: the depth half of the clear
            // is recorded natively beside it, and this draw must not test or write it.
            // Stencil joins only for a partial glStencilMask (q-facet-v040-1153): the
            // test always passes and every op replaces, so the pipeline write mask is
            // the whole semantics - writable bits take the clear value (the dynamic
            // stencil reference), masked-off bits keep their texels.
            VkPipelineDepthStencilStateCreateInfo depthStencil =
                    VkPipelineDepthStencilStateCreateInfo.calloc(stack).sType$Default()
                            .depthTestEnable(false).depthWriteEnable(false)
                            .stencilTestEnable(stencilWriteMask != 0);
            if (stencilWriteMask != 0) {
                VkStencilOpState.Buffer stencilOps = VkStencilOpState.calloc(2, stack);
                for (int face = 0; face < 2; face++) {
                    stencilOps.get(face).failOp(VK_STENCIL_OP_REPLACE)
                            .passOp(VK_STENCIL_OP_REPLACE).depthFailOp(VK_STENCIL_OP_REPLACE)
                            .compareOp(VK_COMPARE_OP_ALWAYS).compareMask(0xFF)
                            .writeMask(stencilWriteMask).reference(0);
                }
                depthStencil.front(stencilOps.get(0)).back(stencilOps.get(1));
            }
            VkPipelineColorBlendAttachmentState.Buffer attachments =
                    VkPipelineColorBlendAttachmentState.calloc(attachmentCount, stack);
            for (int i = 0; i < attachmentCount; i++) {
                attachments.get(i).blendEnable(false).colorWriteMask(masks[i]);
            }
            VkPipelineColorBlendStateCreateInfo blend =
                    VkPipelineColorBlendStateCreateInfo.calloc(stack).sType$Default()
                            .pAttachments(attachments);
            VkPipelineDynamicStateCreateInfo dynamic =
                    VkPipelineDynamicStateCreateInfo.calloc(stack).sType$Default()
                            .pDynamicStates(stencilWriteMask != 0
                                    ? stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR,
                                            VK_DYNAMIC_STATE_STENCIL_REFERENCE)
                                    : stack.ints(VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR));
            VkGraphicsPipelineCreateInfo.Buffer info = VkGraphicsPipelineCreateInfo.calloc(1, stack);
            VkGraphicsPipelineCreateInfo create = info.get(0).sType$Default()
                    .pStages(stages).pVertexInputState(vertexInput).pInputAssemblyState(assembly)
                    .pViewportState(viewport).pRasterizationState(raster).pMultisampleState(multisample)
                    .pDepthStencilState(depthStencil).pColorBlendState(blend).pDynamicState(dynamic)
                    .layout(this.layout).basePipelineIndex(-1);
            create.pNext(VulkanDynamicRendering.pipelineRenderingInfo(stack,
                    colorFormats, depthFormat, stencilFormat).address());
            LongBuffer handle = stack.callocLong(1);
            int result = VulkanContext.createGraphicsPipelines(this.device, info, handle, "masked-clear");
            check(result, "graphics pipeline");
            return handle.get(0);
        }
    }

    private void ensureLayoutAndModules() {
        if (this.layout != 0L) {
            return;
        }
        try (MemoryStack stack = MemoryStack.stackPush()) {
            LongBuffer handle = stack.callocLong(1);
            VkPushConstantRange.Buffer range = VkPushConstantRange.calloc(1, stack);
            range.get(0).stageFlags(VK_SHADER_STAGE_FRAGMENT_BIT).offset(0).size(16);
            VkPipelineLayoutCreateInfo layoutInfo = VkPipelineLayoutCreateInfo.calloc(stack).sType$Default()
                    .pPushConstantRanges(range);
            check(vkCreatePipelineLayout(this.device, layoutInfo, null, handle), "pipeline layout");
            this.layout = handle.get(0);
            this.vertexModule = shaderModule(SpirvShaders.loadBytes(SpirvShaders.CLEAR_MASK_VERTEX));
        }
        if (this.retireOnIdle && !this.retireRegistered) {
            this.retireRegistered = true;
            VulkanRetireQueue.retire(this.device.address(), this::destroyIdle);
        }
    }

    /** Returns (creating if needed) the fragment module declaring exactly {@code attachmentCount} outputs. */
    private long fragmentModule(int attachmentCount) {
        if (attachmentCount < 1 || attachmentCount > MAX_ATTACHMENTS) {
            throw new IllegalArgumentException("masked clear attachmentCount out of range: " + attachmentCount);
        }
        ensureLayoutAndModules();
        long module = this.fragmentModules[attachmentCount];
        if (module == 0L) {
            module = shaderModule(SpirvShaders.loadBytes(SpirvShaders.clearMaskFragment(attachmentCount)));
            this.fragmentModules[attachmentCount] = module;
        }
        return module;
    }

    /** Pure mapping pinned by tests: the fragment variant name for an attachment count. */
    static String fragmentVariantFor(int attachmentCount) {
        return SpirvShaders.clearMaskFragment(attachmentCount);
    }

    private long shaderModule(byte[] spirv) {
        ByteBuffer code = MemoryUtil.memAlloc(spirv.length);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            code.put(spirv).flip();
            VkShaderModuleCreateInfo info = VkShaderModuleCreateInfo.calloc(stack).sType$Default().pCode(code);
            LongBuffer handle = stack.mallocLong(1);
            check(vkCreateShaderModule(this.device, info, null, handle), "shader module");
            return handle.get(0);
        } finally {
            MemoryUtil.memFree(code);
        }
    }

    /** Destroys every cached pipeline, the layout and the modules; later draws recreate them. */
    void destroyIdle() {
        for (long pipeline : this.dynamicPipelines.values()) {
            vkDestroyPipeline(this.device, pipeline, null);
        }
        this.dynamicPipelines.clear();
        for (long pipeline : this.multiFormatPipelines.values()) {
            vkDestroyPipeline(this.device, pipeline, null);
        }
        this.multiFormatPipelines.clear();
        for (int i = 1; i < this.fragmentModules.length; i++) {
            if (this.fragmentModules[i] != 0L) {
                vkDestroyShaderModule(this.device, this.fragmentModules[i], null);
                this.fragmentModules[i] = 0L;
            }
        }
        if (this.vertexModule != 0L) {
            vkDestroyShaderModule(this.device, this.vertexModule, null);
        }
        if (this.layout != 0L) {
            vkDestroyPipelineLayout(this.device, this.layout, null);
        }
        this.vertexModule = 0L;
        this.layout = 0L;
    }

    private static void check(int result, String operation) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException("Masked clear " + operation + " failed with VkResult " + result);
        }
    }
}
