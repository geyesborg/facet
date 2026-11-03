/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.List;

import com.geyesborg.rustvulkan.mixin.BlockStateContainerAccessor;
import com.geyesborg.rustvulkan.mixin.EntityRendererAccessor;
import com.geyesborg.rustvulkan.mixin.RenderGlobalAccessor;

import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongArrays;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.BitArray;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeSwamp;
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
 * {@code BitArray} longs — with palette entries as {@link StateTable} ids, so Java handles a
 * handful of palette entries instead of 4096 blocks. Single-block changes in sections Rust
 * already holds go over as one set-block record.
 */
public final class WorldFeed implements IWorldEventListener {

    /** Above this, 1.12 switches to the global registry palette; those sections go over block by block. */
    private static final int MAX_LOCAL_PALETTE_BITS = 8;
    private static final int SECTION_VOLUME = 16 * 16 * 16;
    private static final long TICK_BUDGET_NANOS = 6_000_000L;

    /** Sections waiting for a full send. */
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    /** Sections Rust holds (sent at least once since the last reset); single-block changes go only to these. */
    private final LongOpenHashSet sent = new LongOpenHashSet();
    /** Sections Rust holds whose light changed since the last tick. */
    private final LongOpenHashSet lightDirty = new LongOpenHashSet();
    private int probeTicks;

