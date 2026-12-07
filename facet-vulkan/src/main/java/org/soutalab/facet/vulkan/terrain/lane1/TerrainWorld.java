package org.soutalab.facet.vulkan.terrain.lane1;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

/**
 * The Lane 1 terrain world (design V040-FINAL-PLAN section 2.1): the registry the draw stage
 * serves - the resident {@link TerrainSectionStore}, the block-entity registry the shadow gather
 * walks (gap G-7), and the per-frame view state the two {@code prepare*} calls install. The world
 * owns no GPU objects of its own; it is the CPU-side bookkeeping the cull and draw stages share.
 */
public final class TerrainWorld {

    /** One registered block entity: block position and the registry type id the sink reports. */
    public record BlockEntityEntry(int blockX, int blockY, int blockZ, int typeId) {
    }

    private final TerrainSectionStore store;
    private final Long2ObjectOpenHashMap<BlockEntityEntry> blockEntities =
            new Long2ObjectOpenHashMap<>();

    private CameraPose mainPose;
    private FrustumPlanes mainFrustum;
    private long mainFrameId = -1L;
    private CameraPose shadowPose;
    private FrustumPlanes shadowFrustum;
    private float shadowDistance;
    private long shadowFrameId = -1L;
    private org.soutalab.facet.core.shader.ShadowCulling shadowCulling =
            org.soutalab.facet.core.shader.ShadowCulling.DEFAULTS;

    public TerrainWorld(TerrainSectionStore store) {
        this.store = store;
    }

    public TerrainSectionStore store() {
        return store;
    }

    // -- block entities (G-7) -------------------------------------------------

    /**
     * The block-entity map key, in the {@code BlockPos.toLong()} layout
     * (26 / 12 / 26 bits): x and z cover [-33,554,432, +33,554,431] - the
     * whole world border at +-30,000,000 - and y covers [-2,048, +2,047].
     * The 22-bit x/z packing this replaces collided every 2,097,152 blocks,
     * so two block entities a world apart silently shared one registry
     * entry (CS-7). Package-private so the collision freedom is pinned by
     * direct test.
     */
    static long blockKey(int x, int y, int z) {
        return (((long) x & 0x3FFFFFFL) << 38)
                | (((long) y & 0xFFFL) << 26)
                | ((long) z & 0x3FFFFFFL);
    }

    public synchronized void putBlockEntity(int blockX, int blockY, int blockZ, int typeId) {
        blockEntities.put(blockKey(blockX, blockY, blockZ),
                new BlockEntityEntry(blockX, blockY, blockZ, typeId));
    }

    public synchronized boolean removeBlockEntity(int blockX, int blockY, int blockZ) {
        return blockEntities.remove(blockKey(blockX, blockY, blockZ)) != null;
    }

    public synchronized int blockEntityCount() {
        return blockEntities.size();
    }

    /** Every registered block entity within the origin-relative frustum's culling tolerance. */
    public synchronized java.util.List<BlockEntityEntry> blockEntitiesIn(FrustumPlanes frustum, CameraPose origin) {
        java.util.List<BlockEntityEntry> inside = new java.util.ArrayList<>();
        forEachBlockEntityIn(frustum, origin, inside::add);
        return inside;
    }

    /**
     * Callback form of {@link #blockEntitiesIn} (prodscan4): the shadow
     * gather consumes each entry immediately and discards the list, so it
     * avoids the per-frame ArrayList allocation entirely. The consumer runs
     * inside this world's monitor, exactly as the list build did before.
     */
    public synchronized void forEachBlockEntityIn(FrustumPlanes frustum, CameraPose origin,
            java.util.function.Consumer<BlockEntityEntry> consumer) {
        for (BlockEntityEntry entry : blockEntities.values()) {
            double x = entry.blockX() + 0.5 - origin.x();
            double y = entry.blockY() + 0.5 - origin.y();
            double z = entry.blockZ() + 0.5 - origin.z();
            boolean in = true;
            for (int plane = 0; plane < FrustumPlanes.PLANE_COUNT; plane++) {
                if (frustum.signedDistance(plane, x, y, z) < -1.0f) {
                    in = false;
                    break;
                }
            }
            if (in) {
                consumer.accept(entry);
            }
        }
    }

    // -- view state -------------------------------------------------------------

    public synchronized void setMainView(CameraPose pose, FrustumPlanes frustum, long frameId) {
        this.mainPose = pose;
        this.mainFrustum = frustum;
        this.mainFrameId = frameId;
    }

    public synchronized void setShadowView(CameraPose pose, FrustumPlanes frustum, float distance, long frameId) {
        this.shadowPose = pose;
        this.shadowFrustum = frustum;
        this.shadowDistance = distance;
        this.shadowFrameId = frameId;
    }

    public synchronized CameraPose mainPose() {
        return mainPose;
    }

    public synchronized FrustumPlanes mainFrustum() {
        return mainFrustum;
    }

    public synchronized long mainFrameId() {
        return mainFrameId;
    }

    public synchronized CameraPose shadowPose() {
        return shadowPose;
    }

    public synchronized FrustumPlanes shadowFrustum() {
        return shadowFrustum;
    }

    public synchronized float shadowDistance() {
        return shadowDistance;
    }

    public synchronized long shadowFrameId() {
        return shadowFrameId;
    }

    public synchronized boolean hasShadowView() {
        return shadowFrustum != null;
    }

    /** Installs the pack's shadow-pass culling directives for the coming shadow stage. */
    public synchronized void setShadowCulling(
            org.soutalab.facet.core.shader.ShadowCulling culling) {
        this.shadowCulling = culling;
    }

    public synchronized org.soutalab.facet.core.shader.ShadowCulling shadowCulling() {
        return shadowCulling;
    }
}
