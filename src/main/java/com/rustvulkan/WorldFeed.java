/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import com.rustvulkan.mixin.BlockStateContainerAccessor;
import com.rustvulkan.mixin.EntityRendererAccessor;
import com.rustvulkan.mixin.RenderGlobalAccessor;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.ints.IntOpenHashSet;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongArrays;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.init.MobEffects;
import net.minecraft.util.BitArray;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.client.resources.IResource;
import net.minecraft.util.ResourceLocation;
import net.minecraft.util.math.ChunkPos;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.biome.Biome;
import net.minecraft.world.biome.BiomeSwamp;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.ChunkCache;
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
    /** Per-render-frame streaming budget: ticks pace joins at 20Hz at most, but
     *  render frames run far faster, so a small per-frame slice moves deep
     *  backlogs several times quicker while each frame stays cheap. */
    private static final long FRAME_BUDGET_NANOS = 2_000_000L;
    /** Post-join catch-up: a flooded backlog drains at a larger slice per tick —
     * the client is only presenting held loading frames, so the time is free. */
    private static final long LOAD_BUDGET_NANOS = 25_000_000L;
    private static final int LOAD_BACKLOG = 256;
    /** Section streaming pauses when ring space after the pending flush drops below this —
     * staged records commit atomically, so headroom is what the next chunk's records must fit
     * into alongside everything else staging concurrently (GUI, entities, fog). */
    private static final long STREAM_HEADROOM = 512L << 10;
    /** Commit a drain batch once it stages ~768 KiB: many small flushes spread a
     * join flood across presents instead of arriving as ~1.4 MiB bursts at the
     * pump's cadence. */
    private static final long FLUSH_AT = 768L << 10;
    /** Worker encodes awaiting their splice: blobs only drain as fast as the
     * ring does, so dispatching further ahead just queues memory. */
    private static final int MAX_IN_FLIGHT = 2048;

    /** Sections waiting for a full send. */
    private final LongOpenHashSet dirty = new LongOpenHashSet();
    /** Dirty marks whose chunk column wasn't loaded when the pump reached them. They
     *  retry on {@link ChunkEvent.Load} (and a slow tick sweep), not at pump rate —
     *  re-adding them to {@code dirty} made a permanent never-draining queue that
     *  burned the frame budget on lookups. */
    private final LongOpenHashSet waiting = new LongOpenHashSet();
    /** Sections Rust holds (sent at least once since the last reset); single-block changes go only to these. */
    private final LongOpenHashSet sent = new LongOpenHashSet();
    /** Sections Rust holds whose light changed since the last tick. */
    private final LongOpenHashSet lightDirty = new LongOpenHashSet();
    private int probeTicks;

    /** Shared with {@link EntityCapture}, which appends entity records to the same tick feed. */
    FeedBuffer feed() {
        return feed;
    }

    /** The id Rust knows {@code state}'s drawn form by — resolves the actual
     * state and writes its definition first when it is new ({@link NativeDamage}). */
    int stateId(IBlockState state, World world, BlockPos pos) {
        IBlockState actual = states.actual(state, world, pos);
        return states.id(actual, feed, world, pos);
    }

    /** The state as it is drawn at {@code pos} ({@code getActualState} resolved). */
    IBlockState stateActual(IBlockState state, World world, BlockPos pos) {
        return states.actual(state, world, pos);
    }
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
            // The provider must be in place before resetMirror: it publishes
            // hasSkyLight in the same reset record, and the previous world
            // (or none) would answer for the incoming dimension.
            world = event.getWorld();
            knownChunks.clear();
            resetMirror(false);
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
            resetMirror(true);
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld() == world) {
            Chunk chunk = event.getChunk();
            // A column's 16 section keys directly: scanning these sets per event
            // (sent alone holds every live section) was a quarter of the client
            // thread while a join's chunk loads and unloads churned.
            for (int cy = 0; cy < 16; cy++) {
                long k = key(chunk.x, cy, chunk.z);
                dirty.remove(k);
                waiting.remove(k);
                sent.remove(k);
                lightHashes.remove(k);
                inFlight.remove(k);
                inFlightFixups.remove(k);
            }
            biomeChunks.remove(ChunkPos.asLong(chunk.x, chunk.z));
            knownChunks.remove(ChunkPos.asLong(chunk.x, chunk.z));
            feed.begin(FeedBuffer.TAG_UNLOAD_CHUNK, 12).putInt(chunk.x).putInt(chunk.z);
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.getWorld() == world && !waiting.isEmpty()) {
            Chunk chunk = event.getChunk();
            for (int cy = 0; cy < 16; cy++) {
                long k = key(chunk.x, cy, chunk.z);
                if (waiting.remove(k)) {
                    dirty.add(k);
                }
            }
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        GuiCapture.clientTick();
        // Client ticks only begin after the splash screen is gone.
        NativeRender.start();
        LoadingScreen.finish();
        ++probeTicks;
        if (!encodedBlobs.isEmpty()) {
            // Stragglers finishing after the queue drained still owe a splice.
            drainEncoded();
        }
        if (worldUnused()) {
            feed.flush();
            return;
        }
        if (world != null && !waiting.isEmpty() && probeTicks % 100 == 0) {
            // Catch-all for waiting marks whose chunk load event was missed (or
            // which arrived via a path that doesn't fire ChunkEvent.Load): merge
            // them back on a slow cadence — still-unloaded ones just re-park.
            dirty.addAll(waiting);
            waiting.clear();
        }
        if (world != null && !dirty.isEmpty() && NativeRender.ready()) {
            queueDirtySections();
        }
        if (world != null && !pendingQuads.isEmpty() && NativeRender.ready()) {
            queuePendingQuads();
        }
        if (world != null && probeTicks % 200 == 0 && Boolean.getBoolean("rustvulkan.probe")) {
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
        CameraCapture.resetFrame();
        // Arm before the no-world return: menus/loading still render a frame
        // (the synthetic default-camera one) that GUI captures land in.
        EntityCapture.arm();
        if (view == null || world == null) {
            return;
        }
        // Vanilla smooth-lighting toggle, sent on first frame and on change only;
        // Rust retains it across world resets, so no re-send after resetWorld.
        boolean ao = Minecraft.isAmbientOcclusionEnabled();
        if (NativeRender.ready() && (lastAmbientOcclusion == null || lastAmbientOcclusion != ao)) {
            feed.ambientOcclusion(ao);
            lastAmbientOcclusion = ao;
        }
        // The client tick's 20Hz cadence caps section streaming at ~20 batches/s,
        // which starved the present loop through deep backlogs (joins, dimension
        // changes): the same pump runs here per render frame under a small budget,
        // so the backlog drains near the ring's free-space pace while playing. The
        // flush is required: backlogged frames skip endFrame entirely, which is
        // where the staged records otherwise commit, leaving the tick's ~20Hz
        // flush as the only publish cadence during a flood. Only engage when the
        // backlog is actually deep — a shallow queue already drains fine at tick
        // cadence, and a per-frame budget would just cap the game frame rate.
        if (dirty.size() > LOAD_BACKLOG) {
            queueDirtySections(FRAME_BUDGET_NANOS);
            feed.flush();
        }
    }

    private Boolean lastAmbientOcclusion;

    void publishCamera(float t, CameraCapture.Pose pose) {
        Minecraft mc = Minecraft.getMinecraft();
        Entity view = mc.getRenderViewEntity();
        if (view == null || world == null) {
            return;
        }
        // Vanilla's lightmap scalars and fog colour; updateLightmap's inputs are read
        // directly so Rust regenerates the 16x16 texture — Java no longer ships texels.
        EntityRendererAccessor renderer = (EntityRendererAccessor) mc.entityRenderer;
        // The resolved CPU transform includes F5 offsets, collision, and camera effects,
        // keeping terrain and entity rendering in the same view without GL matrix queries.
        NativeRender.camera(
                pose.x(), pose.y(), pose.z(), pose.transform().yaw(), pose.transform().pitch(), pose.fov(),
                mc.gameSettings.renderDistanceChunks * 16f,
                renderer.getRvFogRed(), renderer.getRvFogGreen(), renderer.getRvFogBlue(),
                lightmapParams(mc, renderer, t),
                skyState(mc, view, t), pose.transform().view(), pose.transform().offset());
    }

    private final float[] lightmapParams = new float[NativeRender.LIGHTMAP_PARAMS];

    /** The same inputs {@code EntityRenderer.updateLightmap} consumes, packed for
     * {@code lightmap::colors} — see {@link NativeRender#LIGHTMAP_PARAMS} for the layout. */
    private float[] lightmapParams(Minecraft mc, EntityRendererAccessor renderer, float t) {
        float[] p = lightmapParams;
        p[0] = world.getSunBrightness(1.0F);
        // Vanilla's own torchFlickerX: updateTorchFlicker steps the decaying
        // noise once per client tick (20 Hz), the rate updateLightmap's
        // consumers were designed for.
        p[1] = renderer.getRvTorchFlicker();
        p[2] = world.getLastLightningBolt() > 0 ? 1f : 0f;
        p[3] = world.provider.getDimensionType().getId() == 1 ? 1f : 0f;
        p[4] = mc.player != null && mc.player.isPotionActive(MobEffects.NIGHT_VISION)
                ? renderer.rvNightVisionBrightness(mc.player, t) : 0f;
        p[5] = mc.gameSettings.gammaSetting;
        float boss = renderer.getRvBossColor();
        p[6] = boss > 0 ? renderer.getRvBossColorPrev() + (boss - renderer.getRvBossColorPrev()) * t : 0f;
        p[7] = 0f;
        System.arraycopy(world.provider.getLightBrightnessTable(), 0, p, 8, 16);
        return p;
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

    private void resetMirror(boolean unloaded) {
        dirty.clear();
        waiting.clear();
        dirtyOrderValid = false;
        sent.clear();
        lightHashes.clear();
        encodeEpoch++;
        inFlight.clear();
        inFlightFixups.clear();
        lightDirty.clear();
        pendingQuads.clear();
        biomeChunks.clear();
        definedBiomes.clear();
        dynamicBiomes.clear();
        states.clear();
        feed.discard();
        EntityCapture.reset();
        feed.resetWorld(unloaded, world != null && world.provider.hasSkyLight());
        feed.flush();
    }

    /** Roots went out since the last resource reload (Rust skips unchanged lists anyway). */
    private boolean assetRootsSent;
    /** Asset files already shipped for this roots generation — cleared when
     *  {@link #sendAssetRoots} emits a new {@code TAG_ASSET_ROOTS}. */
    private final java.util.Set<String> assetsSent = new java.util.HashSet<>();
    /** Paths whose last read came back empty — the resource manager is still
     *  filling during startup, so misses are retried on a bounded cadence
     *  instead of staying unsent until the next roots generation. */
    private final java.util.Set<String> pendingAssets = new java.util.HashSet<>();
    /** Paths that read empty and aren't expected to appear mid-generation
     *  (absent sidecars like {@code .mcmeta}) — skipped until the roots
     *  generation resets this set, so hot-path probes don't repeat. */
    private final java.util.Set<String> missingAssets = new java.util.HashSet<>();
    private long lastPendingRetryNanos;

    /** Every file Rust renders that isn't bound to a draw-time texture handle —
     * resolved through the resource manager (pack layering included), sent once
     * per roots generation. */
    private static final String[] FIXED_ASSETS = {
        "assets/minecraft/textures/environment/sun.png",
        "assets/minecraft/textures/environment/moon_phases.png",
        "assets/minecraft/textures/environment/clouds.png",
        "assets/minecraft/textures/environment/rain.png",
        "assets/minecraft/textures/environment/snow.png",
        "assets/minecraft/textures/gui/title/background/panorama_0.png",
        "assets/minecraft/textures/gui/title/background/panorama_1.png",
        "assets/minecraft/textures/gui/title/background/panorama_2.png",
        "assets/minecraft/textures/gui/title/background/panorama_3.png",
        "assets/minecraft/textures/gui/title/background/panorama_4.png",
        "assets/minecraft/textures/gui/title/background/panorama_5.png",
        "assets/minecraft/textures/gui/options_background.png",
        "assets/minecraft/textures/gui/title/mojang.png",
        "assets/minecraft/textures/font/ascii.png",
        "assets/minecraft/textures/font/ascii_sga.png",
        "assets/fml/textures/gui/forge.png",
    };
    /** One {@code TAG_ASSET_FILE_DATA} chunk — same bound the texture lane uses. */
    private static final int ASSET_CHUNK = 1 << 20;

    /** No world needed: the main menu's native panorama reads its faces through the roots. */
    void ensureAssetRoots() {
        if (!assetRootsSent) {
            sendAssetRoots();
        } else if (!pendingAssets.isEmpty()
                && System.nanoTime() - lastPendingRetryNanos >= 500_000_000L) {
            lastPendingRetryNanos = System.nanoTime();
            retryPendingAssets();
        }
    }

    /** Re-attempts files that missed earlier — successful reads clear
     *  themselves from {@link #pendingAssets}, so this costs nothing once the
     *  store is complete. */
    private void retryPendingAssets() {
        for (String path : pendingAssets.toArray(new String[0])) {
            emitAssetFile(path);
        }
    }

    /** Ships {@code path} (plus its {@code .mcmeta} sidecar when present) as
     *  asset-file records, once per roots generation. The resource manager
     *  resolves it, so the bytes are exactly what the game itself would load. */
    void ensureAssetFile(String path) {
        if (path == null) {
            return;
        }
        ensureAssetRoots();
        emitAssetFile(path);
        // Most assets have no .mcmeta — an absent one must not retry.
        emitAssetFile(path + ".mcmeta", false);
    }

    /** Emits the declare record + data chunks for {@code path} if not sent yet. */
    private void emitAssetFile(String path) {
        emitAssetFile(path, true);
    }

    private void emitAssetFile(String path, boolean retryOnMiss) {
        if (path == null || assetsSent.contains(path) || missingAssets.contains(path)) {
            return;
        }
        byte[] bytes = readResource(path);
        // A failed read (resource manager still gathering packs at preInit) is
        // not "sent": queue primaries for bounded retry so a transient miss
        // can't drop the file; sidecars and other optional files just mark
        // absent for this generation instead.
        if (bytes == null) {
            (retryOnMiss ? pendingAssets : missingAssets).add(path);
            return;
        }
        pendingAssets.remove(path);
        missingAssets.remove(path);
        assetsSent.add(path);
        byte[] utf8 = path.getBytes(StandardCharsets.UTF_8);
        feed.begin(FeedBuffer.TAG_ASSET_FILE, 4L + 4 + utf8.length + 4)
                .putInt(utf8.length).putBytes(utf8).putInt(bytes.length);
        for (int off = 0; off < bytes.length; off += ASSET_CHUNK) {
            int n = Math.min(bytes.length - off, ASSET_CHUNK);
            feed.begin(FeedBuffer.TAG_ASSET_FILE_DATA, 4L + 4 + utf8.length + 4 + n)
                    .putInt(utf8.length).putBytes(utf8).putInt(off)
                    .putBytes(java.nio.ByteBuffer.wrap(bytes, off, n));
        }
        if (path.endsWith(".json") && (path.contains("/models/") || path.contains("/blockstates/"))) {
            emitModelDeps(bytes);
        }
    }

    /** A shipped model/blockstate JSON — chase everything Rust's baker reads
     *  from the store: {@code parent} chains, blockstate {@code variants}/
     *  {@code multipart apply} model refs, and {@code textures} PNGs. */
    private void emitModelDeps(byte[] bytes) {
        JsonObject json;
        try {
            json = JsonParser.parseString(new String(bytes, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            return;
        }
        JsonElement parent = json.get("parent");
        if (parent != null && parent.isJsonPrimitive()) {
            emitAssetFile(assetPath(parent.getAsString(), "models", ".json"));
        }
        JsonObject variants = obj(json, "variants");
        if (variants != null) {
            for (Map.Entry<String, JsonElement> e : variants.entrySet()) {
                emitApply(e.getValue());
            }
        }
        JsonArray multipart = arr(json, "multipart");
        if (multipart != null) {
            for (JsonElement clause : multipart) {
                if (clause.isJsonObject()) {
                    emitApply(clause.getAsJsonObject().get("apply"));
                }
            }
        }
        JsonObject textures = obj(json, "textures");
        if (textures != null) {
            for (Map.Entry<String, JsonElement> e : textures.entrySet()) {
                JsonElement v = e.getValue();
                if (v.isJsonPrimitive() && v.getAsJsonPrimitive().isString()) {
                    String ref = v.getAsString();
                    if (!ref.startsWith("#")) {
                        ensureAssetFile(assetPath(ref, "textures", ".png"));
                    }
                }
            }
        }
    }

    /** {@code variants[key]} or {@code apply} — a {@code {model: ...}} object or
     *  a weighted list of them. */
    private void emitApply(JsonElement el) {
        if (el == null) {
            return;
        }
        if (el.isJsonObject()) {
            JsonElement model = el.getAsJsonObject().get("model");
            if (model != null && model.isJsonPrimitive()) {
                emitAssetFile(assetPath(model.getAsString(), "models", ".json"));
            }
        } else if (el.isJsonArray()) {
            for (JsonElement e : el.getAsJsonArray()) {
                emitApply(e);
            }
        }
    }

    /** {@code "ns:path"} (or bare {@code "path"} → minecraft) → the asset path. */
    private static String assetPath(String ref, String subdir, String ext) {
        try {
            ResourceLocation rl = new ResourceLocation(ref);
            return "assets/" + rl.getNamespace() + "/" + subdir + "/" + rl.getPath() + ext;
        } catch (Exception bad) {
            return null;
        }
    }

    private static JsonObject obj(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return e != null && e.isJsonObject() ? e.getAsJsonObject() : null;
    }

    private static JsonArray arr(JsonObject json, String key) {
        JsonElement e = json.get(key);
        return e != null && e.isJsonArray() ? e.getAsJsonArray() : null;
    }

    /** {@code path} through the game's resource manager — pack ordering, mod
     *  domains and generated resources all resolve the way vanilla would. */
    private static byte[] readResource(String path) {
        if (!path.startsWith("assets/")) {
            return null;
        }
        int slash = path.indexOf('/', "assets/".length());
        if (slash < 0) {
            return null;
        }
        String domain = path.substring("assets/".length(), slash);
        String rel = path.substring(slash + 1);
        try (IResource res = Minecraft.getMinecraft().getResourceManager().getResource(new ResourceLocation(domain, rel))) {
            return res.getInputStream().readAllBytes();
        } catch (Exception ignored) {
            // Fall through: the manager is empty until the initial reload
            // finishes (~5 s into startup), but the vanilla and mod jars are
            // already on the classpath — a direct stream covers that window.
            // Pack layering resumes as soon as the manager serves the path.
        }
        try (java.io.InputStream in = WorldFeed.class.getClassLoader().getResourceAsStream(path)) {
            return in == null ? null : in.readAllBytes();
        } catch (java.io.IOException e) {
            return null;
        }
    }

    private void sendAssetRoots() {
        assetRootsSent = true;
        List<byte[]> roots = AssetRoots.collect().stream().map(s -> s.getBytes(StandardCharsets.UTF_8)).toList();
        long size = 8L + roots.stream().mapToLong(r -> 4L + r.length).sum();
        feed.begin(FeedBuffer.TAG_ASSET_ROOTS, size).putInt(roots.size());
        roots.forEach(feed::putString);
        assetsSent.clear();
        missingAssets.clear();
        for (String path : FIXED_ASSETS) {
            emitAssetFile(path);
        }
        retryPendingAssets();
    }

    // Shipping sections

    /** Same drain the client tick runs, for callers inside {@code loadWorld}'s
     * blocking loop: ticks don't run there, so the progress frames pump the
     * stream or the first real frame arrives with an empty pipeline. */
    /** The Java renderer draws vanilla's own chunk compile: the world is not
     * streamed to the Rust renderer (section encode workers, the block and
     * light queues, and Rust's copy of the world all go idle). */
    private boolean worldUnused() {
        if (GuiCapture.wire()) {
            return false;
        }
        dirty.clear();
        waiting.clear();
        lightDirty.clear();
        pendingQuads.clear();
        return true;
    }

    void drainDirty() {
        if (worldUnused()) {
            return;
        }
        if (world != null && !dirty.isEmpty() && NativeRender.ready()) {
            queueDirtySections();
        }
    }

    /** Iteration snapshot for {@link #queueDirtySections}: re-sorted nearest-eye only
     *  when the eye moves far enough to reorder or the pass exhausts — a full
     *  quickSort per pump dominated large backlogs at render-frame cadence. Marks
     *  consumed or un-queued since the snapshot are skipped on membership; marks
     *  added mid-pass land on the next sort. */
    private long[] dirtyOrder = new long[0];
    private int dirtyCursor;
    private int dirtyEyeX, dirtyEyeY, dirtyEyeZ;
    private boolean dirtyOrderValid;

    /** Workers that build flag-free section records off the client thread —
     * the join flood's ~50 % encode share. Only the pure-byte path goes out
     * (palette record from already-resolved ids + the packed index array);
     * anything touching world queries, Forge state resolution or the feed
     * stays on the client. Finished record bytes splice back in {@link
     * #drainEncoded} — records are self-describing, so arrival order is free. */
    private final java.util.concurrent.ExecutorService sectionPool =
            java.util.concurrent.Executors.newFixedThreadPool(
                    Math.max(2, Math.min(6, Runtime.getRuntime().availableProcessors() / 4)), r -> {
                        Thread t = new Thread(r, "rv-section-encode");
                        t.setDaemon(true);
                        return t;
                    });
    private final java.util.concurrent.ConcurrentLinkedQueue<EncodedSection> encodedBlobs =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    /** {@code {key, seq}} of worker encodes that threw. */
    private final java.util.concurrent.ConcurrentLinkedQueue<long[]> failedBlobs =
            new java.util.concurrent.ConcurrentLinkedQueue<>();
    private int encodeFailLogged;

    /** Sections with a worker encode in flight, keyed to the newest dispatch's
     * sequence: a re-dispatch supersedes an older blob still in the pool (the
     * pool can finish them out of order), and only the newest one splices. */
    private final Long2LongOpenHashMap inFlight = new Long2LongOpenHashMap();
    private long encodeSeq;

    /** Block positions changed while their section's encode was in flight. The
     * worker reads the live index array, so its blob may predate (or tear across)
     * the change, and a set-block sent meanwhile would be overwritten when the
     * blob splices. These replay through {@link #sendBlock} right after the
     * splice, from fresh world state, so constant churn never starves it. */
    private final Long2ObjectOpenHashMap<LongArrayList> inFlightFixups = new Long2ObjectOpenHashMap<>();

    private void drainEncoded() {
        for (long[] f; (f = failedBlobs.poll()) != null; ) {
            if (inFlight.get(f[0]) == f[1]) {
                inFlight.remove(f[0]);
                inFlightFixups.remove(f[0]);
                dirty.add(f[0]);
            }
        }
        for (EncodedSection r; (r = encodedBlobs.peek()) != null; ) {
            // Same pacing as the inline drain: a splice is committed with the
            // next flush, and a batch the ring can't absorb is dropped and
            // resent whole. Blobs wait in the queue until Rust catches up.
            if (feed.headroom() < STREAM_HEADROOM + r.blob.length) {
                break;
            }
            encodedBlobs.poll();
            long k = key(r.cx, r.cy, r.cz);
            // Pre-reset leftovers, and blobs a newer dispatch supersedes.
            if (r.epoch != encodeEpoch || inFlight.get(k) != r.seq) {
                continue;
            }
            inFlight.remove(k);
            LongArrayList fixups = inFlightFixups.remove(k);
            // Unloaded since dispatch: `sent` tracks live sections.
            if (!sent.contains(k)) {
                continue;
            }
            feed.splice(r.blob);
            drainTails(r);
            if (feed.staged() >= FLUSH_AT) {
                feed.flush();
            }
            if (fixups != null) {
                for (int i = 0; i < fixups.size(); i++) {
                    BlockPos pos = BlockPos.fromLong(fixups.getLong(i));
                    if (world.isBlockLoaded(pos)) {
                        sendBlock(pos, world.getBlockState(pos), false);
                    }
                }
            }
        }
    }

    /** Bumped on every feed/section reset so in-flight worker results die. */
    private volatile long encodeEpoch;

    /** A worker-encoded palette record plus the cells each tail must resolve on
     * the client. Entries pack {@code cell | paletteIndex << 16 | dependent << 24} —
     * the worker scans the index array (one pass for all four tails) but state
     * resolution, registry lookups and Forge calls stay client-side at drain. */
    private static final class EncodedSection {
        final byte[] blob;
        final int cx, cy, cz;
        final long epoch;
        final IBlockStatePalette palette;
        final int[] dep, tint, quad, light;
        /** The dispatch this blob answers; set by the submitting task. */
        long seq;

        EncodedSection(byte[] blob, int cx, int cy, int cz, long epoch, IBlockStatePalette palette,
                int[] dep, int[] tint, int[] quad, int[] light) {
            this.blob = blob;
            this.epoch = epoch;
            this.cx = cx;
            this.cy = cy;
            this.cz = cz;
            this.palette = palette;
            this.dep = dep;
            this.tint = tint;
            this.quad = quad;
            this.light = light;
        }
    }

    /** A whole framed {@code TAG_PALETTE_SECTION} record, built off-thread.
     * {@code ids} is a private copy of the resolved palette (scratch arrays are
     * client-side shared); {@code longs} is the section's live index array —
     * a block update mid-read can tear one long into a stale mesh, the same
     * bounded outcome a slow encode always risked (the next mark fixes it). */
    private static byte[] encodePalette(int cx, int cy, int cz, int bits, int[] ids, long[] longs) {
        int size = ids.length;
        int runs = rleRuns(longs);
        boolean rle = 4L + 12L * runs < 8L * longs.length;
        int payload = 28 + 4 * size + (rle ? 4 + 12 * runs : 8 * longs.length);
        java.nio.ByteBuffer out = java.nio.ByteBuffer.allocate(8 + payload)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN);
        out.putInt(FeedBuffer.TAG_PALETTE_SECTION).putInt(payload);
        out.putInt(cx).putInt(cy).putInt(cz).putInt(bits).putInt(size);
        for (int id : ids) {
            out.putInt(id);
        }
        out.putInt(longs.length).putInt(rle ? 1 : 0);
        if (rle) {
            out.putInt(runs);
            for (int i = 0; i < longs.length; ) {
                long v = longs[i];
                int j = i + 1;
                while (j < longs.length && longs[j] == v) {
                    j++;
                }
                out.putInt(j - i).putLong(v);
                i = j;
            }
        } else {
            for (long l : longs) {
                out.putLong(l);
            }
        }
        return out.array();
    }

    /** Worker half of a flagged palette section: the palette record plus one pass
     * over the index array gathering the cells each tail cares about (the client's
     * four tails run this same scan four separate times). {@code dep}/{@code tintB}/
     * {@code quadB}/{@code lightB} are private copies of the per-palette flags. */
    private static EncodedSection encodeSection(int cx, int cy, int cz, int bits, int[] ids,
            long[] longs, BitArray storage, IBlockStatePalette palette, int size, boolean anyFlag,
            boolean[] dep, boolean[] tintB, boolean[] quadB, boolean[] lightB, long epoch) {
        byte[] blob = encodePalette(cx, cy, cz, bits, ids, longs);
        if (!anyFlag) {
            return new EncodedSection(blob, cx, cy, cz, epoch, palette,
                    EMPTY_CELLS, EMPTY_CELLS, EMPTY_CELLS, EMPTY_CELLS);
        }
        IntArrayList depCells = null, tintCells = null, quadCells = null, lightCells = null;
        for (int i = 0; i < SECTION_VOLUME; i++) {
            int index = storage.getAt(i);
            if (index >= size) {
                continue;
            }
            boolean d = dep[index];
            if (d) {
                (depCells == null ? depCells = new IntArrayList() : depCells).add(i | index << 16);
            }
            if (tintB[index] || d) {
                (tintCells == null ? tintCells = new IntArrayList() : tintCells)
                        .add(i | index << 16 | (d ? 1 << 24 : 0));
            }
            if (quadB[index] || d) {
                (quadCells == null ? quadCells = new IntArrayList() : quadCells)
                        .add(i | index << 16 | (d ? 1 << 24 : 0));
            }
            if (lightB[index] || d) {
                (lightCells == null ? lightCells = new IntArrayList() : lightCells)
                        .add(i | index << 16 | (d ? 1 << 24 : 0));
            }
        }
        return new EncodedSection(blob, cx, cy, cz, epoch, palette, cells(depCells),
                cells(tintCells), cells(quadCells), cells(lightCells));
    }

    private static final int[] EMPTY_CELLS = new int[0];

    private static int[] cells(IntArrayList list) {
        return list == null ? EMPTY_CELLS : list.toIntArray();
    }

    /** Client half of a flagged palette section, run at drain: resolves the
     * worker-collected flagged cells exactly as the old per-section tails did —
     * actual states, ids, tints, quads and light values all still come from
     * live world/Forge state, just for ~1-2 cells instead of a 4096-cell scan.
     * Skipped when the world went away mid-flight; the section is dead anyway. */
    private void drainTails(EncodedSection r) {
        if (world == null) {
            return;
        }
        if (r.dep.length == 0 && r.tint.length == 0 && r.quad.length == 0 && r.light.length == 0) {
            return;
        }
        // Actual states resolve against the view vanilla's own chunk compile
        // uses (RenderChunk.rebuildWorldView): the section plus a one-block
        // border as a chunk array, so each neighbour read is an array index
        // instead of a chunk-map lookup — dirt and grass alone made ~17 M
        // getActualState calls per overworld join window.
        BlockPos origin = new BlockPos(r.cx << 4, r.cy << 4, r.cz << 4);
        tailView = new ChunkCache(world, origin.add(-1, -1, -1), origin.add(16, 16, 16), 1);
        if (r.dep.length > 0) {
            int count = 0;
            for (int e : r.dep) {
                int i = e & 0xFFFF;
                IBlockState stored = r.palette.getBlockState((e >>> 16) & 0xFF);
                cursor.setPos((r.cx << 4) + (i & 15), (r.cy << 4) + (i >> 8), (r.cz << 4) + ((i >> 4) & 15));
                IBlockState actual = states.actual(stored, tailView, cursor);
                if (actual != stored) {
                    overrideScratch[count * 2] = i;
                    overrideScratch[count * 2 + 1] = states.id(actual, feed, world, cursor);
                    count++;
                }
            }
            writeOverrides(r.cx, r.cy, r.cz, count);
        }
        if (r.tint.length > 0) {
            int count = 0;
            for (int e : r.tint) {
                int i = e & 0xFFFF;
                IBlockState drawn = drawnState(r, e, i);
                count = queueCellTints(drawn, i, count);
            }
            writeTints(r.cx, r.cy, r.cz, count);
        }
        if (r.quad.length > 0) {
            cellQuadScratch.clear();
            for (int e : r.quad) {
                addCellQuads(drawnState(r, e, e & 0xFFFF), e & 0xFFFF, cellQuadScratch);
            }
            writeCellQuads(r.cx, r.cy, r.cz, cellQuadScratch);
        }
        if (r.light.length > 0) {
            int count = 0;
            for (int e : r.light) {
                count = queueCellLight(drawnState(r, e, e & 0xFFFF), e & 0xFFFF, count);
            }
            writeLightOverrides(r.cx, r.cy, r.cz, count);
        }
        tailView = null;
    }

    /** {@link #drainTails}' block view for the section being resolved. */
    private ChunkCache tailView;

    /** The rendered state for a flagged cell — {@code getActualState} only when
     * the palette entry is neighbour-dependent, matching the old tail order. */
    private IBlockState drawnState(EncodedSection r, int e, int i) {
        IBlockState stored = r.palette.getBlockState((e >>> 16) & 0xFF);
        cursor.setPos((r.cx << 4) + (i & 15), (r.cy << 4) + (i >> 8), (r.cz << 4) + ((i >> 4) & 15));
        if ((e & (1 << 24)) == 0) {
            return stored;
        }
        return states.actual(stored, tailView, cursor);
    }

    private void queueDirtySections() {
        queueDirtySections(dirty.size() > LOAD_BACKLOG ? LOAD_BUDGET_NANOS : TICK_BUDGET_NANOS);
    }

    /** Deep section backlog — the join/dimension flood. {@code MinecraftMixin}
     * reads it to cap per-frame catchup ticks while the stream is heavy. */
    public boolean deepBacklog() {
        return dirty.size() > LOAD_BACKLOG;
    }

    private void queueDirtySections(long budgetNanos) {
        drainEncoded();
        if (feed.headroom() < STREAM_HEADROOM) {
            return;
        }
        Entity view = Minecraft.getMinecraft().getRenderViewEntity();
        int px = view == null ? 0 : (int) Math.floor(view.posX) >> 4;
        int py = view == null ? 4 : (int) Math.floor(view.posY) >> 4;
        int pz = view == null ? 0 : (int) Math.floor(view.posZ) >> 4;
        int dx = px - dirtyEyeX, dy = py - dirtyEyeY, dz = pz - dirtyEyeZ;
        if (!dirtyOrderValid || dx * dx + dy * dy + dz * dz >= 4) {
            dirtyOrder = dirty.toLongArray();
            LongArrays.quickSort(dirtyOrder, (a, b) -> Long.compare(distanceSq(a, px, py, pz), distanceSq(b, px, py, pz)));
            dirtyEyeX = px; dirtyEyeY = py; dirtyEyeZ = pz;
            dirtyCursor = 0;
            dirtyOrderValid = true;
        }
        long deadline = System.nanoTime() + budgetNanos;
        while (dirtyCursor < dirtyOrder.length) {
            // Pace to the consumer: staged bytes all commit at once, so stop when the
            // ring minus what's already staged can't absorb another chunk's records —
            // writing into less just gets the batch dropped, and the recovery resend
            // amplifies the flood. Marks stay queued and resume as Rust drains.
            if (System.nanoTime() > deadline || feed.headroom() < STREAM_HEADROOM
                    || inFlight.size() >= MAX_IN_FLIGHT) {
                break;
            }
            long k = dirtyOrder[dirtyCursor];
            if (dirty.remove(k)) {
                int cx = keyX(k), cy = keyY(k), cz = keyZ(k);
                Chunk chunk = world.getChunkProvider().getLoadedChunk(cx, cz);
                if (chunk == null) {
                    // Keep the mark — the chunk may simply not be loaded yet, and
                    // vanilla never re-marks it — but park it in `waiting`: cold
                    // retry on chunk load, not hot churn in `dirty`.
                    waiting.add(k);
                } else {
                    queueSection(cx, cy, cz, chunk);
                    // Commit a mid-drain batch once enough is staged: a whole
                    // pass's records otherwise land as one burst per pump call,
                    // and the present loop can only run at that flush cadence.
                    if (feed.staged() >= FLUSH_AT) {
                        feed.flush();
                    }
                }
            }
            dirtyCursor++;
        }
        if (dirtyCursor >= dirtyOrder.length) {
            dirtyOrderValid = false;
        }
    }

    private static long distanceSq(long key, int px, int py, int pz) {
        long dx = keyX(key) - px;
        long dy = keyY(key) - py;
        long dz = keyZ(key) - pz;
        return dx * dx + dy * dy + dz * dz;
    }

    private void queueSection(int cx, int cy, int cz, Chunk chunk) {
        knownChunks.add(ChunkPos.asLong(cx, cz));
        if (biomeChunks.add(ChunkPos.asLong(cx, cz))) {
            queueChunkBiomes(chunk);
        }
        sent.add(key(cx, cy, cz));
        BlockPos origin = new BlockPos(cx << 4, cy << 4, cz << 4);
        ExtendedBlockStorage storage = chunk.getBlockStorageArray()[cy];
        if (storage == Chunk.NULL_BLOCK_STORAGE) {
            lightHashes.remove(key(cx, cy, cz));
            feed.begin(FeedBuffer.TAG_CLEAR_SECTION, 16).putInt(cx).putInt(cy).putInt(cz);
            return;
        }
        if (storage.isEmpty()) {
            // All-air sections carry no geometry but air still propagates block
            // light (lava-lit caves, torch-lit tunnels); neighbours read this
            // section's light when meshing boundary faces.
            feed.begin(FeedBuffer.TAG_CLEAR_SECTION, 16).putInt(cx).putInt(cy).putInt(cz);
            queueLight(cx, cy, cz, storage);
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
            if (states.customTint(only)) {
                queueTints(cx, cy, cz, container);
            }
            if (states.customQuads(only)) {
                queueCellQuads(cx, cy, cz, container);
            }
            if (states.customLight(only.getBlock())) {
                queueLightOverrides(cx, cy, cz, container);
            }
            return;
        }
        if (bits > MAX_LOCAL_PALETTE_BITS) {
            queueDirect(cx, cy, cz, container);
            return;
        }
        int size = 0;
        boolean neighbourDependent = false;
        boolean customTints = false;
        boolean customQuads = false;
        boolean customLights = false;
        for (IBlockState state; size < paletteScratch.length && (state = palette.getBlockState(size)) != null; size++) {
            paletteScratch[size] = states.id(state, feed, world, origin);
            customScratch[size] = states.customTint(state);
            customQuadScratch[size] = states.customQuads(state);
            dependentScratch[size] = states.hasActualState(state.getBlock());
            lightScratch[size] = states.customLight(state.getBlock());
            customTints |= customScratch[size];
            customQuads |= customQuadScratch[size];
            neighbourDependent |= dependentScratch[size];
            customLights |= lightScratch[size];
        }
        long[] longs = packedIndices.getBackingLongArray();
        // Everything after the id/flag resolution is pure byte work plus the
        // flagged-cell scan — all of it rides a worker: the palette record lands
        // framed and ready to splice, and the scan returns which cells each tail
        // must resolve (drain resolves ~1-2 cells instead of four 4096-cell
        // passes). Defs and the light record already went out in order above.
        final int sizeF = size;
        int[] ids = Arrays.copyOf(paletteScratch, size);
        boolean anyFlag = neighbourDependent || customTints || customQuads || customLights;
        final long epoch = encodeEpoch;
        final long key = key(cx, cy, cz);
        final long seq = ++encodeSeq;
        inFlight.put(key, seq);
        boolean[] dep = Arrays.copyOf(dependentScratch, sizeF);
        boolean[] tint = Arrays.copyOf(customScratch, sizeF);
        boolean[] quad = Arrays.copyOf(customQuadScratch, sizeF);
        boolean[] light = Arrays.copyOf(lightScratch, sizeF);
        sectionPool.execute(() -> {
            try {
                EncodedSection r = encodeSection(cx, cy, cz, bits, ids, longs,
                        packedIndices, palette, sizeF, anyFlag, dep, tint, quad, light, epoch);
                r.seq = seq;
                encodedBlobs.add(r);
            } catch (Throwable thrown) {
                // Never drop a sent-marked section silently: re-dirty it so the
                // next drain re-reads the chunk fresh — the torn read that
                // threw is almost certainly gone by then.
                failedBlobs.add(new long[] {key, seq});
                if (encodeFailLogged++ < 4) {
                    RustVulkanMod.LOGGER.warn("section worker encode failed, re-dirtying", thrown);
                }
            }
        });
    }

    /** Per palette entry of the section being queued: overrides {@code getActualState},
     * and has a per-block tint. Lets the per-cell passes skip cells by palette index. */
    private final boolean[] dependentScratch = new boolean[paletteScratch.length];
    private final boolean[] customScratch = new boolean[paletteScratch.length];
    private final boolean[] customQuadScratch = new boolean[paletteScratch.length];
    private final boolean[] lightScratch = new boolean[paletteScratch.length];

    /**
     * Real per-block colours for states whose tint depends on position in a way Rust can't
     * model ({@link TintProbe#CUSTOM}); nothing is evaluated for other states.
     */
    private void queueTints(int cx, int cy, int cz, BlockStateContainer container) {
        int count = 0;
        int i = 0;
        for (int y = 0; y < 16 && count < SECTION_VOLUME; y++) {
            for (int z = 0; z < 16 && count < SECTION_VOLUME; z++) {
                for (int x = 0; x < 16 && count < SECTION_VOLUME; x++, i++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    IBlockState drawn = states.actual(container.get(x, y, z), world, cursor);
                    count = queueCellTints(drawn, i, count);
                }
            }
        }
        writeTints(cx, cy, cz, count);
    }

    /** One record pair per custom tint index of {@code drawn} at cell {@code i};
     * the index rides the cell field's top nibble ({@code cell | index << 12}). */
    private int queueCellTints(IBlockState drawn, int i, int count) {
        for (int mask = states.customTintIndex(drawn), k = 0; mask != 0 && count < SECTION_VOLUME; k++, mask >>>= 1) {
            if ((mask & 1) != 0) {
                overrideScratch[count * 2] = i | (k << 12);
                overrideScratch[count * 2 + 1] = realTint(drawn, cursor, k);
                count++;
            }
        }
        return count;
    }

    /** The {@code (cell, tint)} pairs collected in {@code overrideScratch}. */
    private void writeTints(int cx, int cy, int cz, int count) {
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_TINTS, 20L + 8L * count).putInt(cx).putInt(cy).putInt(cz).putInt(count)
                    .putInts(overrideScratch, count * 2);
        }
    }

    /**
     * Per-cell quads of {@code QUADS_CUSTOM} states — Forge blocks whose baked
     * model answers {@code getQuads} from {@code IExtendedBlockState} (tile in
     * unlisted properties, e.g. BC pipes). {@code renderBlock} resolves the
     * extended state per position, so a shared def can't hold the geometry.
     */
    private void queueCellQuads(int cx, int cy, int cz, BlockStateContainer container) {
        cellQuadScratch.clear();
        int i = 0;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++, i++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    addCellQuads(states.actual(container.get(x, y, z), world, cursor), i, cellQuadScratch);
                }
            }
        }
        writeCellQuads(cx, cy, cz, cellQuadScratch);
    }

    private void addCellQuads(IBlockState drawn, int cell, List<int[]> cells) {
        if (!states.customQuads(drawn)) {
            return;
        }
        List<int[]> quads = states.cellQuads(drawn, world, cursor);
        if (quads == null) {
            return; // unresolved at this position: the shared def's quads stay
        }
        int[] entry = new int[2 + quads.size() * 25];
        entry[0] = cell;
        entry[1] = quads.size();
        int at = 2;
        for (int[] quad : quads) {
            System.arraycopy(quad, 0, entry, at, 25);
            at += 25;
        }
        cells.add(entry);
    }

    /** A full section of flagged cells can exceed one feed record; split at a byte budget. */
    private static final long CELL_QUADS_BUDGET = 1L << 20;
    private final List<int[]> cellQuadScratch = new ArrayList<>();
    /** Positions whose drawn form may still be settling: placed {@code QUADS_CUSTOM}
     * blocks whose first cell quads baked before the tile entity finished
     * attaching (BC sets {@code pipe} after {@code setBlockState} returns), a
     * tile-data sync that notified with identical states, or a neighbour whose
     * tile updates its connections after the placement callback. Re-baked once
     * next tick via {@link #sendBlock} so a tile-driven state id moves too. */
    private final LongOpenHashSet pendingQuads = new LongOpenHashSet();

    private void writeCellQuads(int cx, int cy, int cz, List<int[]> cells) {
        for (int at = 0; at < cells.size();) {
            int count = 0;
            // begin() declares the record length tag-inclusive: 4 (tag) + 16
            // (cx, cy, cz, cellCount) + the per-cell entries.
            long size = 20;
            while (at + count < cells.size() && size + 4L * cells.get(at + count).length <= CELL_QUADS_BUDGET) {
                size += 4L * cells.get(at + count).length;
                count++;
            }
            if (count == 0) {
                // One entry always fits: a cell's quads are capped by MAX_QUADS.
                size = 20L + 4L * cells.get(at).length;
                count = 1;
            }
            feed.begin(FeedBuffer.TAG_CELL_QUADS, size)
                    .putInt(cx).putInt(cy).putInt(cz).putInt(count);
            for (int e = 0; e < count; e++) {
                feed.putInts(cells.get(at + e), cells.get(at + e).length);
            }
            at += count;
        }
    }

    private int realTint(IBlockState state, BlockPos pos, int index) {
        try {
            return Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, index) & 0xFFFFFF;
        } catch (RuntimeException e) {
            return 0xFFFFFF;
        }
    }

    /**
     * Real packed lightmap coordinates for cells whose block overrides
     * {@code getPackedLightmapCoords} or {@code getLightValue(world,pos)} — fullbright
     * ores, dimmable lamps, modded light engines. Mirrors the custom-tint passes.
     */
    private void queueLightOverrides(int cx, int cy, int cz, BlockStateContainer container) {
        BlockStateContainerAccessor raw = (BlockStateContainerAccessor) container;
        BitArray storage = raw.getRvStorage();
        IBlockStatePalette palette = raw.getRvPalette();
        int bits = raw.getRvBits();
        if (bits > 0 && storage != null && bits <= MAX_LOCAL_PALETTE_BITS) {
            // Local palette: flag the few entries and let the palette path skip
            // cells by index — a full 4096-cell pass would run per light change.
            int size = 0;
            boolean any = false;
            for (IBlockState state; size < paletteScratch.length && (state = palette.getBlockState(size)) != null; size++) {
                lightScratch[size] = states.customLight(state.getBlock());
                dependentScratch[size] = states.hasActualState(state.getBlock());
                any |= lightScratch[size] || dependentScratch[size];
            }
            if (any) {
                queuePaletteLightOverrides(cx, cy, cz, palette, storage, size);
            }
            return;
        }
        if (bits == 0 || storage == null) {
            // Uniform section: one state's flags decide before any cell is read.
            IBlockState only = container.get(0, 0, 0);
            if (!states.customLight(only.getBlock()) && !states.hasActualState(only.getBlock())) {
                return;
            }
        }
        // Global palette (>256 states) or a flagged uniform section: per-cell scan.
        int count = 0;
        int i = 0;
        for (int y = 0; y < 16 && count < SECTION_VOLUME; y++) {
            for (int z = 0; z < 16 && count < SECTION_VOLUME; z++) {
                for (int x = 0; x < 16 && count < SECTION_VOLUME; x++, i++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    IBlockState drawn = states.actual(container.get(x, y, z), world, cursor);
                    count = queueCellLight(drawn, i, count);
                }
            }
        }
        writeLightOverrides(cx, cy, cz, count);
    }

    /** {@link #queueLightOverrides} for a paletted section: palette entries whose
     * block can't override packed light are skipped by index. */
    private void queuePaletteLightOverrides(int cx, int cy, int cz, IBlockStatePalette palette,
            BitArray storage, int size) {
        int count = 0;
        for (int i = 0; i < SECTION_VOLUME && count < SECTION_VOLUME; i++) {
            int index = storage.getAt(i);
            if (index >= size || !(lightScratch[index] || dependentScratch[index])) {
                continue;
            }
            IBlockState stored = palette.getBlockState(index);
            cursor.setPos((cx << 4) + (i & 15), (cy << 4) + (i >> 8), (cz << 4) + ((i >> 4) & 15));
            IBlockState drawn = dependentScratch[index] ? states.actual(stored, world, cursor) : stored;
            count = queueCellLight(drawn, i, count);
        }
        writeLightOverrides(cx, cy, cz, count);
    }

    /** {@code (cell, own, down, up, north, south, west, east)} packed lights of
     * custom-light cells — Forge's flat lighting asks the rendered state's method
     * at the centre and all six side positions, so all seven answers ship. */
    private final int[] lightCells = new int[8 * SECTION_VOLUME];
    private final BlockPos.MutableBlockPos lightPos = new BlockPos.MutableBlockPos();

    private int queueCellLight(IBlockState drawn, int i, int count) {
        if (states.customLight(drawn.getBlock()) && count < SECTION_VOLUME
                && packedLight(drawn, cursor, lightCells, count * 8 + 1)) {
            lightCells[count * 8] = i;
            count++;
        }
        return count;
    }

    /**
     * {@code state.getPackedLightmapCoords(world, p)} for the state's own position
     * and its six side positions (Forge {@code updateFlatLighting}'s seven calls),
     * written into {@code out[off..off+7]}. False when the block's method throws —
     * the native light arrays stay the answer.
     */
    private boolean packedLight(IBlockState state, BlockPos pos, int[] out, int off) {
        try {
            out[off] = state.getPackedLightmapCoords(world, pos);
            for (int s = 0; s < 6; s++) {
                lightPos.setPos(pos).move(EnumFacing.VALUES[s]);
                out[off + 1 + s] = state.getPackedLightmapCoords(world, lightPos);
            }
        } catch (RuntimeException e) {
            return false;
        }
        return true;
    }

    /** The {@code (cell, packed[7])} records collected in {@link #lightCells}. */
    private void writeLightOverrides(int cx, int cy, int cz, int count) {
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_LIGHT_OVERRIDES, 20L + 32L * count)
                    .putInt(cx).putInt(cy).putInt(cz).putInt(count)
                    .putInts(lightCells, count * 8);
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
            // No world (startup splash, menus): resend immediately — the first
            // emit may have run on the classpath fallback before the manager
            // populated, and there is no guaranteed "next use" during loading.
            sendAssetRoots();
            return;
        }
        long[] chunks = knownChunks.toLongArray();
        // Same contract as feedRecovery: pending marks are owed sections, and
        // resetMirror clears them — preserve across the rebuild.
        dirty.addAll(waiting);
        waiting.clear();
        long[] pending = dirty.toLongArray();
        resetMirror(false);
        sendAssetRoots();
        for (long mark : pending) {
            dirty.add(mark);
        }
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
     * {@link NativeRender} reported dropped records. {@code framing} means the stream
     * itself broke — the mirror may be inconsistent, so this rebuilds it like a resource
     * reload (reset record + every loaded chunk). Otherwise single records were rejected:
     * the stream is intact and the mirror consistent, so clearing the dedup caches is
     * enough — every section re-dirties and entity/GUI state re-emits on next use.
     * State ids renumber on the dedup path too: Rust overwrites defs in place and all
     * referencing sections resend, so the renumbering converges without a reset.
     */
    void feedRecovery(boolean framing) {
        long[] chunks = knownChunks.toLongArray();
        // Marks are owed sections Rust never received: `resetMirror` clears
        // `dirty`, and vanilla never re-marks already-loaded renderers — those
        // sections would be lost forever. Preserve the pending set.
        dirty.addAll(waiting);
        waiting.clear();
        long[] pending = dirty.toLongArray();
        if (framing) {
            resetMirror(false);
            sendAssetRoots();
        } else {
            sent.clear();
            lightHashes.clear();
            encodeEpoch++;
            inFlight.clear();
            inFlightFixups.clear();
            biomeChunks.clear();
            definedBiomes.clear();
            dynamicBiomes.clear();
            states.clear();
            lastAmbientOcclusion = null;
            FogCapture.reset();
            TerrainSamplingCapture.reset();
            EntityCapture.reset();
        }
        for (long mark : pending) {
            dirty.add(mark);
        }
        for (long chunk : chunks) {
            int cx = ChunkPos.getX(chunk);
            int cz = ChunkPos.getZ(chunk);
            for (int cy = 0; cy < 16; cy++) {
                dirty.add(key(cx, cy, cz));
            }
        }
        RustVulkanMod.LOGGER.error("native feed recovery ({}): resending {} chunks",
                framing ? "stream corrupt" : "record rejects", chunks.length);
    }

    /**
     * Writes the cells whose drawn state differs from the stored one ({@code getActualState}:
     * which half of which tall flower, door hinges, snowy grass, fence connections), as
     * collected in {@code overrideScratch} by {@link #drainTails}.
     */
    private void writeOverrides(int cx, int cy, int cz, int count) {
        if (count > 0) {
            feed.begin(FeedBuffer.TAG_OVERRIDES, 20L + 8L * count).putInt(cx).putInt(cy).putInt(cz).putInt(count)
                    .putInts(overrideScratch, count * 2);
        }
    }

    /** Global-palette sections (more than 256 distinct states): one id per block, actual states applied. */
    private void queueDirect(int cx, int cy, int cz, BlockStateContainer container) {
        int i = 0;
        // Actual-state lookups read neighbours through the same section+border
        // ChunkCache view drainTails uses: array indices, not chunk-map lookups.
        BlockPos origin = new BlockPos(cx << 4, cy << 4, cz << 4);
        ChunkCache view = new ChunkCache(world, origin.add(-1, -1, -1), origin.add(16, 16, 16), 1);
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    cursor.setPos((cx << 4) + x, (cy << 4) + y, (cz << 4) + z);
                    blockScratch[i++] = states.id(states.actual(container.get(x, y, z), view, cursor), feed, world, cursor);
                }
            }
        }
        feed.begin(FeedBuffer.TAG_DIRECT_SECTION, 16L + 4L * SECTION_VOLUME).putInt(cx).putInt(cy).putInt(cz)
                .putInts(blockScratch, SECTION_VOLUME);
        queueTints(cx, cy, cz, container);
        queueCellQuads(cx, cy, cz, container);
        queueLightOverrides(cx, cy, cz, container);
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
        // Block changes already ride notifyBlockUpdate; this is vanilla's "force a
        // re-render" channel (chunk arrivals, tile redraws like BC's redrawBlock).
        // A small redraw of sections Rust holds only needs the cells whose drawn
        // form can move with tile data — a full resend of static geometry is a
        // no-op — and deferring it lets the tile finish applying its data.
        if ((long) (x2 - x1 + 1) * (y2 - y1 + 1) * (z2 - z1 + 1) <= 4 * 4 * 4) {
            boolean allSent = true;
            for (int y = Math.max(0, y1); y <= Math.min(255, y2) && allSent; y++) {
                for (int x = x1; x <= x2 && allSent; x++) {
                    for (int z = z1; z <= z2; z++) {
                        long section = key(x >> 4, y >> 4, z >> 4);
                        if (!sent.contains(section) || dirty.contains(section)) {
                            allSent = false;
                        }
                    }
                }
            }
            if (allSent) {
                for (int y = Math.max(0, y1); y <= Math.min(255, y2); y++) {
                    for (int x = x1; x <= x2; x++) {
                        for (int z = z1; z <= z2; z++) {
                            cursor.setPos(x, y, z);
                            pendingQuads.add(cursor.toLong());
                        }
                    }
                }
                return;
            }
        }
        markSections(x1, y1, z1, x2, y2, z2);
    }

    @Override
    public void notifyBlockUpdate(World worldIn, BlockPos pos, IBlockState oldState, IBlockState newState, int flags) {
        if (pos.getY() < 0 || pos.getY() > 255) {
            return;
        }
        if (oldState == newState) {
            // Same state: a tile entity sync or a forced redraw (BC's redrawBlock
            // notifies with identical states when the client tile's data lands).
            // Extended-state models, tile-driven tints and tile-driven packed
            // light can move with tile data alone; defer the re-bake so the
            // tile fields have settled.
            if (states.hasActualState(newState.getBlock()) || states.customTint(newState)
                    || states.customLight(newState.getBlock())) {
                pendingQuads.add(pos.toLong());
            }
            return;
        }
        sendBlock(pos, newState, true);
        // Neighbours whose look depends on this block (fences connecting, the other half of a
        // door or tall flower, grass under snow) get their actual state refreshed.
        for (EnumFacing side : EnumFacing.VALUES) {
            BlockPos n = pos.offset(side);
            if (n.getY() >= 0 && n.getY() <= 255) {
                IBlockState neighbour = world.getBlockState(n);
                // Extended-state models (a pipe's connections) also re-bake on
                // a neighbour change; sendBlock re-emits the cell quads.
                if (states.hasActualState(neighbour.getBlock())
                        || states.customQuads(states.actual(neighbour, world, n))
                        || states.customTint(neighbour)
                        || states.customLight(neighbour.getBlock())) {
                    sendBlock(n, neighbour, false);
                    // The neighbour's own tile may only update its connections
                    // after this callback (its neighbourChanged or sync packet
                    // runs later); re-bake once it has had a tick to settle.
                    pendingQuads.add(n.toLong());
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
        if (inFlight.containsKey(section)) {
            // The pending blob would overwrite this record; replay after it.
            inFlightFixups.computeIfAbsent(section, s -> new LongArrayList()).add(pos.toLong());
            return;
        }
        // Rust remeshes the section and any neighbour the block touches; unchanged ids are no-ops there.
        IBlockState actual = states.actual(stored, world, pos);
        int id = states.id(actual, feed, world, pos);
        feed.begin(FeedBuffer.TAG_SET_BLOCK, 20).putInt(pos.getX()).putInt(pos.getY()).putInt(pos.getZ()).putInt(id);
        int cell = ((pos.getY() & 15) * 16 + (pos.getZ() & 15)) * 16 + (pos.getX() & 15);
        int tintMask = states.customTintIndex(actual);
        if (tintMask != 0) {
            int count = 0;
            for (int k = 0; k < 16 && (tintMask >>> k) != 0; k++) {
                if ((tintMask >>> k & 1) != 0) {
                    overrideScratch[count * 2] = cell | (k << 12);
                    overrideScratch[count * 2 + 1] = realTint(actual, pos, k);
                    count++;
                }
            }
            feed.begin(FeedBuffer.TAG_TINTS, 20L + 8L * count)
                    .putInt(pos.getX() >> 4).putInt(pos.getY() >> 4).putInt(pos.getZ() >> 4)
                    .putInt(count).putInts(overrideScratch, count * 2);
        }
        if (states.customLight(actual.getBlock()) && packedLight(actual, pos, lightCells, 1)) {
            lightCells[0] = cell;
            feed.begin(FeedBuffer.TAG_LIGHT_OVERRIDES, 52)
                    .putInt(pos.getX() >> 4).putInt(pos.getY() >> 4).putInt(pos.getZ() >> 4)
                    .putInt(1).putInts(lightCells, 8);
        }
        if (states.customQuads(actual)) {
            cellQuadScratch.clear();
            cursor.setPos(pos);
            addCellQuads(actual, ((pos.getY() & 15) * 16 + (pos.getZ() & 15)) * 16 + (pos.getX() & 15), cellQuadScratch);
            writeCellQuads(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4, cellQuadScratch);
            if (markUnsent) {
                // Placement notifications can precede the tile finishing its
                // attach; re-bake once it has had a tick to settle.
                pendingQuads.add(pos.toLong());
            }
        }
    }

    /** The deferred re-bake for positions whose drawn form was still settling.
     * Runs through {@link #sendBlock} so a tile-driven state id or tint moves
     * too, not just the cell quads; {@code markUnsent} stays off to keep it
     * single-shot. Drained to a snapshot: {@code sendBlock} resolves extended
     * states, and a mod can re-entrantly notify from inside them. */
    private void queuePendingQuads() {
        long[] pending = pendingQuads.toLongArray();
        pendingQuads.clear();
        for (long packed : pending) {
            BlockPos pos = BlockPos.fromLong(packed);
            if (pos.getY() >= 0 && pos.getY() <= 255 && world.isBlockLoaded(pos)) {
                sendBlock(pos, world.getBlockState(pos), false);
            }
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
                if (storage != null && storage != Chunk.NULL_BLOCK_STORAGE
                        && lightHashes.get(k) != lightHash(storage)) {
                    queueLight(keyX(k), keyY(k), keyZ(k), storage);
                    // A custom packed-light override can read the light around it
                    // (getCombinedLight + bonus): re-evaluate it with the new light.
                    queueLightOverrides(keyX(k), keyY(k), keyZ(k), storage.getData());
                }
            }
        }
        lightDirty.clear();
    }

    /** Block and sky light of a section, run-length encoded: the nibble arrays are
     * long uniform runs (unlit sections, open sky, the sky-less nether), so the
     * old fixed 4 KiB copy usually lands as a few dozen {@code (value, count)}
     * pairs; Rust expands back to the two 2048-byte halves. */
    private void queueLight(int cx, int cy, int cz, ExtendedBlockStorage storage) {
        lightHashes.put(key(cx, cy, cz), lightHash(storage));
        boolean sky = world.provider.hasSkyLight() && storage.getSkyLight() != null;
        byte[] block = storage.getBlockLight() == null ? null : storage.getBlockLight().getData();
        byte[] skyData = sky ? storage.getSkyLight().getData() : null;
        int blockRuns = rleRuns(block), skyRuns = rleRuns(skyData);
        feed.begin(FeedBuffer.TAG_SECTION_LIGHT, 28L + 2L * (blockRuns + skyRuns))
                .putInt(cx).putInt(cy).putInt(cz).putInt(sky ? 1 : 0)
                .putInt(blockRuns).putInt(skyRuns);
        writeRle(block);
        writeRle(skyData);
    }

    /** Hash of the light each section last sent. Vanilla's relight checks call
     * {@code notifyLightSet} for every write, including darken-then-restore passes
     * that end where they began; those resends are skipped here (Rust ignores
     * them anyway, this saves the encode and the wire). */
    private final Long2LongOpenHashMap lightHashes = new Long2LongOpenHashMap();
    private static final java.lang.invoke.VarHandle LONGS =
            java.lang.invoke.MethodHandles.byteArrayViewVarHandle(long[].class, java.nio.ByteOrder.LITTLE_ENDIAN);

    private static long lightHash(ExtendedBlockStorage storage) {
        long h = 0x9E3779B97F4A7C15L;
        for (net.minecraft.world.chunk.NibbleArray half : new net.minecraft.world.chunk.NibbleArray[] {
                storage.getBlockLight(), storage.getSkyLight()}) {
            h = Long.rotateLeft(h, 29) * 0xBF58476D1CE4E5B9L;
            if (half == null) {
                continue;
            }
            byte[] data = half.getData();
            for (int i = 0; i + 8 <= data.length; i += 8) {
                h = (h ^ (long) LONGS.get(data, i)) * 0x94D049BB133111EBL;
                h ^= h >>> 31;
            }
        }
        // 0 is the map's "never sent" default.
        return h == 0 ? 1 : h;
    }

    /** Number of {@code (length, value)} pairs a {@code long} array encodes to. */
    private static int rleRuns(long[] a) {
        int runs = 0;
        for (int i = 0; i < a.length; ) {
            long v = a[i];
            int j = i + 1;
            while (j < a.length && a[j] == v) {
                j++;
            }
            runs++;
            i = j;
        }
        return runs;
    }

    /** Number of {@code (value, count)} pairs an array encodes to; 0 when absent
     *  (the decoder zero-fills the half). Runs cap at 255 bytes. */
    private static int rleRuns(byte[] a) {
        if (a == null) {
            return 0;
        }
        int runs = 0;
        for (int i = 0; i < a.length; ) {
            byte v = a[i];
            int j = i + 1;
            while (j < a.length && a[j] == v) {
                j++;
            }
            runs += (j - i + 254) / 255;
            i = j;
        }
        return runs;
    }

    private void writeRle(byte[] a) {
        if (a == null) {
            return;
        }
        for (int i = 0; i < a.length; ) {
            byte v = a[i];
            int j = i + 1;
            while (j < a.length && a[j] == v && j - i < 255) {
                j++;
            }
            feed.putByte(v).putByte(j - i);
            i = j;
        }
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
