package org.soutalab.facet.core.shader;

import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.BlockEntitySink;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.frame.VulkanCommandStream;

/**
 * Interface 1, the terrain lane's side (design V040-FINAL-PLAN section 2.3): the five operations
 * the pack executor drives terrain with. This replaces the twelve {@code WorldRendererCompat}
 * callbacks, which assumed a CPU chunk-graph search; here culling is a per-frame GPU operation
 * against the resident slab, so the surface is prepare-two-views, record-a-pass, gather the shadow
 * block entities, report.
 * <p>
 * Call order within a frame is the frame executor's fixed template: {@link #prepareMainView},
 * then {@link #prepareShadowView} when the pack has a shadow pass, then one
 * {@link #recordTerrainPass} per {@link TerrainPassKind} the stage draws, with
 * {@link #gatherShadowBlockEntities} feeding the non-terrain lane's shadow rendering.
 */
public interface PackTerrainDriver {

    /** Makes the main view the culling input for this frame. The pose supplies the frustum origin. */
    void prepareMainView(CameraPose cam, FrustumPlanes frustum, long frameId);

    /**
     * Supplies the main view's Vulkan clip-space view-projection matrix (column-major 16 floats)
     * so Everything Culling (shared Hi-Z occlusion for Lane 1 & Lane 2) can run inside shader
     * packs using {@code depthtex0}.
     */
    default void prepareMainViewProj(float[] viewProj16) {
    }

    /**
     * Builds the shared Hi-Z depth pyramid from the pack's finalized {@code depthtex0} image
     * for the next frame's Everything Culling dispatch.
     */
    default boolean recordPackHiZBuild(long commandBufferHandle, long depthImage,
                                       int width, int height, int depthFormat,
                                       int depthLayout, int frameSlot) {
        return false;
    }

    /** Makes the shadow view the culling input for the shadow stage. The pose supplies the frustum origin. */
    void prepareShadowView(CameraPose shadowCam, FrustumPlanes shadowFrustum, float shadowDistance, long frameId);

    /**
     * Installs the shadow stage's terrain distance gate for this frame (issue #442):
     * the pack's {@code shadowDistanceRenderMul} resolved against the frame's base
     * shadow distance by the executor. Shadow sections whose centre lies beyond
     * {@code maxDistance} from the shadow view's origin are culled from the shadow
     * passes; a negative value disables the gate (the undeclared state - no distance
     * culling at all). The executor calls this once per frame, after {@link
     * #prepareShadowView}; drivers that record no CPU visible set leave the default
     * no-op.
     */
    default void prepareShadowDistanceGate(float maxDistance) {
    }

    /**
     * Installs the pack's shadow-pass culling for this frame (the plan's
     * {@link ShadowCulling}: the single safe-zone radius the pack's
     * {@code shadow.culling} grammar folds into). The executor calls this once per
     * frame ahead of the shadow stage, alongside {@link #prepareShadowView}. Drivers whose
     * culling seat does not consume the directives leave the default no-op.
     */
    default void prepareShadowCulling(ShadowCulling culling) {
    }

    /** Records one terrain pass: binds the program and draws the culled sections for {@code kind}. */
    void recordTerrainPass(VulkanCommandStream cmd, TerrainPassKind kind,
                           TerrainStageProgram program, ActiveRenderTargets targets);

    /**
     * Records one terrain pass's draws inside a rendering scope the caller
     * already opened on the same stream (P0-3): the same emission
     * {@link #recordTerrainPass} records, without the per-pass
     * begin/end bracket, so a stage's kinds share one scope. The caller
     * owns the bracket and the targets it declares.
     */
    void recordTerrainDrawsInScope(VulkanCommandStream cmd, TerrainPassKind kind,
                                   TerrainStageProgram program);

    /**
     * Whether the shadow view has at least one visible translucent terrain section
     * ({@link TerrainPassKind#SHADOW_TRANSLUCENT}) to draw this frame (PR-A).
     * Defaults to {@code true} so drivers without an upfront visibility check keep
     * the full shadow snapshot path.
     */
    default boolean hasShadowTranslucentSections() {
        return true;
    }

