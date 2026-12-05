/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayDeque;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;

import javax.annotation.Nullable;

import com.rustvulkan.wgpu.WebGPU;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.SoundCategory;
import net.minecraft.util.SoundEvent;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.BitArray;
import net.minecraft.world.EnumSkyBlock;
import net.minecraft.world.IWorldEventListener;
import net.minecraft.world.World;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.Chunk;
import net.minecraft.world.chunk.IBlockStatePalette;
import net.minecraft.world.chunk.NibbleArray;
import net.minecraft.world.chunk.storage.ExtendedBlockStorage;
import com.rustvulkan.mixin.BlockStateContainerAccessor;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.world.ChunkDataEvent;
import net.minecraftforge.event.world.ChunkEvent;
import net.minecraftforge.event.world.WorldEvent;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * GPU-resident mirror of world sections for the compute mesher: one storage
 * buffer of {@value #SLOTS} fixed slots, each holding a section's 4096 raw
 * state ids (u16 pairs in words 0..2047) and 4096 light bytes
 * (sky&lt;&lt;4|block, four per word, in words 2048..3071) exactly as
 * {@code Chunk.getLightFor(EnumSkyBlock, pos)} returns them. Unloaded columns
 * and out-of-world sections upload the same answers an {@code EmptyChunk} or
 * the y-range defaults would give.
 *
 * <p>All slot mutation happens on the gpumesher-compute thread inside
 * {@link GpuMeshCompute}'s batch processing; world-change signals only feed a
 * thread-safe dirty set, consumed first when a slot is (re)ensured so a
 * concurrent change re-marks instead of being lost.</p>
 */
public final class GpuSectionStore implements IWorldEventListener {
    public static final int SLOTS = 8192;
    public static final int SLOT_WORDS = 3072;
    public static final long SLOT_BYTES = SLOT_WORDS * 4L;
    public static final long BUFFER_BYTES = SLOTS * SLOT_BYTES;

    private static final int FLAG_LIGHT_INELIGIBLE = 1;
    private static final int FLAG_UNSUPPORTED = 2;
    private static final int FLAG_NOT_READY = 4;

    private final MemorySegment queue;
    private final MemorySegment buffer;
    private final MemorySegment staging;
    private final int[] words = new int[SLOT_WORDS];
    private final int[] words2 = new int[SLOT_WORDS];

    /** key -> slot index, access-ordered for LRU eviction. Compute thread only. */
    private final Map<Long, Integer> slots = new LinkedHashMap<>(256, 0.75f, true);
    private final int[] slotFlags = new int[SLOTS];
    private final long[] slotHashes = new long[SLOTS];
    private final long[] slotUploadSeq = new long[SLOTS];
    private final Chunk[] slotChunk = new Chunk[SLOTS];
    private final ArrayDeque<Integer> freeSlots = new ArrayDeque<>();
    /** Section keys whose slot the next batch must re-upload. Listeners run on
     * the client thread; only the compute thread mutates {@link #slots}. */
    private final Set<Long> dirty = ConcurrentHashMap.newKeySet();
    private final Set<Long> evictions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean resetRequested = new AtomicBoolean();
    /** Monotonic stamp for every dirty/evict mark. GpuMeshInput.capture records
     * it so prepare can refuse a compile whose snapshot predates a neighbour
     * change that the CPU side of the compile may or may not have seen. */
    private final java.util.concurrent.atomic.AtomicLong changeSeq =
            new java.util.concurrent.atomic.AtomicLong();
    private final Map<Long, Long> markSeq = new ConcurrentHashMap<>();
    /** Slot keys the in-flight batch references; LRU eviction must skip them. */
    private final Set<Long> protectedKeys = new java.util.HashSet<>();
    private volatile World world;
    private boolean loggedUnsupported;
    /** Bounded upload timing for the batchStats audit line (compute thread). */
    private static final java.util.concurrent.atomic.AtomicLong uploadCount =
            new java.util.concurrent.atomic.AtomicLong();
    private static final java.util.concurrent.atomic.AtomicLong uploadNanos =
            new java.util.concurrent.atomic.AtomicLong();
    /** Dev-flag A/B: when set, the first uploads re-run the reference fill and
     * diff it against the fast one. */
    private static final java.util.concurrent.atomic.AtomicInteger storeChecksLeft =
            new java.util.concurrent.atomic.AtomicInteger(16);
    private static volatile boolean storeCheck;

    public GpuSectionStore(MemorySegment queue, MemorySegment buffer, MemorySegment staging) {
        this.queue = queue;
        this.buffer = buffer;
        this.staging = staging;
        MinecraftForge.EVENT_BUS.register(this);
        World existing = Minecraft.getMinecraft().world;
        if (existing != null && existing.isRemote) {
            world = existing;
            existing.addEventListener(this);
        }
        if (System.getProperty("rustvulkan.gpumesher.storecheck") != null) {
            storeCheck = Boolean.getBoolean("rustvulkan.gpumesher.storecheck");
        } else {
            java.io.File file = new java.io.File("rustvulkan-dev.properties");
            if (file.isFile()) {
                java.util.Properties properties = new java.util.Properties();
                try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
                    properties.load(in);
                    storeCheck = Boolean.parseBoolean(
                            properties.getProperty("gpumesher.storecheck", "false"));
                } catch (java.io.IOException ignored) {
                }
            }
        }
    }

    static String uploadStats() {
        long n = uploadCount.get();
        return n == 0 ? "" : String.format(java.util.Locale.ROOT,
                " uploads=%d %.3fms", n, uploadNanos.get() / 1.0e6);
    }

    private static long key(int cx, int cy, int cz) {
        return ((long) (cx & 0x3FFFFFF) << 38) | ((long) (cz & 0x3FFFFFF) << 12) | (cy & 0xFFF);
    }

    private void mark(long k, Set<Long> set) {
        markSeq.put(k, changeSeq.incrementAndGet());
        set.add(k);
    }

    public long changeSeq() {
        return changeSeq.get();
    }

    // ----- Forge events (client thread) ---------------------------------------

    @SubscribeEvent
    public void onWorldLoad(WorldEvent.Load event) {
        if (event.getWorld().isRemote && world == null) {
            world = event.getWorld();
            world.addEventListener(this);
            resetRequested.set(true);
        }
    }

    @SubscribeEvent
    public void onWorldUnload(WorldEvent.Unload event) {
        if (event.getWorld() == world) {
            world.removeEventListener(this);
            world = null;
            resetRequested.set(true);
        }
    }

    @SubscribeEvent
    public void onChunkUnload(ChunkEvent.Unload event) {
        if (event.getWorld() == world) {
            Chunk chunk = event.getChunk();
            for (int cy = 0; cy < 16; cy++) {
                mark(key(chunk.x, cy, chunk.z), evictions);
            }
        }
    }

    @SubscribeEvent
    public void onChunkLoad(ChunkEvent.Load event) {
        if (event.getWorld() == world) {
            Chunk chunk = event.getChunk();
            for (int cy = 0; cy < 16; cy++) {
                mark(key(chunk.x, cy, chunk.z), dirty);
            }
        }
    }

    // Fires on every Chunk.read(), including SPacketChunkData re-reads of an
    // already-loaded chunk, which replace storage arrays without producing a
    // ChunkEvent.Load or block-change notifications.
    @SubscribeEvent
    public void onChunkDataLoad(ChunkDataEvent.Load event) {
        Chunk chunk = event.getChunk();
        if (world != null && chunk.getWorld() == world) {
            for (int cy = 0; cy < 16; cy++) {
                mark(key(chunk.x, cy, chunk.z), dirty);
            }
        }
    }

    // ----- IWorldEventListener ------------------------------------------------

    @Override
    public void markBlockRangeForRenderUpdate(int x1, int y1, int z1, int x2, int y2, int z2) {
        int y0 = Math.max(0, y1 >> 4);
        int y1s = Math.min(15, y2 >> 4);
        for (int cx = x1 >> 4; cx <= x2 >> 4; cx++) {
            for (int cz = z1 >> 4; cz <= z2 >> 4; cz++) {
                for (int cy = y0; cy <= y1s; cy++) {
                    mark(key(cx, cy, cz), dirty);
                }
            }
        }
    }

    @Override
    public void notifyLightSet(BlockPos pos) {
        if (pos.getY() >= 0 && pos.getY() <= 255) {
            mark(key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4), dirty);
        }
    }

    @Override
    public void notifyBlockUpdate(World worldIn, BlockPos pos, IBlockState oldState,
            IBlockState newState, int flags) {
        if (worldIn == world && pos.getY() >= 0 && pos.getY() <= 255) {
            mark(key(pos.getX() >> 4, pos.getY() >> 4, pos.getZ() >> 4), dirty);
        }
    }

    @Override
    public void playSoundToAllNearExcept(EntityPlayer player, SoundEvent sound, SoundCategory category,
            double x, double y, double z, float volume, float pitch) { }

    @Override
    public void playRecord(SoundEvent sound, BlockPos pos) { }

    @Override
    public void spawnParticle(int id, boolean ignoreRange, double x, double y, double z,
            double xSpeed, double ySpeed, double zSpeed, int... parameters) { }

    @Override
    public void spawnParticle(int id, boolean ignoreRange, boolean minimiseLevel, double x, double y,
            double z, double xSpeed, double ySpeed, double zSpeed, int... parameters) { }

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

    // ----- Compute-thread store access -----------------------------------------

    /** Starts a batch: drains pending evictions/resets and clears the
     * eviction-protection set. Must run before any {@link #prepare} of the batch. */
    /** Drops every slot (their halo flags were derived from invalidated facts). */
    public void requestReset() {
        resetRequested.set(true);
    }

    void beginBatch() {
        protectedKeys.clear();
        if (resetRequested.compareAndSet(true, false)) {
            slots.clear();
            dirty.clear();
            evictions.clear();
            markSeq.clear();
            freeSlots.clear();
            for (int i = 0; i < SLOTS; i++) {
                freeSlots.add(i);
                slotFlags[i] = 0;
            }
        }
        for (long k : evictions) {
            Integer slot = slots.remove(k);
            if (slot != null) {
                slotFlags[slot] = 0;
                freeSlots.add(slot);
            }
            dirty.remove(k);
        }
        evictions.clear();
    }

    /** Ensures all 27 neighbour slots of {@code input.origin}'s section are
     * resident, uploading any dirty or missing slot, then writes the slot
     * indices into {@code SEC_NEIGHBORS} plus the hasSkyLight flags word.
     * Returns false when the world is unavailable or a needed slot is marked
     * unsupported/light-ineligible — the section then stays on the CPU mesher. */
    boolean prepare(GpuMeshInput input, GpuMeshTable table) {
        World w = world;
        if (w == null) {
            return false;
        }
        int cx = input.origin.getX() >> 4;
        int cy = input.origin.getY() >> 4;
        int cz = input.origin.getZ() >> 4;
        // The CPU compile reads through the ChunkCache snapshot captured at
        // task-creation; if a column's Chunk object has been swapped since
        // (unload/reload, empty -> populated), the resident data legitimately
        // disagrees — fall back rather than emit divergent geometry.
        net.minecraft.world.chunk.Chunk[][] captured = input.neighborChunks;
        if (captured != null) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (w.getChunk(cx + dx, cz + dz) != captured[dx + 1][dz + 1]) {
                        return false;
                    }
                }
            }
        }
        int n = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    long k = key(cx + dx, cy + dy, cz + dz);
                    // A mark post-dating the capture means the CPU side of the
                    // compile and the store no longer describe the same world
                    // state; the CPU mesher resolves the ambiguity.
                    if (markSeq.getOrDefault(k, -1L) > input.captureSeq) {
                        return false;
                    }
                    int slot = ensure(w, k, cx + dx, cy + dy, cz + dz, table);
                    if (slot < 0 || (slotFlags[slot] & (FLAG_LIGHT_INELIGIBLE | FLAG_UNSUPPORTED | FLAG_NOT_READY)) != 0) {
                        return false;
                    }
                    input.words[GpuMeshInput.SEC_NEIGHBORS + n++] = slot;
                }
            }
        }
        input.words[GpuMeshInput.SEC_NEIGHBORS + 27] = w.provider.hasSkyLight() ? 1 : 0;
        // Recheck after the uploads: a mark landing between the first check
        // and the last upload (e.g. a chunk re-read completing mid-prepare)
        // would leave a slot older than the CPU snapshot.
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    if (markSeq.getOrDefault(key(cx + dx, cy + dy, cz + dz), -1L)
                            > input.captureSeq) {
                        return false;
                    }
                }
            }
        }
        return true;
    }

    private int ensure(World w, long k, int cx, int cy, int cz, GpuMeshTable table) {
        Integer slot = slots.get(k);
        if (slot != null && !dirty.contains(k)) {
            protectedKeys.add(k);
            return slot;
        }
        if (slot != null && protectedKeys.contains(k)) {
            // An earlier section of this batch already reads this slot. All of a
            // batch's uploads land before its single submit, so rewriting the
            // slot now would change that section's input after its capture.
            // Leave it dirty for the next batch; this section uses the CPU.
            return -1;
        }
        dirty.remove(k);
        long seq0 = changeSeq.get();
        long t0 = System.nanoTime();
        int flags = fillFast(w, cx, cy, cz, table, words);
        if ((flags & FLAG_NOT_READY) == 0) {
            // The client thread can rewrite storage arrays (SPacketChunkData
            // re-reads, setBlockState) while populated flags stay true; a fill
            // racing that would upload a torn mix that no later check heals.
            // A second identical read plus an unmoved change counter proves no
            // write interleaved.
            int flags2 = fillFast(w, cx, cy, cz, table, words2);
            if (flags != flags2 || !java.util.Arrays.equals(words, words2)
                    || changeSeq.get() != seq0) {
                flags |= FLAG_NOT_READY;
            }
            if (storeCheck && storeChecksLeft.getAndDecrement() > 0
                    && (flags & FLAG_NOT_READY) == 0) {
                int[] ref = new int[SLOT_WORDS];
                int rflags = fill(w, cx, cy, cz, table, ref);
                if (rflags != flags || !java.util.Arrays.equals(ref, words)) {
                    System.err.println("[gpumesher] storecheck: fast fill differs from "
                            + "chunk-api fill at " + cx + "," + cy + "," + cz
                            + " flags " + flags + "/" + rflags);
                }
            }
        }
        uploadNanos.addAndGet(System.nanoTime() - t0);
        uploadCount.incrementAndGet();
        if (slot == null) {
            slot = allocate();
            slots.put(k, slot);
        }
        slotFlags[slot] = flags;
        if ((flags & FLAG_NOT_READY) != 0) {
            dirty.add(k);
            protectedKeys.add(k);
            return slot;
        }
        slotHashes[slot] = hash(words);
        slotUploadSeq[slot] = seq0;
        slotChunk[slot] = w.getChunk(cx, cz);
        if ((flags & FLAG_UNSUPPORTED) != 0 && !loggedUnsupported) {
            loggedUnsupported = true;
            System.err.println("[gpumesher] resident section store: section " + cx + "," + cy + "," + cz
                    + " has a state id above 65535; affected compiles stay on the CPU mesher");
        }
        MemorySegment.copy(words, 0, staging, ValueLayout.JAVA_INT, 0L, words.length);
        WebGPU.wgpuQueueWriteBuffer(queue, buffer, slot * SLOT_BYTES, staging, SLOT_BYTES);
        protectedKeys.add(k);
        return slot;
    }

    /** Least-recently-used slot not referenced by the current batch; all
     * SLOTS are free initially so eviction only runs once the map is full. */
    private int allocate() {
        if (!freeSlots.isEmpty()) {
            return freeSlots.removeFirst();
        }
        var it = slots.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<Long, Integer> e = it.next();
            if (protectedKeys.contains(e.getKey())) {
                continue;
            }
            it.remove();
            int slot = e.getValue();
            slotFlags[slot] = 0;
            dirty.remove(e.getKey());
            return slot;
        }
        throw new IllegalStateException("section store exhausted with "
                + protectedKeys.size() + " protected slots");
    }

    /** Fills {@code out} for one section and returns its flag bits. States
     * are the raw registry ids; light bytes are exactly
     * {@code chunk.getLightFor(SKY/BLOCK, pos)} including null-storage canSeeSky
     * fallback. Out-of-world sections take the EmptyChunk answer (air, sky 15,
     * block 0) — matching what ChunkCache would return for those positions. */
    private int fill(World w, int cx, int cy, int cz, GpuMeshTable table, int[] out) {
        java.util.Arrays.fill(out, 0);
        if (cy < 0 || cy > 15) {
            java.util.Arrays.fill(out, 2048, SLOT_WORDS, 0xF0F0F0F0);
            return 0;
        }
        int flags = 0;
        Chunk chunk = w.getChunk(cx, cz);
        // SPacketChunkData puts the Chunk in the provider before read() fills
        // the storage arrays; a concurrent fill would upload half-populated
        // data. The populated flags only flip at the end of read(), so an
        // unfinished column is bounced back to the CPU mesher and stays dirty
        // for a later retry.
        if (!chunk.isEmpty() && !(chunk.isTerrainPopulated() && chunk.isLightPopulated())) {
            return FLAG_NOT_READY;
        }
        java.util.HashSet<GpuMeshTable.Facts> checked = new java.util.HashSet<>();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        int baseX = cx << 4;
        int baseY = cy << 4;
        int baseZ = cz << 4;
        for (int y = 0; y < 16; y++) {
            for (int z = 0; z < 16; z++) {
                for (int x = 0; x < 16; x++) {
                    int i = x + 16 * (z + 16 * y);
                    pos.setPos(baseX + x, baseY + y, baseZ + z);
                    IBlockState state = chunk.getBlockState(pos);
                    int id = Block.getStateId(state);
                    if (id >= 65536) {
                        flags |= FLAG_UNSUPPORTED;
                    } else {
                        GpuMeshTable.Facts facts = table.facts(state);
                        if (checked.add(facts)
                                && GpuMeshTable.haloIneligibilityReason(facts) != null) {
                            flags |= FLAG_LIGHT_INELIGIBLE;
                        }
                    }
                    out[i >> 1] |= id << ((i & 1) << 4);
                    int sky = chunk.getLightFor(EnumSkyBlock.SKY, pos);
                    int block = chunk.getLightFor(EnumSkyBlock.BLOCK, pos);
                    out[2048 + (i >> 2)] |= ((sky & 15) << 4 | (block & 15)) << ((i & 3) << 3);
                }
            }
        }
        return flags;
    }

    /** Same output as {@link #fill} but reads the storage arrays directly —
     * palette index longs + light nibbles — instead of 4096 chunk calls per
     * fill, which runs twice per upload on the compute thread while all
     * workers wait. Anything unusual (unloaded column, missing or all-empty
     * storage, zero-bit container handled below) delegates to the reference
     * path. */
    private int fillFast(World w, int cx, int cy, int cz, GpuMeshTable table, int[] out) {
        java.util.Arrays.fill(out, 0);
        if (cy < 0 || cy > 15) {
            java.util.Arrays.fill(out, 2048, SLOT_WORDS, 0xF0F0F0F0);
            return 0;
        }
        int flags = 0;
        Chunk chunk = w.getChunk(cx, cz);
        if (!chunk.isEmpty() && !(chunk.isTerrainPopulated() && chunk.isLightPopulated())) {
            return FLAG_NOT_READY;
        }
        ExtendedBlockStorage[] storages = chunk.getBlockStorageArray();
        if (storages == null || cy >= storages.length) {
            return fill(w, cx, cy, cz, table, out);
        }
        ExtendedBlockStorage storage = storages[cy];
        // The NULL_BLOCK_STORAGE sentinel and any storage without nibbles take
        // the canSeeSky branch of Chunk.getLightFor, which this path does not
        // model; the reference fill covers them (rare).
        if (storage == null
                || (storage.isEmpty() && storage.getSkyLight() == null
                        && storage.getBlockLight() == null)) {
            return fill(w, cx, cy, cz, table, out);
        }
        BlockStateContainer container = storage.getData();
        BitArray packed = ((BlockStateContainerAccessor) container).getRvStorage();
        IBlockStatePalette palette = ((BlockStateContainerAccessor) container).getRvPalette();
        int bits = ((BlockStateContainerAccessor) container).getRvBits();
        if (bits <= 0 || packed == null || palette == null) {
            return fill(w, cx, cy, cz, table, out);
        }
        java.util.HashSet<GpuMeshTable.Facts> checked = new java.util.HashSet<>();
        int[] paletteIds = new int[1 << bits];
        java.util.Arrays.fill(paletteIds, -1);
        NibbleArray skyNibble = w.provider.hasSkyLight() ? storage.getSkyLight() : null;
        byte[] skyData = skyNibble == null ? null : skyNibble.getData();
        NibbleArray blockNibble = storage.getBlockLight();
        byte[] blockData = blockNibble == null ? null : blockNibble.getData();
        for (int i = 0; i < 4096; i++) {
            int v = packed.getAt(i);
            int id = paletteIds[v];
            if (id < 0) {
                IBlockState state = palette.getBlockState(v);
                id = Block.getStateId(state);
                if (id >= 65536) {
                    flags |= FLAG_UNSUPPORTED;
                } else {
                    GpuMeshTable.Facts facts = table.facts(state);
                    if (checked.add(facts)
                            && GpuMeshTable.haloIneligibilityReason(facts) != null) {
                        flags |= FLAG_LIGHT_INELIGIBLE;
                    }
                }
                paletteIds[v] = id;
            }
            out[i >> 1] |= id << ((i & 1) << 4);
            int sky = skyData == null ? 0 : (skyData[i >> 1] >> ((i & 1) << 2)) & 15;
            int block = blockData == null ? 0 : (blockData[i >> 1] >> ((i & 1) << 2)) & 15;
            out[2048 + (i >> 2)] |= (sky << 4 | block) << ((i & 3) << 3);
        }
        return flags;
    }

    /** Mismatch diagnostic: re-reads every neighbour section from the current
     * world, compares its content hash with the hash recorded at upload, and
     * diffs every cell's stored state/light against the CPU compile's
     * SectionWorld view. A differing fresh hash means the world (or the
     * store's view of it) moved since upload; a {@code cpu} diff count > 0
     * means the resident values themselves disagree with what the CPU read;
     * all-zero points at a shader/logic bug. */
    String verifyAgainstWorld(GpuMeshInput input, GpuMeshTable table, com.rustvulkan.SectionWorld cpuWorld) {
        World w = world;
        if (w == null) {
            return " storeWorld=null";
        }
        int cx = input.origin.getX() >> 4;
        int cy = input.origin.getY() >> 4;
        int cz = input.origin.getZ() >> 4;
        int[][] fresh27 = new int[27][];
        StringBuilder stale = new StringBuilder();
        int n = 0;
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int word = input.words[GpuMeshInput.SEC_NEIGHBORS + n];
                    // Runs on a chunk worker: use the slot recorded in the input
                    // rather than touching the compute-thread-owned slot map.
                    fresh27[n] = new int[SLOT_WORDS];
                    fill(w, cx + dx, cy + dy, cz + dz, table, fresh27[n]);
                    n++;
                    if (word < 0 || word >= SLOTS) {
                        stale.append(' ').append(dx).append(',').append(dy).append(',')
                                .append(dz).append(":noslot");
                    } else if (hash(fresh27[n - 1]) != slotHashes[word]) {
                        stale.append(' ').append(dx).append(',').append(dy).append(',')
                                .append(dz).append(":STALE");
                    }
                    long ms = markSeq.getOrDefault(key(cx + dx, cy + dy, cz + dz), -1L);
                    if (ms > input.captureSeq) {
                        stale.append(' ').append(dx).append(',').append(dy).append(',')
                                .append(dz).append(":postMark");
                    }
                    if (word >= 0 && word < SLOTS
                            && slotUploadSeq[word] < ms) {
                        stale.append(' ').append(dx).append(',').append(dy).append(',')
                                .append(dz).append(":markedAfterUpload");
                    }
                    if (word >= 0 && word < SLOTS) {
                        Chunk now = w.getChunk(cx + dx, cz + dz);
                        if (now != slotChunk[word]
                                || (cy + dy >= 0 && cy + dy <= 15
                                        && now.getBlockStorageArray() != null
                                        && now.getBlockStorageArray().length > cy + dy
                                        && now.getBlockStorageArray()[cy + dy] == null)) {
                            stale.append(' ').append(dx).append(',').append(dy).append(',')
                                    .append(dz).append(now == slotChunk[word]
                                            ? ":nullStorage" : ":chunkReplaced");
                        }
                    }
                }
            }
        }
        // Simulate the shader's world_combined for every position the halo can
        // touch (-1..16 per axis, ly up to 17) and diff against the CPU view.
        boolean skyLight = w.provider.hasSkyLight();
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        StringBuilder sb = new StringBuilder();
        int diffs = 0;
        for (int ly = -1; ly <= 17; ly++) {
            for (int lz = -1; lz <= 16; lz++) {
                for (int lx = -1; lx <= 16; lx++) {
                    pos.setPos(input.origin.getX() + lx, input.origin.getY() + ly,
                            input.origin.getZ() + lz);
                    int cpu = cpuWorld.getCombinedLight(pos, 0);
                    int gpu = ext(true, input, fresh27, skyLight, lx, ly, lz, table) << 20
                            | ext(false, input, fresh27, skyLight, lx, ly, lz, table) << 4;
                    if (cpu != gpu && diffs++ < 8) {
                        sb.append(" combDiff@").append(lx).append(',').append(ly).append(',')
                                .append(lz).append(" cpu=0x").append(Integer.toHexString(cpu))
                                .append(" gpu=0x").append(Integer.toHexString(gpu));
                    }
                }
            }
        }
        sb.append(" combDiffTotal=").append(diffs);
        int stateDiffs = 0;
        for (int ly = -1; ly <= 16; ly++) {
            for (int lz = -1; lz <= 16; lz++) {
                for (int lx = -1; lx <= 16; lx++) {
                    pos.setPos(input.origin.getX() + lx, input.origin.getY() + ly,
                            input.origin.getZ() + lz);
                    int cpuId = Block.getStateId(cpuWorld.getBlockState(pos));
                    int si = (lx >> 4) + 1 + 3 * ((lz >> 4) + 1) + 9 * ((ly >> 4) + 1);
                    int i = (lx & 15) + 16 * ((lz & 15) + 16 * (ly & 15));
                    int gpuId = (fresh27[si][i >> 1] >>> ((i & 1) << 4)) & 0xffff;
                    if (cpuId != gpuId && stateDiffs++ < 8) {
                        sb.append(" stateDiff@").append(lx).append(',').append(ly).append(',')
                                .append(lz).append(" cpu=").append(cpuId).append(" gpu=").append(gpuId);
                    }
                }
            }
        }
        sb.append(" stateDiffTotal=").append(stateDiffs);
        int cullDiffs = 0;
        for (int ly = 0; ly < 16; ly++) {
            for (int lz = 0; lz < 16; lz++) {
                for (int lx = 0; lx < 16; lx++) {
                    pos.setPos(input.origin.getX() + lx, input.origin.getY() + ly,
                            input.origin.getZ() + lz);
                    IBlockState cellState = cpuWorld.getBlockState(pos);
                    GpuMeshTable.Facts f = table.facts(cellState);
                    int rid = Block.getStateId(cellState);
                    for (int side = 0; side < 6; side++) {
                        EnumFacing facing = EnumFacing.values()[side];
                        int nx = lx + facing.getXOffset();
                        int ny = ly + facing.getYOffset();
                        int nz = lz + facing.getZOffset();
                        int si = (nx >> 4) + 1 + 3 * ((nz >> 4) + 1) + 9 * ((ny >> 4) + 1);
                        if (si < 0 || si >= 27) {
                            continue;
                        }
                        int ci = (nx & 15) + 16 * ((nz & 15) + 16 * (ny & 15));
                        int nid = (fresh27[si][ci >> 1] >>> ((ci & 1) << 4)) & 0xffff;
                        GpuMeshTable.Facts nf = table.facts(Block.getStateById(nid));
                        boolean gpu;
                        if ((f.classBits & 2) != 0) {
                            gpu = true;
                        } else {
                            gpu = true;
                            if ((f.classBits & 4) != 0) {
                                if (side == 1) {
                                    gpu = true;
                                } else if ((nf.classBits & 4) != 0
                                        && nf.bbox[4] >= f.bbox[4]) {
                                    gpu = false;
                                }
                            }
                            if (gpu && (f.classBits & 8) != 0 && (f.layerMask & 2) == 0
                                    && nid == rid) {
                                gpu = false;
                            }
                            if (gpu) {
                                int axis = facing.getAxis().ordinal();
                                if ((side & 1) == 0 ? f.bbox[axis] > 0.0f
                                        : f.bbox[3 + axis] < 1.0f) {
                                    gpu = true;
                                } else {
                                    gpu = !nf.opaqueCube;
                                }
                            }
                        }
                        boolean cpu = cellState.shouldSideBeRendered(cpuWorld, pos, facing);
                        if (cpu != gpu && cullDiffs++ < 8) {
                            pos.setPos(input.origin.getX() + nx, input.origin.getY() + ny,
                                    input.origin.getZ() + nz);
                            IBlockState ns = cpuWorld.getBlockState(pos);
                            sb.append(" cullDiff@").append(lx).append(',').append(ly)
                                    .append(',').append(lz).append(" side=").append(side)
                                    .append(" cpu=").append(cpu).append(" gpu=").append(gpu)
                                    .append(" cell=").append(cellState.getBlock().getRegistryName())
                                    .append(':').append(rid).append(" cb=").append(f.classBits)
                                    .append(" opq=").append(f.opaqueCube)
                                    .append(" lm=").append(f.layerMask)
                                    .append(" ngb=").append(ns.getBlock().getRegistryName())
                                    .append(':').append(Block.getStateId(ns))
                                    .append('/').append(nid)
                                    .append(" ncb=").append(nf.classBits)
                                    .append(" nopq=").append(nf.opaqueCube);
                        }
                    }
                }
            }
        }
        sb.append(" cullDiffTotal=").append(cullDiffs);
        if (stale.length() > 0) {
            sb.append(" stale:").append(stale);
        }
        return sb.toString();
    }

    /** Host-side port of the shader's raw_light/light_ext on freshly filled
     * slot data — used only by the mismatch diagnostic. */
    private int ext(boolean sky, GpuMeshInput input, int[][] fresh27, boolean skyLight,
            int lx, int ly, int lz, GpuMeshTable table) {
        if (sky && !skyLight) {
            return 0;
        }
        int wy = input.origin.getY() + ly;
        if (wy < 0 || wy >= 256) {
            return sky ? 15 : 0;
        }
        int si = (lx >> 4) + 1 + 3 * ((lz >> 4) + 1) + 9 * ((ly >> 4) + 1);
        int i = (lx & 15) + 16 * ((lz & 15) + 16 * (ly & 15));
        int[] sec = fresh27[si];
        if ((tableFacts(sec, i, table).classBits & GpuMeshTable.CLASS_NEIGHBOR_BRIGHT) != 0) {
            int l = 0;
            for (EnumFacing f : EnumFacing.values()) {
                int nlx = lx + f.getXOffset();
                int nly = ly + f.getYOffset();
                int nlz = lz + f.getZOffset();
                int nwy = input.origin.getY() + nly;
                if (nwy < 0 || nwy >= 256) {
                    l = Math.max(l, sky ? 15 : 0);
                } else {
                    int ni = (nlx >> 4) + 1 + 3 * ((nlz >> 4) + 1) + 9 * ((nly >> 4) + 1);
                    int[] nsec = fresh27[ni];
                    int ci = (nlx & 15) + 16 * ((nlz & 15) + 16 * (nly & 15));
                    int b = (nsec[2048 + (ci >> 2)] >>> ((ci & 3) << 3)) & 0xff;
                    l = Math.max(l, sky ? b >> 4 : b & 15);
                }
                if (l >= 15) {
                    return l;
                }
            }
            return l;
        }
        int b = (sec[2048 + (i >> 2)] >>> ((i & 3) << 3)) & 0xff;
        return sky ? b >> 4 : b & 15;
    }

    private static GpuMeshTable.Facts tableFacts(int[] sec, int i, GpuMeshTable table) {
        int id = (sec[i >> 1] >>> ((i & 1) << 4)) & 0xffff;
        return table.facts(Block.getStateById(id));
    }

    private static long hash(int[] w) {
        long h = 0x9E3779B97F4A7C15L;
        for (int v : w) {
            h = (h ^ v) * 0xBF58476D1CE4E5B9L;
            h ^= h >>> 31;
        }
        return h == 0 ? 1 : h;
    }
}
