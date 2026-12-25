package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;
import org.lwjgl.vulkan.VkBufferCreateInfo;
import org.lwjgl.vulkan.VkBufferImageCopy;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.lwjgl.vulkan.VkImageCreateInfo;
import org.lwjgl.vulkan.VkImageMemoryBarrier2;
import org.lwjgl.vulkan.VkImageViewCreateInfo;
import org.lwjgl.vulkan.VkMemoryAllocateInfo;
import org.lwjgl.vulkan.VkMemoryRequirements;
import org.lwjgl.vulkan.VkRenderingAttachmentInfo;
import org.lwjgl.vulkan.VkRenderingInfo;
import org.lwjgl.vulkan.VkSamplerCreateInfo;
import org.soutalab.facet.core.FacetDebugFlags;
import org.soutalab.facet.core.nativecomp.NativePanoramaPlan;
import org.soutalab.facet.core.nativecomp.PanoramaNativeGate;
import org.soutalab.facet.vulkan.nativecomp.PanoramaCommandSink;

import java.nio.ByteBuffer;
import java.nio.LongBuffer;

import static org.lwjgl.vulkan.VK13.VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_2_SHADER_SAMPLED_READ_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_2_TRANSFER_READ_BIT;
import static org.lwjgl.vulkan.VK13.VK_ACCESS_2_TRANSFER_WRITE_BIT;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_CLEAR;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_LOAD_OP_LOAD;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ZERO;
import static org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD;
import static org.lwjgl.vulkan.VK10.VK_ATTACHMENT_STORE_OP_STORE;
import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_TRANSFER_DST_BIT;
import static org.lwjgl.vulkan.VK10.VK_BUFFER_USAGE_TRANSFER_SRC_BIT;
import static org.lwjgl.vulkan.VK10.VK_FORMAT_R8G8B8A8_UNORM;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_ASPECT_COLOR_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_UNDEFINED;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_TYPE_2D;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_SAMPLED_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_TRANSFER_DST_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_USAGE_TRANSFER_SRC_BIT;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_VIEW_TYPE_2D;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_VIEW_TYPE_2D_ARRAY;
import static org.lwjgl.vulkan.VK10.VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT;
import static org.lwjgl.vulkan.VK10.VK_MEMORY_PROPERTY_HOST_COHERENT_BIT;
import static org.lwjgl.vulkan.VK10.VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT;
import static org.lwjgl.vulkan.VK13.VK_PIPELINE_STAGE_2_TRANSFER_BIT;
import static org.lwjgl.vulkan.VK10.VK_QUEUE_FAMILY_IGNORED;
import static org.lwjgl.vulkan.VK10.VK_SAMPLE_COUNT_1_BIT;
import static org.lwjgl.vulkan.VK10.VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
import static org.lwjgl.vulkan.VK10.VK_SAMPLER_MIPMAP_MODE_LINEAR;
import static org.lwjgl.vulkan.VK10.VK_SHARING_MODE_EXCLUSIVE;
import static org.lwjgl.vulkan.VK10.VK_SUCCESS;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_TILING_OPTIMAL;
import static org.lwjgl.vulkan.VK10.vkBindBufferMemory;
import static org.lwjgl.vulkan.VK10.vkBindImageMemory;
import static org.lwjgl.vulkan.VK13.vkCmdBeginRendering;
import static org.lwjgl.vulkan.VK10.vkCmdCopyBufferToImage;
import static org.lwjgl.vulkan.VK10.vkCmdCopyImage;
import static org.lwjgl.vulkan.VK10.vkCmdCopyImageToBuffer;
import static org.lwjgl.vulkan.VK13.vkCmdEndRendering;
import static org.lwjgl.vulkan.VK10.vkCreateBuffer;
import static org.lwjgl.vulkan.VK10.vkCreateImage;
import static org.lwjgl.vulkan.VK10.vkCreateImageView;
import static org.lwjgl.vulkan.VK10.vkCreateSampler;
import static org.lwjgl.vulkan.VK10.vkDestroyBuffer;
import static org.lwjgl.vulkan.VK10.vkDestroyImage;
import static org.lwjgl.vulkan.VK10.vkDestroyImageView;
import static org.lwjgl.vulkan.VK10.vkDestroySampler;
import static org.lwjgl.vulkan.VK10.vkGetBufferMemoryRequirements;
import static org.lwjgl.vulkan.VK10.vkGetImageMemoryRequirements;
import static org.lwjgl.vulkan.VK10.vkMapMemory;
import static org.lwjgl.vulkan.VK10.vkUnmapMemory;
import static org.lwjgl.vulkan.VK13.vkCmdPipelineBarrier2;

/**
 * Production LWJGL Vulkan sink for the native panorama (#1609 step 3).
 *
 * <p>Owns the device objects the plan executes against:
 *
 * <ul>
 *   <li>a 6-layer 2D array texture (256x256 per face) holding the six vanilla
 *       faces, uploaded from decoded face pixels through a staging buffer
 *       inside the frame's single command buffer;</li>
 *   <li>two single-layer working images ping-ponged by the blur iterations
 *       (copy in {@code BLUR_COPY}, three-texel average in {@code BLUR_DRAW});</li>
 *   <li>three {@link FullscreenPassPipeline}s built from the panorama shaders
 *       (faces / blur / composite), all recorded into the one command buffer
 *       opened by {@link #beginFrame()} and submitted exactly once by
 *       {@link #submitFrame()} through {@link VulkanContext#beginCommands()} /
 *       {@link VulkanContext#endCommands(VkCommandBuffer)};</li>
 *   <li>a composite target image the final quad lands in. The composite step
 *       renders there with alpha pinned opaque (the #1178 seat).</li>
 * </ul>
 *
 * <p>Face pixels arrive through {@link FacePixels}: the forge wiring decodes
 * the six faces through the normal resource manager (resource packs keep
 * working) and hands over packed ARGB pixels tagged with the resource
 * generation they were decoded at; a generation change re-uploads.
 *
 * <p>Frame-reader honesty: {@link #frameReaderGuaranteed()} is true only
 * while the composite target is the sink's own presented image, whose view
 * and layout the wiring can hand to frame readers. Until the forge wiring
 * binds this sink (backend install seat), production stays on capture.
 */
