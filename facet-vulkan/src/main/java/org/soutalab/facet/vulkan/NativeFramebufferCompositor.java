package org.soutalab.facet.vulkan;

import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA;
import static org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD;

/**
 * Vanilla framebuffer composition as a native operation. The source is an owned image alias, not a GL texture copy.
 * The quad is retained in clip space, with its own material, projection, fog/depth/cull policy and viewport; no
 * Tessellator, texture matrix or inherited world shader state participates. Accepted generations are leased until
 * their submission completes, just like retained model geometry.
 */
final class NativeFramebufferCompositor {
    private static final float[] IDENTITY = {1,0,0,0, 0,1,0,0, 0,0,1,0, 0,0,0,1};
    private final Lane2ImmediateRecorder b;
    private LeasedResource<VulkanDynamicMesh> quad;
    private float uMax, vMax;
    private long queued, selfCopiesSkipped;
    /** Refused composites (drawpath audit DP-34): throw seats and blend refusals, counted so the verify line can gate on them. */
    private long compositeRefusals;

    /** Rebuilt per composite; the group copies or shares the state, so the scratch itself is never retained. */
    private int[] stateScratch = new int[16];
    /** Groups hold their viewport read-only, so composites of one size share a single array. */
    private int[] viewportCache;
    private int viewportCacheWidth = -1;
    private int viewportCacheHeight = -1;
    /** The same for the scissor box, which changes far less often than once per composite. */
    private int[] scissorCache;
    private int scissorCacheX;
    private int scissorCacheY;
    private int scissorCacheWidth = -1;
    private int scissorCacheHeight = -1;

    NativeFramebufferCompositor(Lane2ImmediateRecorder backend) { this.b = backend; }

    void submit(long sourceIdentity, boolean sourceIsMain, int texture, int sourceWidth, int sourceHeight,
            int textureWidth, int textureHeight, int width, int height, boolean opaque) {
        if (width <= 0 || height <= 0) return;
        if (sourceIsMain && (b.targetRegistry.currentIsMain() || b.targetRegistry.currentIdentity() == 0L)) {
            // The SDL/Vulkan present path already owns delivery of the main image. Copying it onto itself is feedback.
            this.selfCopiesSkipped++;
            return;
        }
        if (texture <= 0 || textureWidth <= 0 || textureHeight <= 0) {
            // A refusal like the material one below, not a silent throw (DP-34): counted and printed
            // under the same event name before the exception propagates as before.
            this.compositeRefusals++;
            System.out.println("[Facet] FACET_COMPOSITE_REFUSED texture=" + texture
                    + " sourceIdentity=0x" + Long.toHexString(sourceIdentity) + " sourceIsMain=" + sourceIsMain
                    + " reason=no native source extent/name");
            throw new IllegalArgumentException("framebuffer composite has no native source extent/name");
        }
        if (!opaque && !sourceIsMain && sourceIdentity != 0L) {
            GllessFrameTarget offTarget = b.offTargetTarget();
            if (offTarget != null && offTarget.isChainPairClearedTransparentBlack(sourceIdentity)) {
                int[] checkState = b.facet$captureState();
                if (checkState == null) {
                    facet$refuseUnsupportedBlendState(texture, sourceIdentity, sourceIsMain);
                    return;
                }
                // For a (0,0,0,0) source blended with ADD and (SRC_ALPHA|ONE, ONE_MINUS_SRC_ALPHA|ONE)
                // and RGB-only writeMask (state[11]=7), output == dst identically.
                if (checkState[0] != 0
                        && checkState[12] == VK_BLEND_OP_ADD
                        && (checkState[1] == VK_BLEND_FACTOR_SRC_ALPHA || checkState[1] == VK_BLEND_FACTOR_ONE)
                        && (checkState[2] == VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA || checkState[2] == VK_BLEND_FACTOR_ONE)) {
                    this.selfCopiesSkipped++;
                    return;
                }
            }
        }
        b.closeCurrentImmediateGroup();
        // Registering the source is not a framebuffer bind: the destination must remain the current render target.
        b.publishedTextures.bindColorTexture(sourceIdentity, texture, textureWidth, textureHeight);
        float u = (float) sourceWidth / textureWidth;
        float v = (float) sourceHeight / textureHeight;
        if (this.quad == null || this.uMax != u || this.vMax != v) {
            VulkanDynamicMesh mesh = new VulkanDynamicMesh(b.context);
            try {
                mesh.begin(VulkanDynamicMesh.Layout.positionTexColor());
                vertex(mesh, -1, -1, 0, 0);
                vertex(mesh, 1, -1, u, 0);
                vertex(mesh, 1, 1, u, v);
                vertex(mesh, -1, 1, 0, v);
                for (int index : new int[] {0,1,2,0,2,3}) mesh.index(index);
            } catch (RuntimeException | Error error) {
                mesh.delete();
                throw error;
            }
            if (this.quad != null) this.quad.close();
            this.quad = new LeasedResource<>(mesh, VulkanDynamicMesh::delete);
            this.uMax = u;
            this.vMax = v;
        }
        int[] state = facet$compositeState(opaque, texture, sourceIdentity, sourceIsMain);
        if (state == null) return;
        long key = b.facet$stateKey(VulkanImmediateFormats.POSITION_TEX_COLOR, state);
        PreparedImmediate material = b.prepareImmediate(VulkanImmediateFormats.POSITION_TEX_COLOR, texture, key, state);
        if (material == null) {
            this.compositeRefusals++;
            System.out.println("[Facet] FACET_COMPOSITE_REFUSED texture=" + texture
                    + " sourceIdentity=0x" + Long.toHexString(sourceIdentity) + " sourceIsMain=" + sourceIsMain
                    + " prepareFailure=[" + b.lastPrepareFailure + "]");
            throw new IllegalStateException("framebuffer has no initialized native material: " + texture);
        }
        ImmediateGroup group = ImmediateGroup.obtain(null, IDENTITY, IDENTITY,
                VulkanImmediateFormats.POSITION_TEX_COLOR, texture, key, state, b.targetRegistry.currentIdentity());
        LeasedResource.Lease<VulkanDynamicMesh> lease = this.quad.acquire();
        group.mesh = lease.value();
        group.geometryLease = lease;
        group.prepared = material;
        group.textureImage = b.owner.facet$registry().get(texture);
        group.textureMutations = b.textureRegistry.mutations();
        if (this.viewportCache == null || this.viewportCacheWidth != width || this.viewportCacheHeight != height) {
            this.viewportCache = new int[] {0, 0, width, height};
            this.viewportCacheWidth = width;
            this.viewportCacheHeight = height;
        }
        group.viewportValues = this.viewportCache;
        group.scissorEnabled = b.rasterState.scissorTest();
        if (b.rasterState.scissorCalled()) {
            int sx = b.rasterState.scissorX(), sy = b.rasterState.scissorY();
            int sw = b.rasterState.scissorWidth(), sh = b.rasterState.scissorHeight();
            if (this.scissorCache == null || this.scissorCacheX != sx || this.scissorCacheY != sy
                    || this.scissorCacheWidth != sw || this.scissorCacheHeight != sh) {
                this.scissorCache = new int[] {sx, sy, sw, sh};
                this.scissorCacheX = sx;
                this.scissorCacheY = sy;
                this.scissorCacheWidth = sw;
                this.scissorCacheHeight = sh;
            }
            group.scissorBox = this.scissorCache;
        } else {
            group.scissorBox = null;
        }
        group.stamp = GroupStamp.obtain(b.frame.frameId, (int) b.targetRegistry.generation(), true, b.worldEpoch);
        group.batches = 1;
        // Queued with the stamp: the queue gained a group for this target, and countGroupsForTarget's cached answer
        // must not keep saying 0 (item 342 item A - the stale 0 kept this composite undrawn until the boundary drop).
        b.facet$queueImmediateGroup(group);
        b.pendingImmediateIndices += 6;
        b.immediateStatistics.noteImmediateGroupsClosed();
        this.queued++;
    }

