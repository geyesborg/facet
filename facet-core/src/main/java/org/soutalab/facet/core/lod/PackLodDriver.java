package org.soutalab.facet.core.lod;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;

/**
 * The pack executor's narrow contract into Lane 4 (DESIGN-LANE4 §1.2, §3.2, D-L4-5).
 * <p>
 * Lane 4 never participates in the P2 shadow pass and never writes to the pack's
 * {@code depthtex0/1/2}. In Tier 1 (default), {@code PackFrameExecutor} invokes
 * {@link #recordPackComposePass} immediately after the deferred passes complete and before
 * translucent gbuffers / composite0, compositing Lane 4 onto {@code colortex0} only where
 * {@code depthtex1 == 1.0} using its own {@code lodDepth} attachment on
 * {@code TransientAttachmentSlab}.
 */
public interface PackLodDriver {

    /** Whether Lane 4 is enabled and has at least one resident tile ready to draw. */
    boolean isLodActive();

    /** Prepares Lane 4 culling and per-frame state for the main camera view. */
    void prepareMainView(CameraPose cam, FrustumPlanes frustum, int renderDistanceChunks, long frameId);

    /**
     * Records the Tier 1 post-deferred LOD compose pass into {@code colortex0} using
     * {@code depthtex1} as the near-opaque occlusion mask and Lane 4's dedicated transient
     * {@code lodDepth} attachment for self-occlusion.
     */
    void recordPackComposePass(
            VulkanCommandStream cmd,
            int frameSlot,
            ActiveRenderTargets targets,
            long colorTargetView,
            int colorTargetFormat,
            long depthtex1View,
            long depthtex1Sampler,
            int width,
            int height,
            float[] modelView,
            float[] projection,
            float sunDirX,
            float sunDirY,
            float sunDirZ,
            float fogR,
            float fogG,
            float fogB,
            float fogStart,
            float fogEnd);

    /** One-line diagnostics summary for F3 and frame telemetry. */
    String diagnosticsSummary();
}