public final class PanoramaVulkanSink implements PanoramaCommandSink {

    /** Decoded face pixels, supplied by the forge wiring. */
    public interface FacePixels {
        /** Packed ARGB pixels of face {@code face}, row-major, FACE_SIZE x FACE_SIZE. */
        int[] faceArgb(int face);

        /** Resource generation the pixels were decoded at. */
        long generation();
    }

    private static final int FORMAT = VK_FORMAT_R8G8B8A8_UNORM;
    private static final int SIZE = NativePanoramaPlan.FACE_SIZE;
    private static final int FACE_BYTES = SIZE * SIZE * 4;
    private static final int PUSH_BYTES = 16;
    private static final VulkanColorBlendState NO_BLEND = VulkanColorBlendState.of(
            false, 0, 0, 0, 0, 0, 0, VulkanColorBlendState.allChannels());

    /**
     * The faces pass blend: exactly the state vanilla's {@code GuiMainMenu.drawPanorama}
     * accumulates its jittered cube passes under,
     * {@code tryBlendFuncSeparate(SRC_ALPHA, ONE_MINUS_SRC_ALPHA, ONE, ZERO)} (the same
     * tuple {@code GLSMBlend.defaultBlendFunc()} restores). The faces fragment
     * shader emits alpha 1.0, so with this state the single projection draw
     * lands as a plain write, as vanilla's first jitter pass (weight 1.0)
     * does. The alpha factors
     * (ONE, ZERO) make the destination alpha the source's, as in vanilla; the blur
     * averages alpha and the composite pins it opaque, so no downstream stage reads
     * a blended alpha. {@code VulkanColorBlendState.legacy()} is not this state: its
     * dstAlpha is ONE_MINUS_SRC_ALPHA.
     */
    private static final VulkanColorBlendState FACES_BLEND = VulkanColorBlendState.of(
            true, VK_BLEND_FACTOR_SRC_ALPHA, VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA,
            VK_BLEND_FACTOR_ONE, VK_BLEND_FACTOR_ZERO,
            VK_BLEND_OP_ADD, VK_BLEND_OP_ADD, VulkanColorBlendState.allChannels());

    private final VulkanContext context;
    private final FacePixels faces;
    private final VkDevice device;

    /** Refill scratch for the composite quad's screen crop (#1822): the pair is
     * copied into the push buffer synchronously inside the composite record and
     * never retained, so one array serves every panorama frame. */
    private final float[] compositeCropScratch = new float[2];

    private long sampler;
    private long faceImage;
    private long faceMemory;
    private long faceArrayView;
    private long workImageA;
    private long workMemoryA;
    private long workViewA;
    private long workImageB;
    private long workMemoryB;
    private long workViewB;
    private long compositeImage;
    private long compositeMemory;
    private long compositeView;
    private long readbackBuffer;
    private long readbackMemory;
    private long uploadReadbackBuffer;
    private long uploadReadbackMemory;
    private boolean uploadReadbackPending;
    private long descriptorReadbackBuffer;
    private long descriptorReadbackMemory;
    private boolean descriptorReadbackPending;
    private long descriptorBoundView;
    private long descriptorBoundImage;
    private int descriptorFramesLogged;
    private long[] viewHandleTable = new long[4];
    private long[] viewImageTable = new long[4];
    private int viewTableSize;
    private FullscreenPassPipeline facePipeline;
    private FullscreenPassPipeline blurPipeline;
    private FullscreenPassPipeline compositePipeline;
    private long uploadedGeneration = Long.MIN_VALUE;

    private VkCommandBuffer cmd;
    private MemoryStack frameStack;
    private float panoramaTimer;
    private int screenWidth = 1;
    private int screenHeight = 1;
    private boolean stageReadbackThisFrame;
    private boolean copiedFacesThisFrame;
    private boolean copiedBlurThisFrame;
    private boolean copiedCompositeThisFrame;
    private int stageReadbackFramesLogged;

    public PanoramaVulkanSink(VulkanContext context, FacePixels faces) {
        this.context = context;
        this.faces = faces;
        this.device = context.device();
    }

    /** The composite target's image view, for frame readers; 0 until the first frame. */
    public long compositeView() {
        return compositeView;
    }

    /** The composite target's image; 0 until the first frame. */
    public long compositeImage() {
        return compositeImage;
    }

    @Override
    public boolean frameReaderGuaranteed() {
        // The composite lands in a sink-owned image at a known layout before
        // submit; readers can sample compositeView() after the frame's submit.
        return true;
    }

    @Override
    public void beginFrame() {
        if (cmd != null) {
            throw new IllegalStateException("panorama frame already open");
        }
        stageReadbackThisFrame = PanoramaStageReadback.shouldCapture(
                PanoramaStageReadback.isEnabled(),
                stageReadbackFramesLogged,
                PanoramaStageReadback.frameLimit());
        copiedFacesThisFrame = false;
        copiedBlurThisFrame = false;
        copiedCompositeThisFrame = false;
        frameStack = MemoryStack.stackPush();
        try {
            ensureResources(frameStack);
            cmd = context.beginCommands();
        } catch (RuntimeException | Error e) {
            stageReadbackThisFrame = false;
            frameStack.close();
            frameStack = null;
            throw e;
        }
    }

