/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import com.geyesborg.rustvulkan.mixin.BlockStateContainerAccessor;

import it.unimi.dsi.fastutil.longs.LongArrays;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import net.minecraft.block.material.MapColor;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.BitArray;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Feeds the Rust world mirror from the client world. Block changes and chunk arrivals come in
 * through {@link IWorldEventListener#markBlockRangeForRenderUpdate} (the same signal vanilla's
 * chunk renderer uses); they are queued as dirty sections and shipped nearest-first under a
 * per-tick time budget, all in one {@link FeedBuffer} batch per tick. The camera is published
 * every render frame through shared memory.
 *
 * <p>Sections normally go over as Minecraft stores them — palette plus the packed
 * {@code BitArray} longs — so Java packs a handful of palette entries instead of 4096 blocks.
 */
public final class WorldFeed implements IWorldEventListener {

    /** Packed block bits; must match {@code native/src/world.rs}. */
    static final int PRESENT = 1 << 24;
    static final int OPAQUE = 1 << 25;
    /** Colour for see-through blocks whose map colour is "air" (glass, ice...). */
    private static final int GLASS_COLOR = 0xC8DCE6;
    /** Above this, 1.12 switches to the global registry palette; those sections go over block by block. */
    private static final int MAX_LOCAL_PALETTE_BITS = 8;
    private static final int SECTION_VOLUME = 16 * 16 * 16;
    private static final long TICK_BUDGET_NANOS = 6_000_000L;

    private final LongOpenHashSet dirty = new LongOpenHashSet();
    private final Reference2IntOpenHashMap<IBlockState> packed = new Reference2IntOpenHashMap<>();
    private final int[] paletteScratch = new int[1 << MAX_LOCAL_PALETTE_BITS];
    private final FeedBuffer feed = new FeedBuffer();
    private World world;

    public WorldFeed() {
        packed.defaultReturnValue(-1);
    }

    // Section keys: 26 bits x, 26 bits z, 12 bits y (sections are 0..15 in 1.12, room to spare).

    static long key(int cx, int cy, int cz) {
        return ((long) (cx & 0x3FFFFFF) << 38) | ((long) (cz & 0x3FFFFFF) << 12) | (cy & 0xFFF);
    }

    static int keyX(long key) {
        return (int) (key >> 38) << 6 >> 6;
    }

    static int keyZ(long key) {
        return (int) (key >> 12 & 0x3FFFFFF) << 6 >> 6;
    }

    static int keyY(long key) {
        return (int) (key & 0xFFF);
    }

    // Forge events

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        if (event.getWorld().isRemote) {
            resetMirror();
            world = event.getWorld();
            world.addEventListener(this);
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld() == world) {
            world.removeEventListener(this);
            world = null;
            resetMirror();
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld() == world) {
            Chunk chunk = event.getChunk();
            dirty.removeIf(k -> keyX(k) == chunk.x && keyZ(k) == chunk.z);
            feed.begin(FeedBuffer.TAG_UNLOAD_CHUNK, 12).putInt(chunk.x).putInt(chunk.z);
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        // Client ticks only begin after the splash screen is gone.
        NativeRender.start();
        if (world != null && !dirty.isEmpty() && NativeRender.ready()) {
            queueDirtySections();
        }
        feed.flush();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc.getRenderViewEntity();
        if (event.phase != TickEvent.Phase.START || view == null || world == null) {
            return;
        }
        float t = event.renderTickTime;
        NativeRender.camera(
                lerp(view.prevPosX, view.posX, t),
                lerp(view.prevPosY, view.posY, t) + view.getEyeHeight(),
                lerp(view.prevPosZ, view.posZ, t),
                (float) lerp(view.prevRotationYaw, view.rotationYaw, t),
                (float) lerp(view.prevRotationPitch, view.rotationPitch, t),
                mc.gameSettings.fovSetting,
                mc.gameSettings.renderDistanceChunks * 16f);
    }

    private static double lerp(double from, double to, float t) {
        return from + (to - from) * t;
    }

    private void resetMirror() {
        dirty.clear();
        packed.clear();
        feed.discard();
        feed.begin(FeedBuffer.TAG_RESET, 4);
        feed.flush();
    }

    // Shipping sections

    private void queueDirtySections() {
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        int px = view == null ? 0 : (int) Math.floor(view.posX) >> 4;
        int py = view == null ? 4 : (int) Math.floor(view.posY) >> 4;
        int pz = view == null ? 0 : (int) Math.floor(view.posZ) >> 4;
        long[] order = dirty.toLongArray();
        LongArrays.quickSort(order, (a, b) -> Long.compare(distanceSq(a, px, py, pz), distanceSq(b, px, py, pz)));
        long deadline = System.nanoTime() + TICK_BUDGET_NANOS;
        for (long k : order) {
            if (System.nanoTime() > deadline) {
                break;
            }
            dirty.remove(k);
            queueSection(keyX(k), keyY(k), keyZ(k));
        }
    }

    private static long distanceSq(long key, int px, int py, int pz) {
        long dx = keyX(key) - px;
        long dy = keyY(key) - py;
        long dz = keyZ(key) - pz;
        return dx * dx + dy * dy + dz * dz;
    }