    /**
     * Captures the live state into the composite's scratch and applies the composite's fixed overrides.
     * <p>
     * An opaque composite writes with blending disabled (the overrides below set it, whatever GL holds), so it
     * captures the state with the live blend enable masked off: GL ignores blend factors and equations while
     * blending is off, and an unsupported live factor or equation must not refuse a composite that never reads
     * them. A non-opaque composite keeps the live blend state and refuses when that state has no honest mapping,
     * rather than substituting a factor.
     *
     * @return the composite state, or {@code null} after counting and printing a non-opaque refusal
     */
    int[] facet$compositeState(boolean opaque, int texture, long sourceIdentity, boolean sourceIsMain) {
        int[] liveState = opaque
                ? b.facet$captureStateWithBlendDisabled()
                : b.facet$captureState();
        if (liveState == null) {
            facet$refuseUnsupportedBlendState(texture, sourceIdentity, sourceIsMain);
            return null;
        }
        if (this.stateScratch.length != liveState.length) {
            this.stateScratch = new int[liveState.length];
        }
        System.arraycopy(liveState, 0, this.stateScratch, 0, liveState.length);
        int[] state = this.stateScratch;
        state[3] = 0; // depth test
        state[4] = 0; // depth write
        state[5] = 0; // a full-surface operation has no face-culling dependency
        if (state.length > 16) {
            state[16] = 0; // nor a polygon-mode one: the composite quad always fills
        }
        if (state.length > 17) {
            state[17] = VulkanLogicOpState.DISABLED; // nor a logic-op one (#1822): the composite copies
        }
        state[6] = 0; // alpha reference
        state[8] = 0; // lighting
        state[11] = 7; // vanilla framebufferRenderExt writes RGB, retaining destination alpha
        state[14] = 0; // alpha test disabled; sampled alpha controls blend only
        if (opaque) {
            state[0] = 0;
            state[1] = state[2] = state[9] = state[10] = 0;
            state[12] = state[13] = VK_BLEND_OP_ADD;
        }
        return state;
    }

    private static void vertex(VulkanDynamicMesh mesh, float x, float y, float u, float v) {
        mesh.nextVertex(); mesh.putPosition(x, y, 0); mesh.putUv(u, v); mesh.putColor(255,255,255,255);
    }

    /** The caller has completed GPU work; groups still own their independent leases until discarded/completed. */
    void release() {
        if (this.quad != null) { this.quad.close(); this.quad = null; }
    }
    private void facet$refuseUnsupportedBlendState(int texture, long sourceIdentity, boolean sourceIsMain) {
        this.compositeRefusals++;
        System.out.println("[Facet] FACET_COMPOSITE_REFUSED texture=" + texture
                + " sourceIdentity=0x" + Long.toHexString(sourceIdentity) + " sourceIsMain=" + sourceIsMain
                + " reason=unsupported blend state (" + b.facet$stateRefusalReason() + ")");
    }

    String describe() { return "nativeFramebufferComposites=" + this.queued + " nativeSelfCopiesSkipped=" + this.selfCopiesSkipped + " nativeCompositeRefusals=" + this.compositeRefusals; }
}
