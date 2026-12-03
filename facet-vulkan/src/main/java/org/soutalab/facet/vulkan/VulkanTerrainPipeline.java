package org.soutalab.facet.vulkan;

/** Attachment layouts shared by dynamic rendering and the frame target's explicit barriers. */
public final class VulkanTerrainPipeline {
    public static final int COLOR_ATTACHMENT_LAYOUT = GllessFrameTarget.COLOR_RENDER_LAYOUT;
    public static final int DEPTH_ATTACHMENT_LAYOUT = GllessFrameTarget.DEPTH_RENDER_LAYOUT;

    private VulkanTerrainPipeline() {
    }
}