    /**
     * The terrain lane's fetch buffers for one frame slot, for the pack executor to write
     * into the terrain programs' descriptor sets (Method A, diagnosis T0-2): pack terrain
     * vertex shaders pull their vertices from the same resident slabs the lane's own
     * programs read, so the executor needs the lane's buffer handles per frame. The slot
     * is the frame owner's seat slot (the same slot the command stream presents). Drivers
     * that cannot supply the buffers return {@code null}; the executor then leaves the
     * fetch bindings unwritten and the terrain programs cannot draw.
     */
    default TerrainFetchBuffers terrainFetchBuffers(int frameSlot) {
        return null;
    }

    /**
     * Supplies the descriptor snapshot {@link #terrainFetchBuffers(int)} exposes for one
     * frame slot with the current residency. The pack executor calls this once per frame,
     * after {@link #prepareMainView} and before any terrain pass records: the normal
     * path's own supply runs inside frame preparation the pack path never reaches, so
     * without this call the snapshot stays unpopulated and the vertex pull decodes every
     * section at the world origin. Drivers whose snapshots need no supply leave the
     * default no-op.
     */
    default void supplyFrameDescriptors(int frameSlot) {
    }

    /**
     * Dispatches main-view GPU frustum culling into the slot's dual indirect draw buffers
     * outside any rendering scope (P1-1 / R-369). Drivers without GPU culling leave no-op.
     */
    default void recordMainCullDispatch(long nativeCommandBuffer, int frameSlot) {
    }

    /**
     * Dispatches shadow-view GPU frustum culling into the slot's shadow dual indirect draw
     * buffers outside any rendering scope (P1-1 / R-369 / §1 S5-A). Drivers without shadow
     * GPU culling leave no-op and fall back to CPU culling.
     */
    default void recordShadowCullDispatch(long nativeCommandBuffer, int frameSlot) {
    }

    /**
     * Dispatches main-view and shadow-view GPU frustum culling together in a single compute
     * batch (V040-FINAL-PLAN §2.2 P1 DualCull): shares one TRANSFER -> COMPUTE barrier across
     * all counter/bit resets and one COMPUTE -> DRAW_INDIRECT barrier across both indirect
     * outputs so main and shadow compute dispatches overlap on the GPU without an intervening
     * barrier. Defaults to sequential single-view dispatches for drivers without a fused path.
     */
    default void recordDualCullDispatch(long nativeCommandBuffer, int frameSlot) {
        recordMainCullDispatch(nativeCommandBuffer, frameSlot);
        recordShadowCullDispatch(nativeCommandBuffer, frameSlot);
    }

    /**
     * Hands every block entity inside the shadow frustum to the sink, for the non-terrain lane to
     * draw into the shadow pass (gap G-7: this collection is explicit because the predecessor
     * design dropped these entities silently). Uses the origin installed by {@link #prepareShadowView}.
     */
    void gatherShadowBlockEntities(FrustumPlanes shadowFrustum, BlockEntitySink sink);

    /**
     * Monotonic residency generation of the terrain section store, bumped on every section
     * upload or removal (block edits, mesh rebuilds, chunk loads/unloads). Negative when the
     * driver does not track residency generations.
     */
    default long terrainResidencyGeneration() {
        return -1L;
    }

    /**
     * Whether any terrain section uploaded or removed since {@code sinceGeneration} lies
     * within {@code radiusBlocks} of {@code (camX, camY, camZ)}. Drivers without spatial
     * dirty tracking conservatively return {@code true} whenever the generation changed.
     */
    default boolean hasTerrainChangeWithin(long sinceGeneration,
                                           double camX, double camY, double camZ,
                                           double radiusBlocks) {
        long current = terrainResidencyGeneration();
        return sinceGeneration < 0L || current < 0L || current != sinceGeneration;
    }

    /** A one-line human summary of the driver's state, for the F3 panel and telemetry. */
    String diagnosticsSummary();
}
