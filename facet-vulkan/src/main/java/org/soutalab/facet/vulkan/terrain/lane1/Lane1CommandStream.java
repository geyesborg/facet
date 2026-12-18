package org.soutalab.facet.vulkan.terrain.lane1;

import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.VulkanCommandStream;
import org.soutalab.facet.core.shader.TerrainStageProgram;
import org.soutalab.facet.vulkan.VulkanContext;
import org.soutalab.facet.vulkan.hal.VulkanDynamicRendering;

import java.util.function.Consumer;

/**
 * The {@link VulkanCommandStream} the frame executor hands the terrain lane (design section 2.3):
 * dynamic rendering brackets from the HAL, and pipeline binding delegated to the executor's
 * pipeline cache (keyed by the {@link TerrainStageProgram} itself - the HAL builds pipelines from
 * programs and decides nothing else). Clear values are the executor's, passed at construction.
 */
public final class Lane1CommandStream implements VulkanCommandStream {

    private VkCommandBuffer commandBuffer;
    private Consumer<TerrainStageProgram> pipelineBinder;
    private float[][] clearColors;
    private float clearDepth;
    private int clearStencil;
    private long frameId;
    private int frameSlot;
    private int coarseShadingRateLevel = 1;

    public void setCoarseShadingRateLevel(int level) {
        this.coarseShadingRateLevel = level;
    }

    public int coarseShadingRateLevel() {
        return this.coarseShadingRateLevel;
    }

    public void setCoarseShadingRateAllowed(boolean allowed) {
        this.coarseShadingRateLevel = allowed ? 1 : 0;
    }

    public boolean isCoarseShadingRateAllowed() {
        return this.coarseShadingRateLevel > 0;
    }

    public Lane1CommandStream(VulkanContext context, long nativeCommandBuffer,
                              Consumer<TerrainStageProgram> pipelineBinder,
                              float[][] clearColors, float clearDepth, int clearStencil,
                              long frameId, int frameSlot) {
        this(new VkCommandBuffer(nativeCommandBuffer, context.device()), pipelineBinder,
                clearColors, clearDepth, clearStencil, frameId, frameSlot);
    }

    public Lane1CommandStream(VkCommandBuffer commandBuffer, Consumer<TerrainStageProgram> pipelineBinder,
                              float[][] clearColors, float clearDepth, int clearStencil,
                              long frameId, int frameSlot) {
        reset(commandBuffer, pipelineBinder, clearColors, clearDepth, clearStencil,
                frameId, frameSlot);
    }

    /**
     * Re-arms this stream for a new stage (#1822 next31, census rank 17). The
     * executor owns one stream and resets it per stage instead of allocating
     * one per stage: a stream is consumed synchronously inside its stage's
     * recording (begin/end rendering and the driver draw callbacks) and no
     * consumer retains it past the stage, so the next stage may safely reuse
     * the same object. The coarse shading rate level returns to the
     * constructor default (1): the G-buffer depth prepass lowers it mid-stage
     * and that must not leak into the next stage.
     */
    public void reset(VkCommandBuffer commandBuffer, Consumer<TerrainStageProgram> pipelineBinder,
                      float[][] clearColors, float clearDepth, int clearStencil,
                      long frameId, int frameSlot) {
        this.commandBuffer = commandBuffer;
        this.pipelineBinder = pipelineBinder;
        this.clearColors = clearColors;
        this.clearDepth = clearDepth;
        this.clearStencil = clearStencil;
        this.frameId = frameId;
        this.frameSlot = frameSlot;
        this.coarseShadingRateLevel = 1;
    }

    @Override
    public long nativeCommandBuffer() {
        return commandBuffer.address();
    }

    /** The LWJGL command buffer view, for the draw sink's indirect calls. */
    public VkCommandBuffer commandBuffer() {
        return commandBuffer;
    }

    @Override
    public void beginRendering(ActiveRenderTargets targets) {
        // Issue #1879 (09592 first cycle): when this pass is the first rendering into the
        // borrowed present image, the borrow acquire must be recorded at the head of this
        // very command buffer, before the begin below declares the attachment layout.
        // #1494 K2: declares/begins recorded through this seat are the Lane 1 seat's.
        int previousSeat = org.soutalab.facet.vulkan.Discrim1494PresentProbe.pushDeclareSeatHint(
                org.soutalab.facet.vulkan.Discrim1494PresentProbe.SEAT_LANE1);
        try {
            if (!targets.colorAttachments().isEmpty()) {
                org.soutalab.facet.vulkan.FrameCoordinator.recordBorrowAcquireAtBeginRenderingAny(
                        commandBuffer, targets.colorAttachments().get(0).imageViewHandle());
            }
            try (MemoryStack stack = MemoryStack.stackPush()) {
                VulkanDynamicRendering.beginRendering(commandBuffer, stack, targets,
                        clearColors, clearDepth, clearStencil);
            }
        } finally {
            org.soutalab.facet.vulkan.Discrim1494PresentProbe.popDeclareSeatHint(previousSeat);
        }
    }

    @Override
    public void endRendering() {
        VulkanDynamicRendering.endRendering(commandBuffer);
    }

    @Override
    public void bindTerrainProgram(TerrainStageProgram program) {
        pipelineBinder.accept(program);
    }

    /** The seat's frame slot, presented by the frame owner through the executor (raw value). */
    @Override
    public int frameSlot() {
        return frameSlot;
    }

    /** The seat's frame id, presented by the frame owner through the executor. */
    @Override
    public long frameId() {
        return frameId;
    }
}