    /** Shared with {@link EntityCapture}, which appends entity records to the same tick feed. */
    FeedBuffer feed() {
        return feed;
    }
    private static final byte[] NO_LIGHT = new byte[2048];
    private final StateTable states = new StateTable();
    /** Chunks whose biome ids Rust holds, and biome ids Rust has colours for. */
    private final LongOpenHashSet biomeChunks = new LongOpenHashSet();
    /** Every loaded chunk Rust has sections of; survives a resource-reload reset. */
    private final LongOpenHashSet knownChunks = new LongOpenHashSet();
    private final IntOpenHashSet definedBiomes = new IntOpenHashSet();
    private final IntOpenHashSet dynamicBiomes = new IntOpenHashSet();
    private final int[] biomeScratch = new int[256];
    private final int[] paletteScratch = new int[1 << MAX_LOCAL_PALETTE_BITS];
    private final int[] blockScratch = new int[SECTION_VOLUME];
    /** (cell index, id) pairs, up to one per cell. */
    private final int[] overrideScratch = new int[2 * SECTION_VOLUME];
    private final FeedBuffer feed = new FeedBuffer();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private World world;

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
            knownChunks.clear();
            resetMirror();
            world = event.getWorld();
            world.addEventListener(this);
            sendAssetRoots();
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld() == world) {
            world.removeEventListener(this);
            world = null;
            knownChunks.clear();
            resetMirror();
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld() == world) {
            Chunk chunk = event.getChunk();
            dirty.removeIf(k -> keyX(k) == chunk.x && keyZ(k) == chunk.z);
            sent.removeIf(k -> keyX(k) == chunk.x && keyZ(k) == chunk.z);
            biomeChunks.remove(ChunkPos.asLong(chunk.x, chunk.z));
            knownChunks.remove(ChunkPos.asLong(chunk.x, chunk.z));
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
        EntityCapture.arm();
        if (world != null && !dirty.isEmpty() && NativeRender.ready()) {
            queueDirtySections();
        }
        if (world != null && ++probeTicks % 200 == 0 && Boolean.getBoolean("rustvulkan.probe")) {
            probeLighting();
        }
        if (world != null && !lightDirty.isEmpty() && NativeRender.ready()) {
            queueLightChanges();
        }
        feed.flush();
    }

    @SubscribeEvent
    public void onRenderTick(TickEvent.RenderTickEvent event) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc.getRenderViewEntity();
        if (event.phase == TickEvent.Phase.END) {
            EntityCapture.endFrame();
            return;
        }
        if (view == null || world == null) {
            return;
        }
        float t = event.renderTickTime;
        // Vanilla's own lightmap and fog colour (last frame's; it updates them while rendering).
        EntityRendererAccessor renderer = (EntityRendererAccessor) mc.entityRenderer;
        float yaw = (float) lerp(view.prevRotationYaw, view.rotationYaw, t);
        float pitch = (float) lerp(view.prevRotationPitch, view.rotationPitch, t);
        // orientCamera: first-person camera is 0.05 behind the eye along the view direction.
        double yawR = Math.toRadians(yaw);
        double pitchR = Math.toRadians(pitch);
        double back = 0.05;
        double fx = -Math.sin(yawR) * Math.cos(pitchR);
        double fy = -Math.sin(pitchR);
        double fz = Math.cos(yawR) * Math.cos(pitchR);
        NativeRender.camera(
                lerp(view.prevPosX, view.posX, t) - fx * back,
                lerp(view.prevPosY, view.posY, t) + view.getEyeHeight() - fy * back,
                lerp(view.prevPosZ, view.posZ, t) - fz * back,
                yaw,
                pitch,
                ((EntityRendererAccessor) mc.entityRenderer).rvGetFOVModifier(t, true),
                mc.gameSettings.renderDistanceChunks * 16f,
                renderer.getRvFogRed(), renderer.getRvFogGreen(), renderer.getRvFogBlue(),
                renderer.getRvLightmapColors(),
                skyState(mc, view, t));
    }

    private final float[] sky = new float[NativeRender.SKY_FLOATS];

    /** What vanilla's renderSky / renderClouds read each frame, gathered for the Rust sky. */
    private float[] skyState(Minecraft mc, Entity view, float t) {
        float angle = world.getCelestialAngle(t);
        Vec3d skyColor = world.getSkyColor(view, t);
        float[] sunrise = world.provider.calcSunriseSunsetColors(angle, t);
        Vec3d cloudColor = world.getCloudColour(t);
        double eyeY = lerp(view.prevPosY, view.posY, t) + view.getEyeHeight();
        boolean drawSky = world.provider.isSurfaceWorld() && world.provider.getSkyRenderer() == null;
        int clouds = mc.gameSettings.shouldRenderClouds();
        boolean cloudsOn = clouds != 0 && world.provider.isSurfaceWorld() && world.provider.getCloudRenderer() == null;
        int flags = (drawSky ? 1 : 0) | (cloudsOn ? 2 : 0) | (clouds == 2 ? 4 : 0) | (world.provider.isSkyColored() ? 8 : 0);
        float[] s = sky;
        s[0] = angle;
        s[1] = (float) skyColor.x;
        s[2] = (float) skyColor.y;
        s[3] = (float) skyColor.z;
        s[4] = sunrise == null ? 0 : sunrise[0];
        s[5] = sunrise == null ? 0 : sunrise[1];
        s[6] = sunrise == null ? 0 : sunrise[2];
        s[7] = sunrise == null ? 0 : sunrise[3];
        s[8] = world.getStarBrightness(t);
        s[9] = world.getRainStrength(t);
        s[10] = world.getMoonPhase();
        s[11] = (float) cloudColor.x;
        s[12] = (float) cloudColor.y;
        s[13] = (float) cloudColor.z;
        // Vanilla's own counter. Clouds repeat every 2048 * 12 / 0.03 = 819200 ticks, so wrapping
        // there keeps the float precise without moving them.
        int ticks = ((RenderGlobalAccessor) mc.renderGlobal).getRvCloudTickCounter();
        s[14] = (float) (Math.floorMod(ticks, 819_200) + t);
        s[15] = world.provider.getCloudHeight();
        s[16] = (float) (eyeY - world.getHorizon());
        s[17] = flags;
        s[18] = view.getEyeHeight();
        return s;
    }

    /**
     * Diagnostic: Forge's own light matrix (BlockInfo) for the block under the crosshair, logged
     * and sent to Rust as a probe record so it logs its port's matrix for the same block.
     */
    private void probeLighting() {
        if (Minecraft.getMinecraft().player == null) {
            return;
        }
        // The block at the player's feet (water when wading), else the one below.
        BlockPos feet = new BlockPos(Minecraft.getMinecraft().player);
        String[] off = System.getProperty("rustvulkan.probeOffset", "0,-1,0").split(",");
        BlockPos pos = feet.add(Integer.parseInt(off[0].trim()), Integer.parseInt(off[1].trim()), Integer.parseInt(off[2].trim()));
        IBlockState state = world.getBlockState(pos).getActualState(world, pos);
        net.minecraftforge.client.model.pipeline.BlockInfo info =
                new net.minecraftforge.client.model.pipeline.BlockInfo(Minecraft.getMinecraft().getBlockColors());
        info.setWorld(world);
        info.setState(state);
        info.setBlockPos(pos);
        info.updateLightMatrix();
        StringBuilder sky = new StringBuilder();
        StringBuilder block = new StringBuilder();
        for (int a = 0; a < 3; a++) {
            for (int x = 0; x < 2; x++) {
                for (int y = 0; y < 2; y++) {
                    for (int z = 0; z < 2; z++) {
                        sky.append(String.format(java.util.Locale.ROOT, "%.2f ", info.getSkyLight()[a][x][y][z] * 65535f / 32f));
                        block.append(String.format(java.util.Locale.ROOT, "%.2f ", info.getBlockLight()[a][x][y][z] * 65535f / 32f));
                    }
                }
            }
        }
        StringBuilder ao = new StringBuilder();
        for (int x = 0; x < 3; x++) {
            for (int y = 0; y < 3; y++) {
                for (int z = 0; z < 3; z++) {
                    ao.append(info.getAo()[x][y][z] < 0.5f ? '#' : '.');
                }
            }
        }
        RustVulkanMod.LOGGER.info("forge probe {} {} sky [{}] block [{}] ao {}", pos, state, sky.toString().trim(), block.toString().trim(), ao);
        // The game's own output for this block: render it through BlockModelRenderer (Forge
        // light pipeline included) into a buffer and log the top-face vertices.
        net.minecraft.client.renderer.BufferBuilder buffer = new net.minecraft.client.renderer.BufferBuilder(1 << 16);
        buffer.begin(7, net.minecraft.client.renderer.vertex.DefaultVertexFormats.BLOCK);
        buffer.setTranslation(-pos.getX(), -pos.getY(), -pos.getZ());
        net.minecraft.client.renderer.BlockRendererDispatcher dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
        IBlockState extended = state.getBlock().getExtendedState(state, world, pos);
        if (state.getMaterial().isLiquid()) {
            dispatcher.renderBlock(state, pos, world, buffer);
        } else {
            dispatcher.getBlockModelRenderer().renderModel(world, dispatcher.getModelForState(state), extended, pos, buffer, true);
        }
        buffer.finishDrawing();
        java.nio.ByteBuffer bytes = buffer.getByteBuffer();
        int stride = net.minecraft.client.renderer.vertex.DefaultVertexFormats.BLOCK.getSize();
        StringBuilder verts = new StringBuilder();
        for (int v = 0; v < buffer.getVertexCount(); v++) {
            int o = v * stride;
            float x = bytes.getFloat(o), y = bytes.getFloat(o + 4), z = bytes.getFloat(o + 8);
            if (x < 0.01f) { // west face only
                verts.append(String.format(java.util.Locale.ROOT, "(%.2f,%.2f rgb %d,%d,%d lm %d,%d) ", y, z,
                        bytes.get(o + 12) & 255, bytes.get(o + 13) & 255, bytes.get(o + 14) & 255,
                        bytes.getShort(o + 24) & 0xFFFF, bytes.getShort(o + 26) & 0xFFFF));
            }
        }
        RustVulkanMod.LOGGER.info("forge top {}", verts.toString().trim());
        StringBuilder area = new StringBuilder();
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -3; dz <= 3; dz++) {
                for (int dx = -3; dx <= 3; dx++) {
                    IBlockState s = world.getBlockState(feet.add(dx, dy, dz));
                    String name = String.valueOf(s.getBlock().getRegistryName());
                    area.append(name.startsWith("minecraft:") ? name.substring(10) : name).append('#').append(s.getBlock().getMetaFromState(s)).append(' ');
                }
                area.append('|');
            }
        }
        RustVulkanMod.LOGGER.info("forge area {} {}", feet, area);
        feed.begin(FeedBuffer.TAG_PROBE, 16).putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ());
    }

    private static double lerp(double from, double to, float t) {
        return from + (to - from) * t;
    }

    private void resetMirror() {
        dirty.clear();
        sent.clear();
        lightDirty.clear();
        biomeChunks.clear();
        definedBiomes.clear();
        dynamicBiomes.clear();
        states.clear();
        feed.discard();
        feed.begin(FeedBuffer.TAG_RESET, 4);
        feed.flush();
    }

    private void sendAssetRoots() {
        List<byte[]> roots = AssetRoots.collect().stream().map(s -> s.getBytes(StandardCharsets.UTF_8)).toList();
        long size = 8L + roots.stream().mapToLong(r -> 4L + r.length).sum();
        feed.begin(FeedBuffer.TAG_ASSET_ROOTS, size).putInt(roots.size());
        roots.forEach(feed::putString);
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
        knownChunks.add(ChunkPos.asLong(cx, cz));
        if (biomeChunks.add(ChunkPos.asLong(cx, cz))) {
            queueChunkBiomes(chunk);
        }
        sent.add(key(cx, cy, cz));
        BlockPos origin = new BlockPos(cx << 4, cy << 4, cz << 4);
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[cy];
        if (storage == Chunk.NULL_BLOCK_STORAGE || storage.isEmpty()) {
            feed.begin(FeedBuffer.TAG_CLEAR_SECTION, 16).putInt(cx).putInt(cy).putInt(cz);
            return;
        }
        queueLight(cx, cy, cz, storage);
        BlockStateContainer container = storage.getData();
        BlockStateContainerAccessor raw = (BlockStateContainerAccessor) container;
        int bits = raw.getRvBits();
        IBlockStatePalette palette = raw.getRvPalette();
        BitArray packedIndices = raw.getRvStorage();
        // Ids are resolved before a record starts: a new id writes its definition record first.
        if (bits == 0 || packedIndices == null) {
            // Cleanroom wide IDs: a zero-bit container holds one state and no storage
            IBlockState only = container.get(0, 0, 0);
            if (states.hasActualState(only.getBlock())) {
                queueDirect(cx, cy, cz, container);
                return;
            }
            int id = states.id(only, feed, world, origin);
            feed.begin(FeedBuffer.TAG_UNIFORM_SECTION, 20).putInt(cx).putInt(cy).putInt(cz).putInt(id);
            return;
        }
        if (bits > MAX_LOCAL_PALETTE_BITS) {
            queueDirect(cx, cy, cz, container);
            return;
        }
        int size = 0;
        boolean neighbourDependent = false;
        boolean customTints = false;
        for (IBlockState state; size < paletteScratch.length && (state = palette.getBlockState(size)) != null; size++) {
            paletteScratch[size] = states.id(state, feed, world, origin);
            customTints |= states.customTint(state);
            neighbourDependent |= states.hasActualState(state.getBlock());
        }
        long[] longs = packedIndices.getBackingLongArray();
        feed.begin(FeedBuffer.TAG_PALETTE_SECTION, 28L + 4L * size + 8L * longs.length)
                .putInt(cx).putInt(cy).putInt(cz).putInt(bits).putInt(size)
                .putInts(paletteScratch, size)
                .putInt(longs.length).putLongs(longs);
        if (neighbourDependent) {
            queueOverrides(cx, cy, cz, container);
        }
        if (customTints || neighbourDependent) {
            queueTints(cx, cy, cz, container);
        }
    }

    /**
     * Real per-block colours for states whose tint depends on position in a way Rust can't
     * model ({@link TintProbe#CUSTOM}); nothing is evaluated for other states.
     */
    private void queueTints(int cx, int cy, int cz, BlockStateContainer container) {
        int count = 0;
        int i = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++, i++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    IBlockState drawn = states.actual(container.get(x, y, z), world, cursor);
                    if (states.customTint(drawn)) {
                        overrideScratch[count * 2] = i;
                        overrideScratch[count * 2 + 1] = realTint(drawn, cursor);
                        count++;
                    }
                }
            }
        }
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_TINTS, 20L + 8L * count).putInt(cx).putInt(cy).putInt(cz).putInt(count)
                    .putInts(overrideScratch, count * 2);
        }
    }

    private int realTint(IBlockState state, BlockPos pos) {
        try {
            return Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, 0) & 0xFFFFFF;
        } catch (RuntimeException e) {
            return 0xFFFFFF;
        }
    }

    /**
     * The chunk's biome per column, once per chunk; each biome's grass, foliage and water
     * colours are defined the first time it appears. Rust blends them per block.
     */
    private void queueChunkBiomes(Chunk chunk) {
        for (int z = 0; z < 16; z++) {
            for (int x = 0; x < 16; x++) {
                cursor.setPos((chunk.x << 4) + x, 64, (chunk.z << 4) + z);
                Biome biome = chunk.getBiome(cursor, world.getBiomeProvider());
                int id = Biome.getIdForBiome(biome);
                if (definedBiomes.add(id)) {
                    boolean swamp = usesSwampNoise(biome);
                    boolean dynamic = !swamp && variesWithPosition(biome);
                    if (dynamic) {
                        dynamicBiomes.add(id);
                    }
                    feed.begin(FeedBuffer.TAG_BIOME, 24).putInt(id)
                            .putInt(biome.getGrassColorAtPos(cursor) & 0xFFFFFF)
                            .putInt(biome.getFoliageColorAtPos(cursor) & 0xFFFFFF)
                            .putInt(biome.getWaterColorMultiplier() & 0xFFFFFF)
                            .putInt((swamp ? 1 : 0) | (dynamic ? 2 : 0));
                }
                biomeScratch[z * 16 + x] = id;
            }
        }
        feed.begin(FeedBuffer.TAG_CHUNK_BIOMES, 12L + 4L * 256).putInt(chunk.x).putInt(chunk.z).putInts(biomeScratch, 256);
        // Biomes whose colour changes with position: the real per-column colours, only for those columns.
        int count = 0;
        for (int i = 0; i < 256; i++) {
            if (dynamicBiomes.contains(biomeScratch[i])) {
                cursor.setPos((chunk.x << 4) + (i & 15), 64, (chunk.z << 4) + (i >> 4));
                Biome biome = chunk.getBiome(cursor, world.getBiomeProvider());
                overrideScratch[count * 3] = i;
                overrideScratch[count * 3 + 1] = biome.getGrassColorAtPos(cursor) & 0xFFFFFF;
                overrideScratch[count * 3 + 2] = biome.getFoliageColorAtPos(cursor) & 0xFFFFFF;
                count++;
            }
        }
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_COLUMN_COLORS, 16L + 12L * count).putInt(chunk.x).putInt(chunk.z).putInt(count)
                    .putInts(overrideScratch, count * 3);
        }
    }

    /**
     * Samples the biome's grass and foliage colour at scattered positions; any difference means
     * its colour depends on position (mod noise, position-aware Forge event handlers).
     */
    private static boolean variesWithPosition(Biome biome) {
        BlockPos first = new BlockPos(0, 64, 0);
        int grass = biome.getGrassColorAtPos(first);
        int foliage = biome.getFoliageColorAtPos(first);
        for (int k = 1; k < 12; k++) {
            BlockPos p = new BlockPos(k * 1031 - 6000, 64, k * -733 + 4000);
            if (biome.getGrassColorAtPos(p) != grass || biome.getFoliageColorAtPos(p) != foliage) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the biome's grass colour is vanilla's swamp noise: its {@code getGrassColorAtPos}
     * is the one {@code BiomeSwamp} declares (subclasses that override it are not). Rust ports
     * that noise bit-exactly.
     */
    private static boolean usesSwampNoise(Biome biome) {
        for (Class<?> c = biome.getClass(); c != null && c != Biome.class; c = c.getSuperclass()) {
            for (String name : new String[] {"getGrassColorAtPos", "func_180627_b"}) {
                try {
                    c.getDeclaredMethod(name, BlockPos.class);
                    return c == BiomeSwamp.class;
                } catch (NoSuchMethodException ignored) {
                    // keep looking up the hierarchy
                }
            }
        }
        return false;
    }

    /**
     * Resource reload (pack change, F3+T): textures, models, colour maps and tints may all have
     * changed, so the mirror is rebuilt from scratch: reset, asset roots, and every loaded section.
     */
    void onResourcesReloaded() {
        if (world == null) {
            return;
        }
        long[] chunks = knownChunks.toLongArray();
        resetMirror();
        sendAssetRoots();
        for (long chunk : chunks) {
            int cx = ChunkPos.getX(chunk);
            int cz = ChunkPos.getZ(chunk);
            for (int cy = 0; cy < 16; cy++) {
                dirty.add(key(cx, cy, cz));
            }
        }
        RustVulkanMod.LOGGER.info("Resources reloaded; resending {} chunks to the native renderer", chunks.length);
    }

    /**
     * Cells whose drawn state differs from the stored one ({@code getActualState}: which half
     * of which tall flower, door hinges, snowy grass, fence connections). Only blocks that
     * override {@code getActualState} are evaluated.
     */
    private void queueOverrides(int cx, int cy, int cz, BlockStateContainer container) {
        int count = 0;
        int i = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++, i++) {
                    IBlockState stored = container.get(x, y, z);
                    if (!states.hasActualState(stored.getBlock())) {
                        continue;
                    }
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    IBlockState actual = states.actual(stored, world, cursor);
                    if (actual != stored) {
                        overrideScratch[count * 2] = i;
                        overrideScratch[count * 2 + 1] = states.id(actual, feed, world, cursor);
                        count++;
                    }
                }
            }
        }
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_OVERRIDES, 20L + 8L * count).putInt(cx).putInt(cy).putInt(cz).putInt(count)
                    .putInts(overrideScratch, count * 2);
        }
    }

    /** Global-palette sections (more than 256 distinct states): one id per block, actual states applied. */
    private void queueDirect(int cx, int cy, int cz, BlockStateContainer container) {
        int i = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    blockScratch[i++] = states.id(states.actual(container.get(x, y, z), world, cursor), feed, world, cursor);
                }
            }
        }
        feed.begin(FeedBuffer.TAG_DIRECT_SECTION, 16L + 4L * SECTION_VOLUME).putInt(cx).putInt(cy).putInt(cz)
                .putInts(blockScratch, SECTION_VOLUME);
        queueTints(cx, cy, cz, container);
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
        if (oldState == newState || pos.getY() < 0 || pos.getY() > 255) {
            // Same state: a tile entity sync, nothing changes in the mirror
            return;
        }
        sendBlock(pos, newState, true);
        // Neighbours whose look depends on this block (fences connecting, the other half of a
        // door or tall flower, grass under snow) get their actual state refreshed.
        for (EnumFacing side : EnumFacing.VALUES) {
            BlockPos n = pos.offset(side);
            if (n.getY() >= 0 && n.getY() <= 255) {
                IBlockState neighbour = world.getBlockState(n);
                if (states.hasActualState(neighbour.getBlock())) {
                    sendBlock(n, neighbour, false);
                }
            }
        }
    }

    /** One block's actual state as a set-block record, or a full resend if Rust doesn't hold its section yet. */
    private void sendBlock(BlockPos pos, IBlockState stored, boolean markUnsent) {
        long section = key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4);
        if (dirty.contains(section)) {
            return; // the pending full send will carry it
        }
        if (!sent.contains(section)) {
            if (markUnsent) {
                dirty.add(section);
            }
            return;
        }
        // Rust remeshes the section and any neighbour the block touches; unchanged ids are no-ops there.
        IBlockState actual = states.actual(stored, world, pos);
        int id = states.id(actual, feed, world, pos);
        feed.begin(FeedBuffer.TAG_SET_BLOCK, 20).putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ()).putInt(id);
        if (states.customTint(actual)) {
            int cell = ((pos.getY() & 15) * 16 + (pos.getZ() & 15)) * 16 + (pos.getX() & 15);
            feed.begin(FeedBuffer.TAG_TINTS, 28).putInt(pos.getX() >> 4).putInt(pos.getY() >> 4).putInt(pos.getZ() >> 4)
                    .putInt(1).putInt(cell).putInt(realTint(actual, pos));
        }
    }

    @Override
    public void notifyLightSet(BlockPos pos) {
        if (pos.getY() >= 0 && pos.getY() <= 255) {
            lightDirty.add(key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4));
        }
    }

    /** Light-only resends for sections Rust holds that aren't waiting for a full send anyway. */
    private void queueLightChanges() {
        for (long k : lightDirty) {
            if (sent.contains(k) && !dirty.contains(k)) {
                Chunk chunk = world.getChunkProvider().getLoadedChunk(keyX(k), keyZ(k));
                ExtendedBlockStorage storage = chunk == null ? null : chunk.getBlockStorageArray()[keyY(k)];
                if (storage != Chunk.NULL_BLOCK_STORAGE) {
                    queueLight(keyX(k), keyY(k), keyZ(k), storage);
                }
            }
        }
        lightDirty.clear();
    }

    /** Block and sky light of a section: the game's own nibble arrays, copied as-is (2 x 2048 bytes). */
    private void queueLight(int cx, int cy, int cz, ExtendedBlockStorage storage) {
        boolean sky = world.provider.hasSkyLight() && storage.getSkyLight() != null;
        feed.begin(FeedBuffer.TAG_SECTION_LIGHT, 20L + 4096).putInt(cx).putInt(cy).putInt(cz).putInt(sky ? 1 : 0)
                .putBytes(storage.getBlockLight().getData())
                .putBytes(sky ? storage.getSkyLight().getData() : NO_LIGHT);
    }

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