    private void queueSection(int cx, int cy, int cz) {
        Chunk chunk = world.getChunkProvider().getLoadedChunk(cx, cz);
        if (chunk == null) {
            return;
        }
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[cy];
        if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
            feed.begin(FeedBuffer.TAG_CLEAR_SECTION, 16).putInt(cx).putInt(cy).putInt(cz);
            return;
        }
        BlockStateContainer container = storage.getData();
        BlockStateContainerAccessor raw = (BlockStateContainerAccessor) container;
        int bits = raw.getRvBits();
        IBlockStatePalette palette = raw.getRvPalette();
        BitArray packedIndices = raw.getRvStorage();
        if (bits == 0 || packedIndices == null) {
            // Cleanroom wide IDs: a zero-bit container holds one state and no storage
            feed.begin(FeedBuffer.TAG_UNIFORM_SECTION, 20).putInt(cx).putInt(cy).putInt(cz)
                    .putInt(pack(container.get(0, 0, 0)));
            return;
        }
        if (bits > MAX_LOCAL_PALETTE_BITS) {
            queueDirect(cx, cy, cz, container);
            return;
        }
        int size = 0;
        for (IBlockState state; size < paletteScratch.length && (state = palette.getBlockState(size)) != null; size++) {
            paletteScratch[size] = pack(state);
        }
        long[] longs = packedIndices.getBackingLongArray();
        feed.begin(FeedBuffer.TAG_PALETTE_SECTION, 28L + 4L * size + 8L * longs.length)
                .putInt(cx).putInt(cy).putInt(cz).putInt(bits).putInt(size);
        for (int i = 0; i < size; i++) {
            feed.putInt(paletteScratch[i]);
        }
        feed.putInt(longs.length).putLongs(longs);
    }

    /** Global-palette sections (more than 256 distinct states): one packed int per block. */
    private void queueDirect(int cx, int cy, int cz, BlockStateContainer container) {
        feed.begin(FeedBuffer.TAG_DIRECT_SECTION, 16L + 4L * SECTION_VOLUME).putInt(cx).putInt(cy).putInt(cz);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    feed.putInt(pack(container.get(x, y, z)));
                }
            }
        }
    }

    /**
     * Packs one block state for the mirror, cached per state. Until real models arrive,
     * everything drawable is a cube: full blocks and liquids are drawn, non-colliding
     * decorations (grass, flowers, torches) are skipped so they don't turn into solid cubes.
     * Map colour and collision are evaluated at the origin: vanilla doesn't vary either by
     * position in a way that matters here.
     */
    private int pack(IBlockState state) {
        int cached = packed.getInt(state);
        if (cached != -1) {
            return cached;
        }
        int value = 0;
        boolean liquid = state.getMaterial().isLiquid();
        if (state.getRenderType() != EnumBlockRenderType.INVISIBLE
                && (liquid || state.isFullCube() || state.getCollisionBoundingBox(world, BlockPos.ORIGIN) != null)) {
            MapColor mapColor = state.getMapColor(world, BlockPos.ORIGIN);
            int color = mapColor == MapColor.AIR ? GLASS_COLOR : mapColor.colorValue & 0xFFFFFF;
            value = PRESENT | (state.isOpaqueCube() ? OPAQUE : 0) | color;
        }
        packed.put(state, value);
        return value;
    }

    private void markSections(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
        int y0 = Math.max(0, minY >> 4);
        int y1 = Math.min(15, maxY >> 4);
        for (int cx = minX >> 4; cx <= maxX >> 4; cx++) {
            for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++) {
                for (int cy = y0; cy <= y1; cy++) {
                    dirty.add(key(cx, cy, cz));
                }
            }
        }
    }

    // IWorldEventListener

    @Override
    public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        markSections(x1, y1, z1, x2, y2, z2);
    }

    @Override
    public void notifyBlockUpdate(World worldIn, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
        markSections(pos.getX() - 1, pos.getY() - 1, pos.getZ() - 1, pos.getX() + 1, pos.getY() + 1, pos.getZ() + 1);
    }

    @Override
    public void notifyLightSet(BlockPos pos) { }

    @Override
    public void playSoundToAllNearExcept(EntityPlayer player, SoundEvent sound, SoundCategory category,
            double x, double y, double z, float volume, float pitch) { }

    @Override
    public void playRecord(SoundEvent sound, BlockPos pos) { }

    @Override
    public void spawnParticle(int id, boolean ignoreRange, double x, double y, double z,
            double dx, double dy, double dz, int... parameters) { }

    @Override
    public void spawnParticle(int id, boolean ignoreRange, boolean minimiseLevel, double x, double y, double z,
            double dx, double dy, double dz, int... parameters) { }

    @Override
    public void onEntityAdded(Entity entity) { }

    @Override
    public void onEntityRemoved(Entity entity) { }

    @Override
    public void broadcastSound(int soundId, BlockPos pos, int data) { }

    @Override
    public void playEvent(EntityPlayer player, int type, BlockPos pos, int data) { }

    @Override
    public void sendBlockBreakProgress(int breakerId, BlockPos pos, int progress) { }

}
