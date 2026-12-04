/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.rustvulkan.mixin.RenderGlobalAccessor;
import com.rustvulkan.mixin.ViewFrustumAccessor;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.ViewFrustum;
import net.minecraft.client.renderer.chunk.CompiledChunk;
import net.minecraft.client.renderer.chunk.RenderChunk;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.math.BlockPos;

/**
 * Tile entities to render without Java's chunk compilation. Rust meshes terrain,
 * so vanilla's {@code RenderChunk} rebuilds (whose by-products are these lists)
 * are skipped. Once per frame ({@link #refresh}) the loaded tile entities with a
 * renderer are bucketed per section and each bucket is set as its render chunk's
 * compiled chunk — exactly where {@code renderEntities} reads them, so the per
 * chunk loop needs no lookup. Global renderers (beacon beams, structure blocks,
 * end gateways) go to RenderGlobal's global set as compilation would have done.
 */
public final class TileEntityLists {

    /** Render chunks given a bucket last frame (reset before the next assignment). */
    private static final List<RenderChunk> assigned = new ArrayList<>();
    /** Global renderers last handed to {@code RenderGlobal}. */
    private static Set<TileEntity> global = new HashSet<>();
    /** Chunks from the camera the visible-chunk search must reach: the largest
     * render range of any loaded entity or tile entity (vanilla culls anything
     * farther itself), so the search no longer spans the whole render distance. */
    private static volatile int searchRadius = 4;

    private TileEntityLists() {
    }

    public static int searchRadius() {
        return searchRadius;
    }

    /** Rebuilds the per-section lists on their render chunks, syncs RenderGlobal's
     * global set (public {@code updateTileEntities(remove, add)}), and sizes the search. */
    public static void refresh(RenderGlobal renderGlobal) {
        WorldClient world = Minecraft.getMinecraft().world;
        if (unchanged(world)) {
            return;
        }
        Long2ObjectOpenHashMap<CompiledChunk> buckets = new Long2ObjectOpenHashMap<>();
        Set<TileEntity> now = new HashSet<>();
        double range = 64;
        if (world != null) {
            // Entity.isInRangeToRender3d: average box edge * 64 * render-distance weight.
            for (net.minecraft.entity.Entity entity : world.loadedEntityList) {
                range = Math.max(range, entity.getEntityBoundingBox().getAverageEdgeLength() * 64
                        * net.minecraft.entity.Entity.getRenderDistanceWeight());
            }
            for (TileEntity tile : world.loadedTileEntityList) {
                if (tile.isInvalid()) {
                    continue;
                }
                TileEntitySpecialRenderer<TileEntity> renderer = TileEntityRendererDispatcher.instance.getRenderer(tile);
                if (renderer == null) {
                    continue;
                }
                if (renderer.isGlobalRenderer(tile)) {
                    now.add(tile);
                    continue;
                }
                BlockPos pos = tile.getPos();
                long key = new BlockPos(pos.getX() & ~15, pos.getY() & ~15, pos.getZ() & ~15).toLong();
                CompiledChunk bucket = buckets.get(key);
                if (bucket == null) {
                    bucket = new CompiledChunk();
                    buckets.put(key, bucket);
                }
                bucket.addTileEntity(tile);
                range = Math.max(range, Math.sqrt(tile.getMaxRenderDistanceSquared()));
            }
        }
        assign(renderGlobal, buckets);
        if (!now.equals(global)) {
            Set<TileEntity> removed = new HashSet<>(global);
            removed.removeAll(now);
            Set<TileEntity> added = new HashSet<>(now);
            added.removeAll(global);
            renderGlobal.updateTileEntities(removed, added);
            global = now;
        }
        // +2 chunks: the camera and the range's far end may each sit at a chunk edge.
        int radius = (int) Math.min(64, Math.ceil(range / 16) + 2);
        if (radius > searchRadius) {
            renderGlobal.setDisplayListEntitiesDirty(); // widen the search right away
        }
        searchRadius = radius;
    }

    /** Inputs of the last rebuild. A rebuild walks every loaded tile entity and entity
     * and reallocates the buckets, so it only runs when one of them changed: lists
     * grow/shrink or append (size, last element), the camera crosses a chunk (render
     * chunks are repositioned), the render distance changes — or every
     * {@link #FORCE_EVERY} frames, for in-place changes (a renderer turning global). */
    private static Object lastWorld;
    private static int lastTiles = -1;
    private static int lastEntities = -1;
    private static Object lastTile;
    private static Object lastEntity;
    private static long lastViewChunk;
    private static int lastRenderDistance;
    private static int sinceRebuild;
    private static final int FORCE_EVERY = 20;

    private static boolean unchanged(WorldClient world) {
        Minecraft mc = Minecraft.getMinecraft();
        net.minecraft.entity.Entity view = mc.getRenderViewEntity() != null ? mc.getRenderViewEntity() : mc.player;
        if (world == null || view == null) {
            lastWorld = null;
            return false;
        }
        List<TileEntity> tiles = world.loadedTileEntityList;
        List<net.minecraft.entity.Entity> entities = world.loadedEntityList;
        int tileCount = tiles.size();
        int entityCount = entities.size();
        Object tile = tileCount > 0 ? tiles.get(tileCount - 1) : null;
        Object entity = entityCount > 0 ? entities.get(entityCount - 1) : null;
        long viewChunk = ((long) view.chunkCoordX << 40) ^ ((long) view.chunkCoordY << 20) ^ (view.chunkCoordZ & 0xFFFFFL);
        int renderDistance = mc.gameSettings.renderDistanceChunks;
        boolean same = world == lastWorld && tileCount == lastTiles && entityCount == lastEntities
                && tile == lastTile && entity == lastEntity && viewChunk == lastViewChunk
                && renderDistance == lastRenderDistance && ++sinceRebuild < FORCE_EVERY;
        if (!same) {
            lastWorld = world;
            lastTiles = tileCount;
            lastEntities = entityCount;
            lastTile = tile;
            lastEntity = entity;
            lastViewChunk = viewChunk;
            lastRenderDistance = renderDistance;
            sinceRebuild = 0;
        }
        return same;
    }

    private static void assign(RenderGlobal renderGlobal, Long2ObjectOpenHashMap<CompiledChunk> buckets) {
        for (RenderChunk chunk : assigned) {
            chunk.setCompiledChunk(CompiledChunk.DUMMY);
        }
        assigned.clear();
        ViewFrustum frustum = ((RenderGlobalAccessor) renderGlobal).rvViewFrustum();
        if (frustum == null) {
            return;
        }
        BlockPos.MutableBlockPos at = new BlockPos.MutableBlockPos();
        for (Long2ObjectOpenHashMap.Entry<CompiledChunk> entry : buckets.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            BlockPos section = BlockPos.fromLong(key);
            at.setPos(section.getX(), section.getY(), section.getZ());
            RenderChunk chunk = ((ViewFrustumAccessor) frustum).rvGetRenderChunk(at);
            // The frustum wraps around: only the chunk currently at this section counts.
            if (chunk != null && chunk.getPosition().equals(at)) {
                chunk.setCompiledChunk(entry.getValue());
                assigned.add(chunk);
            }
        }
    }
}