    @Override
    public void panoramaTimer(float timer) {
        this.panoramaTimer = timer;
    }

    @Override
    public void screenSize(int width, int height) {
        this.screenWidth = width;
        this.screenHeight = height;
    }

    @Override
    public void renderFaces() {
        requireCmd();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            if (uploadedGeneration != faces.generation()) {
                uploadFaces(stack);
            }
            transition(stack, workImageA, 1,
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
            // The plan's single faces draw (#1178 redesign, q-facet-v040-1682):
            // one analytic cube projection that samples whichever of the six
            // array layers the per-texel ray lands on, under vanilla's
            // timer-driven rotation (pitch = sin(timer/400)*25+20 deg,
            // yaw = -timer*0.1 deg, GuiMainMenu.drawPanorama). The fragment
            // shader emits alpha 1.0, so under FACES_BLEND the draw lands as
            // a plain write over the clear. The shader averages vanilla's 64
            // jitter passes itself, from four samples.
            // K4: capture the exact view handed to the faces descriptor set
            // this frame, so the descriptor readback below resolves and
            // copies the image that view was created from — not an assumed
            // field — in this same command buffer.
            long boundView = faceArrayView;
            {
                long set = facePipeline.descriptorSet(stack,
                        new FullscreenPassPipeline.Image[]{
                                new FullscreenPassPipeline.Image(boundView, sampler,
                                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)},
                        0L, 0L, 0);
                beginRendering(stack, workViewA, true);
                try {
                    FullscreenPassPipeline.viewport(cmd, stack, SIZE, SIZE);
                    ByteBuffer push = stack.malloc(PUSH_BYTES);
                    double pitchDeg = Math.sin(panoramaTimer / 400.0) * 25.0 + 20.0;
                    double yawDeg = -panoramaTimer * 0.1;
                    int diagFace = FacetDebugFlags.probeInt(
                            "facet.debug.panoramaFacesDiagFace", -1);
                    int diagMode = FacetDebugFlags.probeInt(
                            PanoramaStageReadback.DIAG_MODE_PROBE,
                            PanoramaStageReadback.DIAG_MODE_TEXTURE);
                    push.asFloatBuffer()
                            .put(0, (float) Math.toRadians(pitchDeg))
                            .put(1, (float) Math.toRadians(yawDeg))
                            .put(2, diagFace >= 0 ? (float) diagMode : 0.0f)
                            .put(3, (float) Math.max(diagFace, 0));
                    facePipeline.draw(cmd, stack, null, push, set);
                } finally {
                    vkCmdEndRendering(cmd);
                }
            }
            if (stageReadbackThisFrame) {
                // K4: same-frame copy of the descriptor-bound image, recorded
                // right after the faces draw that sampled it; the mean is
                // emitted after the submit fence as FACET_PANORAMA_DESCRIPTOR.
                descriptorBoundView = boundView;
                descriptorBoundImage = PanoramaStageReadback.imageForView(
                        boundView,
                        java.util.Arrays.copyOf(viewHandleTable, viewTableSize),
                        java.util.Arrays.copyOf(viewImageTable, viewTableSize));
                if (descriptorBoundImage != 0L) {
                    recordDescriptorCopy(stack, descriptorBoundImage);
                    descriptorReadbackPending = true;
                }
            }
            if (stageReadbackThisFrame) {
                recordStageCopy(stack, workImageA, PanoramaStageReadback.STAGE_FACES);
                copiedFacesThisFrame = true;
            } else {
                transition(stack, workImageA, 1,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            }
        }
    }

    @Override
    public void copyBlurInput(int iteration) {
        requireCmd();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, workImageA, 1,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
            transition(stack, workImageB, 1,
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
            org.lwjgl.vulkan.VkImageCopy.Buffer region = org.lwjgl.vulkan.VkImageCopy.calloc(1, stack);
            region.get(0).srcSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.get(0).dstSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
            region.get(0).extent().set(SIZE, SIZE, 1);
            vkCmdCopyImage(cmd, workImageA, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                    workImageB, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, region);
            transition(stack, workImageB, 1,
                    VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            transition(stack, workImageA, 1,
                    VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
        }
    }

    @Override
    public void drawBlur(int iteration) {
        requireCmd();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            long set = blurPipeline.descriptorSet(stack,
                    new FullscreenPassPipeline.Image[]{
                            new FullscreenPassPipeline.Image(workViewB, sampler,
                                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)},
                    0L, 0L, 0);
            beginRendering(stack, workViewA, false);
            try {
                FullscreenPassPipeline.viewport(cmd, stack, SIZE, SIZE);
                ByteBuffer push = stack.malloc(PUSH_BYTES);
                push.asFloatBuffer().put(0, iteration).put(1, 1.0f / SIZE).put(2, 0).put(3, 0);
                blurPipeline.draw(cmd, stack, null, push, set);
            } finally {
                vkCmdEndRendering(cmd);
            }
            if (stageReadbackThisFrame && iteration == NativePanoramaPlan.BLUR_ITERATIONS - 1) {
                recordStageCopy(stack, workImageA, PanoramaStageReadback.STAGE_BLUR);
                copiedBlurThisFrame = true;
            } else {
                transition(stack, workImageA, 1,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            }
        }
    }

    @Override
    public void composite() {
        requireCmd();
        try (MemoryStack stack = MemoryStack.stackPush()) {
            transition(stack, compositeImage, 1,
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0,
                    VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT,
                    VK_ACCESS_2_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT);
            long set = compositePipeline.descriptorSet(stack,
                    new FullscreenPassPipeline.Image[]{
                            new FullscreenPassPipeline.Image(workViewA, sampler,
                                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL)},
                    0L, 0L, 0);
            beginRendering(stack, compositeView, true);
            try {
                FullscreenPassPipeline.viewport(cmd, stack, SIZE, SIZE);
                float[] crop = NativePanoramaPlan.screenCropInto(
                        screenWidth, screenHeight, compositeCropScratch);
                ByteBuffer push = stack.malloc(PUSH_BYTES);
                push.asFloatBuffer().put(0, crop[0]).put(1, crop[1]).put(2, 0).put(3, 0);
                compositePipeline.draw(cmd, stack, null, push, set);
            } finally {
                vkCmdEndRendering(cmd);
            }
            if (stageReadbackThisFrame) {
                recordStageCopy(stack, compositeImage, PanoramaStageReadback.STAGE_COMPOSITE);
                copiedCompositeThisFrame = true;
            } else {
                transition(stack, compositeImage, 1,
                        VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                        VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            }
        }
    }

    @Override
    public void submitFrame() {
        requireCmd();
        VkCommandBuffer finished = cmd;
        cmd = null;
        boolean doReadback = stageReadbackThisFrame && readbackMemory != 0
                && copiedFacesThisFrame && copiedBlurThisFrame && copiedCompositeThisFrame;
        stageReadbackThisFrame = false;
        try {
            context.endCommands(finished);
            if (uploadReadbackPending) {
                uploadReadbackPending = false;
                emitUploadReadback(frameStack);
            }
            if (descriptorReadbackPending) {
                descriptorReadbackPending = false;
                emitDescriptorReadback(frameStack);
            }
            if (doReadback) {
                emitStageReadback(frameStack);
            }
        } finally {
            frameStack.close();
            frameStack = null;
        }
    }

    // -- resources -----------------------------------------------------------

    private void ensureResources(MemoryStack stack) {
        if (sampler == 0) {
            VkSamplerCreateInfo info = VkSamplerCreateInfo.calloc(stack).sType$Default()
                    .magFilter(org.lwjgl.vulkan.VK10.VK_FILTER_LINEAR)
                    .minFilter(org.lwjgl.vulkan.VK10.VK_FILTER_LINEAR)
                    .mipmapMode(VK_SAMPLER_MIPMAP_MODE_LINEAR)
                    .addressModeU(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeV(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .addressModeW(VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE)
                    .maxLod(0.0f);
            LongBuffer handle = stack.mallocLong(1);
            check(vkCreateSampler(device, info, null, handle), "panorama sampler");
            sampler = handle.get(0);
        }
        if (faceImage == 0) {
            long[] image = createImage(PanoramaNativeGate.FACE_COUNT,
                    VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_DST_BIT
                            | VK_IMAGE_USAGE_TRANSFER_SRC_BIT, stack);
            faceImage = image[0];
            faceMemory = image[1];
            faceArrayView = createView(faceImage, VK_IMAGE_VIEW_TYPE_2D_ARRAY,
                    PanoramaNativeGate.FACE_COUNT, stack);
        }
        if (workImageA == 0) {
            long[] a = createImage(1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                    | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, stack);
            workImageA = a[0];
            workMemoryA = a[1];
            workViewA = createView(workImageA, VK_IMAGE_VIEW_TYPE_2D, 1, stack);
            long[] b = createImage(1, VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                    | VK_IMAGE_USAGE_TRANSFER_DST_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, stack);
            workImageB = b[0];
            workMemoryB = b[1];
            workViewB = createView(workImageB, VK_IMAGE_VIEW_TYPE_2D, 1, stack);
            long[] c = createImage(1, VK_IMAGE_USAGE_SAMPLED_BIT
                    | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                    | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT, stack);
            compositeImage = c[0];
            compositeMemory = c[1];
            compositeView = createView(compositeImage, VK_IMAGE_VIEW_TYPE_2D, 1, stack);
        }
        if (stageReadbackThisFrame && readbackBuffer == 0) {
            createReadbackBuffer(stack);
        }
        if (facePipeline == null) {
            byte[] vert = SpirvShaders.loadBytes(SpirvShaders.PANORAMA_FULLSCREEN_VERTEX);
            facePipeline = new FullscreenPassPipeline(context, vert,
                    SpirvShaders.loadBytes(SpirvShaders.PANORAMA_FACES_FRAGMENT),
                    1, PUSH_BYTES, false, false, FORMAT, org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED,
                    FacetDebugFlags.probeBool("facet.debug.panoramaFacesNoBlend")
                            ? NO_BLEND : FACES_BLEND,
                    false, false, org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS,
                    VulkanCullState.NONE);
            blurPipeline = new FullscreenPassPipeline(context, vert,
                    SpirvShaders.loadBytes(SpirvShaders.PANORAMA_BLUR_FRAGMENT),
                    1, PUSH_BYTES, false, false, FORMAT, org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED,
                    NO_BLEND, false, false, org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS,
                    VulkanCullState.NONE);
            compositePipeline = new FullscreenPassPipeline(context, vert,
                    SpirvShaders.loadBytes(SpirvShaders.PANORAMA_COMPOSITE_FRAGMENT),
                    1, PUSH_BYTES, false, false, FORMAT, org.lwjgl.vulkan.VK10.VK_FORMAT_UNDEFINED,
                    NO_BLEND, false, false, org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS,
                    VulkanCullState.NONE);
        }
    }

    private long[] createImage(int layers, int usage, MemoryStack stack) {
        LongBuffer handle = stack.mallocLong(1);
        VkImageCreateInfo info = VkImageCreateInfo.calloc(stack).sType$Default()
                .imageType(VK_IMAGE_TYPE_2D).format(FORMAT).mipLevels(1).arrayLayers(layers)
                .samples(VK_SAMPLE_COUNT_1_BIT).tiling(VK_IMAGE_TILING_OPTIMAL).usage(usage)
                .sharingMode(VK_SHARING_MODE_EXCLUSIVE).initialLayout(VK_IMAGE_LAYOUT_UNDEFINED);
        info.extent().set(SIZE, SIZE, 1);
        check(vkCreateImage(device, info, null, handle), "panorama image");
        long image = handle.get(0);
        VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
        vkGetImageMemoryRequirements(device, image, requirements);
        VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                .allocationSize(requirements.size())
                .memoryTypeIndex(context.memoryTypeIndex(requirements.memoryTypeBits(),
                        VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, "panorama image"));
        check(VulkanContext.allocateMemory(device, allocate, handle, "panoramaSink"),
                "panorama image memory");
        long memory = handle.get(0);
        check(vkBindImageMemory(device, image, memory, 0), "panorama image bind");
        return new long[]{image, memory};
    }

    private long createView(long image, int viewType, int layers, MemoryStack stack) {
        LongBuffer handle = stack.mallocLong(1);
        VkImageViewCreateInfo info = VkImageViewCreateInfo.calloc(stack).sType$Default()
                .image(image).viewType(viewType).format(FORMAT);
        info.subresourceRange().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, layers);
        check(vkCreateImageView(device, info, null, handle), "panorama view");
        long view = handle.get(0);
        noteViewImage(view, image);
        return view;
    }

    /** Records which image a view was created from, for the K4 descriptor resolution. */
    private void noteViewImage(long view, long image) {
        if (viewTableSize == viewHandleTable.length) {
            viewHandleTable = java.util.Arrays.copyOf(viewHandleTable, viewHandleTable.length * 2);
            viewImageTable = java.util.Arrays.copyOf(viewImageTable, viewImageTable.length * 2);
        }
        viewHandleTable[viewTableSize] = view;
        viewImageTable[viewTableSize] = image;
        viewTableSize++;
    }

    private void uploadFaces(MemoryStack stack) {
        long staging = 0;
        long stagingMemory = 0;
        try {
            LongBuffer handle = stack.mallocLong(1);
            int total = FACE_BYTES * PanoramaNativeGate.FACE_COUNT;
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(total).usage(VK_BUFFER_USAGE_TRANSFER_SRC_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            check(vkCreateBuffer(device, bufferInfo, null, handle), "panorama staging buffer");
            staging = handle.get(0);
            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, staging, requirements);
            VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(requirements.size())
                    .memoryTypeIndex(context.memoryTypeIndex(requirements.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                            "panorama staging"));
            check(VulkanContext.allocateMemory(device, allocate, handle, "panoramaSink"),
                    "panorama staging memory");
            stagingMemory = handle.get(0);
            check(vkBindBufferMemory(device, staging, stagingMemory, 0), "panorama staging bind");
            org.lwjgl.PointerBuffer data = stack.mallocPointer(1);
            check(vkMapMemory(device, stagingMemory, 0, total, 0, data), "panorama staging map");
            ByteBuffer mapped = org.lwjgl.system.MemoryUtil.memByteBuffer(data.get(0), total);
            for (int face = 0; face < PanoramaNativeGate.FACE_COUNT; face++) {
                int[] argb = faces.faceArgb(face);
                if (argb == null || argb.length != SIZE * SIZE) {
                    throw new IllegalStateException("face " + face + " pixels missing or wrong size");
                }
                if (PanoramaStageReadback.isEnabled()) {
                    // K1: host decode mean of the exact argb handed to staging.
                    System.out.println(PanoramaStageReadback.formatDecodedLine(
                            face, faces.generation(),
                            PanoramaStageReadback.computeMeanArgb(argb)));
                }
                ByteBuffer faceBuffer = mapped.slice();
                faceBuffer.position(face * FACE_BYTES);
                for (int px : argb) {
                    faceBuffer.put((byte) (px >> 16));
                    faceBuffer.put((byte) (px >> 8));
                    faceBuffer.put((byte) px);
                    faceBuffer.put((byte) (px >>> 24));
                }
            }
            vkUnmapMemory(device, stagingMemory);
            transition(stack, faceImage, PanoramaNativeGate.FACE_COUNT,
                    VK_IMAGE_LAYOUT_UNDEFINED, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK_PIPELINE_STAGE_2_ALL_COMMANDS_BIT, 0,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT);
            VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(PanoramaNativeGate.FACE_COUNT, stack);
            for (int face = 0; face < PanoramaNativeGate.FACE_COUNT; face++) {
                regions.get(face).bufferOffset((long) face * FACE_BYTES)
                        .bufferRowLength(0).bufferImageHeight(0);
                regions.get(face).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, face, 1);
                regions.get(face).imageExtent().set(SIZE, SIZE, 1);
            }
            vkCmdCopyBufferToImage(cmd, staging, faceImage, VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, regions);
            uploadedGeneration = faces.generation();
            boolean copiedBack = PanoramaStageReadback.isEnabled();
            if (copiedBack) {
                // K2: copy faces 0/2 back from the device image in the same
                // command buffer; the mean is emitted after the submit fence.
                if (uploadReadbackBuffer == 0) {
                    createUploadReadbackBuffer(stack);
                }
                transition(stack, faceImage, PanoramaNativeGate.FACE_COUNT,
                        VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_WRITE_BIT,
                        VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
                VkBufferImageCopy.Buffer uploadRegions = VkBufferImageCopy.calloc(
                        PanoramaStageReadback.UPLOAD_READBACK_FACES.size(), stack);
                for (int slot = 0; slot < PanoramaStageReadback.UPLOAD_READBACK_FACES.size(); slot++) {
                    uploadRegions.get(slot).bufferOffset((long) slot * FACE_BYTES)
                            .bufferRowLength(0).bufferImageHeight(0);
                    uploadRegions.get(slot).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0,
                            PanoramaStageReadback.UPLOAD_READBACK_FACES.get(slot), 1);
                    uploadRegions.get(slot).imageExtent().set(SIZE, SIZE, 1);
                }
                vkCmdCopyImageToBuffer(cmd, faceImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                        uploadReadbackBuffer, uploadRegions);
                uploadReadbackPending = true;
            }
            // The faces stay readable from here until the next upload. Their old
            // layout must be named: from UNDEFINED the driver may drop what was
            // just copied, and later frames draw from this same copy.
            transition(stack, faceImage, PanoramaNativeGate.FACE_COUNT,
                    copiedBack ? VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL : VK_IMAGE_LAYOUT_TRANSFER_DST_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VK_PIPELINE_STAGE_2_TRANSFER_BIT,
                    copiedBack ? VK_ACCESS_2_TRANSFER_READ_BIT : VK_ACCESS_2_TRANSFER_WRITE_BIT,
                    VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
            // Staging is freed by the retire queue after the submit completes:
            // endCommands waits on its fence, so by the next beginFrame this is idle.
            long s = staging;
            long sm = stagingMemory;
            context.facet$retireCleanup("panorama staging", () -> {
                vkDestroyBuffer(device, s, null);
                VulkanContext.freeMemory(device, sm);
            });
            staging = 0;
            stagingMemory = 0;
        } finally {
            if (staging != 0) {
                vkDestroyBuffer(device, staging, null);
            }
            if (stagingMemory != 0) {
                VulkanContext.freeMemory(device, stagingMemory);
            }
        }
    }

    private void beginRendering(MemoryStack stack, long view, boolean clear) {
        VkRenderingAttachmentInfo.Buffer attachment = VkRenderingAttachmentInfo.calloc(1, stack);
        attachment.get(0).sType$Default().imageView(view)
                .imageLayout(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL)
                .loadOp(clear ? VK_ATTACHMENT_LOAD_OP_CLEAR : VK_ATTACHMENT_LOAD_OP_LOAD)
                .storeOp(VK_ATTACHMENT_STORE_OP_STORE);
        VkRenderingInfo rendering = VkRenderingInfo.calloc(stack).sType$Default()
                .layerCount(1).pColorAttachments(attachment);
        rendering.renderArea().offset().set(0, 0);
        rendering.renderArea().extent().set(SIZE, SIZE);
        vkCmdBeginRendering(cmd, rendering);
    }

    /** Multi-layer-capable barrier (FullscreenPassPipeline.transition pins layerCount 1). */
    private void transition(MemoryStack stack, long image, int layers, int oldLayout, int newLayout,
                            long srcStage, long srcAccess, long dstStage, long dstAccess) {
        VkImageMemoryBarrier2.Buffer barriers = VkImageMemoryBarrier2.calloc(1, stack);
        barriers.get(0).sType$Default().image(image).oldLayout(oldLayout).newLayout(newLayout)
                .srcStageMask(srcStage).srcAccessMask(srcAccess)
                .dstStageMask(dstStage).dstAccessMask(dstAccess)
                .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                .dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED);
        barriers.get(0).subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT)
                .levelCount(1).layerCount(layers);
        BackendCallCounters.noteBarrier();
        vkCmdPipelineBarrier2(cmd, org.lwjgl.vulkan.VkDependencyInfo.calloc(stack).sType$Default()
                .pImageMemoryBarriers(barriers));
    }

    private void requireCmd() {
        if (cmd == null) {
            throw new IllegalStateException("panorama sink step outside beginFrame/submitFrame");
        }
    }

    private static void check(int result, String what) {
        if (result != VK_SUCCESS) {
            throw new IllegalStateException(what + " failed with Vulkan result " + result);
        }
    }

    private void createUploadReadbackBuffer(MemoryStack stack) {
        long buffer = 0;
        long memory = 0;
        try {
            LongBuffer handle = stack.mallocLong(1);
            int total = FACE_BYTES * PanoramaStageReadback.UPLOAD_READBACK_FACES.size();
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(total).usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            check(vkCreateBuffer(device, bufferInfo, null, handle), "panorama upload readback buffer");
            buffer = handle.get(0);
            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, requirements);
            VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(requirements.size())
                    .memoryTypeIndex(context.memoryTypeIndex(requirements.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                            "panorama upload readback"));
            check(VulkanContext.allocateMemory(device, allocate, handle, "panoramaUploadReadback"),
                    "panorama upload readback memory");
            memory = handle.get(0);
            check(vkBindBufferMemory(device, buffer, memory, 0), "panorama upload readback bind");
            uploadReadbackBuffer = buffer;
            uploadReadbackMemory = memory;
            buffer = 0;
            memory = 0;
        } finally {
            if (buffer != 0) {
                vkDestroyBuffer(device, buffer, null);
            }
            if (memory != 0) {
                VulkanContext.freeMemory(device, memory);
            }
        }
    }

    /** Maps the K2 upload readback buffer after the submit fence; never throws into the frame path. */
    private void emitUploadReadback(MemoryStack stack) {
        int total = FACE_BYTES * PanoramaStageReadback.UPLOAD_READBACK_FACES.size();
        boolean mapped = false;
        try {
            org.lwjgl.PointerBuffer data = stack.mallocPointer(1);
            check(vkMapMemory(device, uploadReadbackMemory, 0, total, 0, data),
                    "panorama upload readback map");
            mapped = true;
            ByteBuffer bytes = MemoryUtil.memByteBuffer(data.get(0), total);
            for (int slot = 0; slot < PanoramaStageReadback.UPLOAD_READBACK_FACES.size(); slot++) {
                PanoramaStageReadback.MeanRgba mean = PanoramaStageReadback.computeMeanRgba(
                        bytes, slot * FACE_BYTES, SIZE * SIZE);
                System.out.println(PanoramaStageReadback.formatUploadLine(
                        PanoramaStageReadback.UPLOAD_READBACK_FACES.get(slot),
                        uploadedGeneration, mean));
            }
        } catch (Throwable failure) {
            System.out.println("[Facet] FACET_PANORAMA_UPLOAD failed: " + failure);
        } finally {
            if (mapped) {
                vkUnmapMemory(device, uploadReadbackMemory);
            }
        }
    }

    /**
     * K4: records a copy of the descriptor-bound image's K2-comparison layers
     * into {@link #descriptorReadbackBuffer}, bracketing the copy with the
     * transitions that return the image to SHADER_READ_ONLY so downstream
     * consumers see the exact same layout as when readback is off.
     */
    private void recordDescriptorCopy(MemoryStack stack, long boundImage) {
        if (descriptorReadbackBuffer == 0) {
            createDescriptorReadbackBuffer(stack);
        }
        transition(stack, boundImage, PanoramaNativeGate.FACE_COUNT,
                VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT,
                VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        VkBufferImageCopy.Buffer regions = VkBufferImageCopy.calloc(
                PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.size(), stack);
        for (int slot = 0; slot < PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.size(); slot++) {
            regions.get(slot).bufferOffset((long) slot * FACE_BYTES)
                    .bufferRowLength(0).bufferImageHeight(0);
            regions.get(slot).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0,
                    PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.get(slot), 1);
            regions.get(slot).imageExtent().set(SIZE, SIZE, 1);
        }
        vkCmdCopyImageToBuffer(cmd, boundImage, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                descriptorReadbackBuffer, regions);
        transition(stack, boundImage, PanoramaNativeGate.FACE_COUNT,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
    }

    private void createDescriptorReadbackBuffer(MemoryStack stack) {
        long buffer = 0;
        long memory = 0;
        try {
            LongBuffer handle = stack.mallocLong(1);
            int total = FACE_BYTES * PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.size();
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(total).usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            check(vkCreateBuffer(device, bufferInfo, null, handle), "panorama descriptor readback buffer");
            buffer = handle.get(0);
            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, requirements);
            VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(requirements.size())
                    .memoryTypeIndex(context.memoryTypeIndex(requirements.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                            "panorama descriptor readback"));
            check(VulkanContext.allocateMemory(device, allocate, handle, "panoramaDescriptorReadback"),
                    "panorama descriptor readback memory");
            memory = handle.get(0);
            check(vkBindBufferMemory(device, buffer, memory, 0), "panorama descriptor readback bind");
            descriptorReadbackBuffer = buffer;
            descriptorReadbackMemory = memory;
            buffer = 0;
            memory = 0;
        } finally {
            if (buffer != 0) {
                vkDestroyBuffer(device, buffer, null);
            }
            if (memory != 0) {
                VulkanContext.freeMemory(device, memory);
            }
        }
    }

    /** Maps the K4 descriptor readback buffer after the submit fence; never throws into the frame path. */
    private void emitDescriptorReadback(MemoryStack stack) {
        int total = FACE_BYTES * PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.size();
        boolean mapped = false;
        try {
            org.lwjgl.PointerBuffer data = stack.mallocPointer(1);
            check(vkMapMemory(device, descriptorReadbackMemory, 0, total, 0, data),
                    "panorama descriptor readback map");
            mapped = true;
            ByteBuffer bytes = MemoryUtil.memByteBuffer(data.get(0), total);
            int frame = ++descriptorFramesLogged;
            boolean matchesUpload = PanoramaStageReadback.descriptorMatchesUpload(
                    descriptorBoundImage, faceImage);
            for (int slot = 0; slot < PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.size(); slot++) {
                PanoramaStageReadback.MeanRgba mean = PanoramaStageReadback.computeMeanRgba(
                        bytes, slot * FACE_BYTES, SIZE * SIZE);
                System.out.println(PanoramaStageReadback.formatDescriptorLine(
                        frame, uploadedGeneration,
                        PanoramaStageReadback.DESCRIPTOR_READBACK_FACES.get(slot),
                        descriptorBoundView, descriptorBoundImage, matchesUpload, mean));
            }
        } catch (Throwable failure) {
            System.out.println("[Facet] FACET_PANORAMA_DESCRIPTOR failed: " + failure);
        } finally {
            if (mapped) {
                vkUnmapMemory(device, descriptorReadbackMemory);
            }
        }
    }

    private void createReadbackBuffer(MemoryStack stack) {
        long buffer = 0;
        long memory = 0;
        try {
            LongBuffer handle = stack.mallocLong(1);
            int total = FACE_BYTES * PanoramaStageReadback.STAGE_COUNT;
            VkBufferCreateInfo bufferInfo = VkBufferCreateInfo.calloc(stack).sType$Default()
                    .size(total).usage(VK_BUFFER_USAGE_TRANSFER_DST_BIT)
                    .sharingMode(VK_SHARING_MODE_EXCLUSIVE);
            check(vkCreateBuffer(device, bufferInfo, null, handle), "panorama stage readback buffer");
            buffer = handle.get(0);
            VkMemoryRequirements requirements = VkMemoryRequirements.calloc(stack);
            vkGetBufferMemoryRequirements(device, buffer, requirements);
            VkMemoryAllocateInfo allocate = VkMemoryAllocateInfo.calloc(stack).sType$Default()
                    .allocationSize(requirements.size())
                    .memoryTypeIndex(context.memoryTypeIndex(requirements.memoryTypeBits(),
                            VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT,
                            "panorama stage readback"));
            check(VulkanContext.allocateMemory(device, allocate, handle, "panoramaStageReadback"),
                    "panorama stage readback memory");
            memory = handle.get(0);
            check(vkBindBufferMemory(device, buffer, memory, 0), "panorama stage readback bind");
            readbackBuffer = buffer;
            readbackMemory = memory;
            buffer = 0;
            memory = 0;
        } finally {
            if (buffer != 0) {
                vkDestroyBuffer(device, buffer, null);
            }
            if (memory != 0) {
                VulkanContext.freeMemory(device, memory);
            }
        }
    }

    /**
     * Records a layout transition to TRANSFER_SRC, a copy of the 256x256 stage image
     * into its slot in {@link #readbackBuffer}, and the transition to SHADER_READ_ONLY
     * so downstream consumers see the exact same image layout as when readback is off.
     */
    private void recordStageCopy(MemoryStack stack, long image, int stageIndex) {
        transition(stack, image, 1,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL,
                VK_PIPELINE_STAGE_2_COLOR_ATTACHMENT_OUTPUT_BIT, VK_ACCESS_2_COLOR_ATTACHMENT_WRITE_BIT,
                VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT);
        VkBufferImageCopy.Buffer region = VkBufferImageCopy.calloc(1, stack);
        region.get(0).bufferOffset((long) stageIndex * FACE_BYTES)
                .bufferRowLength(0).bufferImageHeight(0);
        region.get(0).imageSubresource().set(VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1);
        region.get(0).imageExtent().set(SIZE, SIZE, 1);
        vkCmdCopyImageToBuffer(cmd, image, VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, readbackBuffer, region);
        transition(stack, image, 1,
                VK_IMAGE_LAYOUT_TRANSFER_SRC_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VK_PIPELINE_STAGE_2_TRANSFER_BIT, VK_ACCESS_2_TRANSFER_READ_BIT,
                VK_PIPELINE_STAGE_2_FRAGMENT_SHADER_BIT, VK_ACCESS_2_SHADER_SAMPLED_READ_BIT);
    }

    /**
     * Maps {@link #readbackMemory} after {@link VulkanContext#endCommands(VkCommandBuffer)}
     * has waited on the submit fence, computes mean RGBA for all three stages, and prints
     * one {@code FACET_PANORAMA_STAGE} line per stage. Never throws into the frame path.
     */
    private void emitStageReadback(MemoryStack stack) {
        int total = FACE_BYTES * PanoramaStageReadback.STAGE_COUNT;
        int pixels = SIZE * SIZE;
        boolean mapped = false;
        try {
            org.lwjgl.PointerBuffer data = stack.mallocPointer(1);
            check(vkMapMemory(device, readbackMemory, 0, total, 0, data), "panorama stage readback map");
            mapped = true;
            ByteBuffer bytes = MemoryUtil.memByteBuffer(data.get(0), total);
            int frame = ++stageReadbackFramesLogged;
            for (int stage = 0; stage < PanoramaStageReadback.STAGE_COUNT; stage++) {
                PanoramaStageReadback.MeanRgba mean = PanoramaStageReadback.computeMeanRgba(
                        bytes, stage * FACE_BYTES, pixels);
                System.out.println(PanoramaStageReadback.formatLine(
                        frame, uploadedGeneration, PanoramaStageReadback.STAGE_NAMES.get(stage),
                        SIZE, SIZE, mean));
            }
        } catch (Throwable failure) {
            System.out.println("[Facet] FACET_PANORAMA_STAGE failed: " + failure);
        } finally {
            if (mapped) {
                vkUnmapMemory(device, readbackMemory);
            }
        }
    }

    /** Destroys device objects; call only when the device is idle. */
    public void close() {
        if (descriptorReadbackBuffer != 0) {
            vkDestroyBuffer(device, descriptorReadbackBuffer, null);
            descriptorReadbackBuffer = 0;
        }
        if (descriptorReadbackMemory != 0) {
            VulkanContext.freeMemory(device, descriptorReadbackMemory);
            descriptorReadbackMemory = 0;
        }
        if (uploadReadbackBuffer != 0) {
            vkDestroyBuffer(device, uploadReadbackBuffer, null);
            uploadReadbackBuffer = 0;
        }
        if (uploadReadbackMemory != 0) {
            VulkanContext.freeMemory(device, uploadReadbackMemory);
            uploadReadbackMemory = 0;
        }
        if (readbackBuffer != 0) {
            vkDestroyBuffer(device, readbackBuffer, null);
            readbackBuffer = 0;
        }
        if (readbackMemory != 0) {
            VulkanContext.freeMemory(device, readbackMemory);
            readbackMemory = 0;
        }
        if (facePipeline != null) {
            facePipeline.delete();
            blurPipeline.delete();
            compositePipeline.delete();
            facePipeline = null;
        }
        if (sampler != 0) {
            vkDestroySampler(device, sampler, null);
            sampler = 0;
        }
        if (faceArrayView != 0) {
            vkDestroyImageView(device, faceArrayView, null);
            faceArrayView = 0;
        }
        if (workViewA != 0) {
            vkDestroyImageView(device, workViewA, null);
            workViewA = 0;
        }
        if (workViewB != 0) {
            vkDestroyImageView(device, workViewB, null);
            workViewB = 0;
        }
        if (compositeView != 0) {
            vkDestroyImageView(device, compositeView, null);
            compositeView = 0;
        }
        if (faceImage != 0) {
            vkDestroyImage(device, faceImage, null);
            VulkanContext.freeMemory(device, faceMemory);
            faceImage = 0;
        }
        if (workImageA != 0) {
            vkDestroyImage(device, workImageA, null);
            VulkanContext.freeMemory(device, workMemoryA);
            workImageA = 0;
        }
        if (workImageB != 0) {
            vkDestroyImage(device, workImageB, null);
            VulkanContext.freeMemory(device, workMemoryB);
            workImageB = 0;
        }
        if (compositeImage != 0) {
            vkDestroyImage(device, compositeImage, null);
            VulkanContext.freeMemory(device, compositeMemory);
            compositeImage = 0;
        }
    }
}
