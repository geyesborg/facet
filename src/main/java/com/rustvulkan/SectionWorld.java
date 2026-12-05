/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import javax.annotation.Nullable;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockMagma;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.state.IBlockState;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

/**
 * Per-section {@link IBlockAccess} view used by {@code JavaMesher}: identical
 * answers to the {@link ChunkCache} it wraps, but block states, combined light
 * and biomes inside an 18³ halo around the section come from flat arrays
 * filled lazily, instead of a chunk-array + chunk lookup per query. Vanilla's
 * mesher re-reads the same neighbour positions many times per cell (face
 * culling, ambient occlusion corners, light propagation); those reads collapse
 * to array hits here. Positions outside the halo delegate untouched, so mods
 * querying far away behave exactly as before.
 *
 * <p>Not thread-safe; one instance per chunk compile on its worker thread.
 */
public final class SectionWorld implements IBlockAccess {
    private static final int RADIUS = 1;
    private static final int SIZE = 16 + 2 * RADIUS; // 18

    private final ChunkCache delegate;
    private final int minX, minZ;
    private final int baseY;   // unclipped halo bottom (origin.y - 1)
    private final int minY, maxY; // cached() y range, clipped to the world
    private final IBlockState[] states = new IBlockState[SIZE * SIZE * SIZE];
    private final int[] light = new int[SIZE * SIZE * SIZE];
    private final Biome[] biomes = new Biome[SIZE * SIZE];

    // Derived per-position light data for JavaMesher's smooth-AO light
    // matrix, computed lazily on first query: each slot's
    // getPackedLightmapCoords / getLightOpacity / getAmbientOcclusionLightValue
    // is a pure function of (state at pos, cached light), and vanilla asks for
    // the same positions from every adjacent cell (~8x reuse). Allocated only
    // when a smooth-path cell actually needs it.
    // lightData[i] = (packedLightmapCoords << 1) | (getLightOpacity < 15), -1 = unset.
    private int[] lightData;
    private float[] aoData;
    private static final java.util.concurrent.ConcurrentHashMap<Class<?>, Integer> LIGHT_KINDS =
            new java.util.concurrent.ConcurrentHashMap<>();
    private static final int LIGHT_SLOW = 0;
    private static final int LIGHT_DEFAULT = 1;
    private static final int LIGHT_LIQUID = 2;
    private static final int LIGHT_CONSTANT = 3;
    private final BlockPos.MutableBlockPos volumePos = new BlockPos.MutableBlockPos();

    /** The exact Chunk objects the delegate ChunkCache captured, indexed
     * {@code [chunkX offset][chunkZ offset]} from its own origin. Resident-mode
     * GPU compile verification compares them with live lookups. */
    public net.minecraft.world.chunk.Chunk[][] cacheChunkArray() {
        return ((com.rustvulkan.mixin.ChunkCacheBridge) delegate).rvChunkArray();
    }

    public int cacheChunkX() {
        return ((com.rustvulkan.mixin.ChunkCacheBridge) delegate).rvChunkX();
    }

    public int cacheChunkZ() {
        return ((com.rustvulkan.mixin.ChunkCacheBridge) delegate).rvChunkZ();
    }

    /** Store change stamp taken at construction — the earliest world read for
     * a section compile, so GpuMeshInput.captureSeq can order the CPU snapshot
     * against store marks. -1 when no resident store exists. */
    public final long worldSeq;

    public SectionWorld(ChunkCache delegate, BlockPos sectionOrigin) {
        this.worldSeq = com.rustvulkan.javagpu.GpuMeshCompute.storeChangeSeq();
        this.delegate = delegate;
        this.minX = sectionOrigin.getX() - RADIUS;
        this.minZ = sectionOrigin.getZ() - RADIUS;
        this.baseY = sectionOrigin.getY() - RADIUS;
        this.minY = Math.max(0, baseY);
        this.maxY = Math.min(255, baseY + SIZE - 1);
        java.util.Arrays.fill(light, -1);
    }

    private boolean cached(BlockPos pos) {
        return pos.getX() >= minX && pos.getX() < minX + SIZE
                && pos.getZ() >= minZ && pos.getZ() < minZ + SIZE
                && pos.getY() >= minY && pos.getY() <= maxY;
    }

    // Halo y is clipped at 0 for caching but the slot keeps the unclipped base.
    private int slot(BlockPos pos) {
        int x = pos.getX() - minX;
        int z = pos.getZ() - minZ;
        int y = pos.getY() - baseY;
        return x + SIZE * (z + SIZE * y);
    }

    @Override
    public IBlockState getBlockState(BlockPos pos) {
        if (!cached(pos)) {
            return delegate.getBlockState(pos);
        }
        int i = slot(pos);
        IBlockState state = states[i];
        if (state == null) {
            state = delegate.getBlockState(pos);
            states[i] = state;
        }
        return state;
    }

    @Override
    public int getCombinedLight(BlockPos pos, int lightValue) {
        if (!cached(pos)) {
            return delegate.getCombinedLight(pos, lightValue);
        }
        int i = slot(pos);
        int packed = light[i];
        if (packed < 0) {
            // sky<<20 | block<<4 with lightValue=0 gives the raw components.
            packed = delegate.getCombinedLight(pos, 0);
            light[i] = packed;
        }
        int sky = packed >>> 20;
        int block = (packed >>> 4) & 0xFFF;
        if (block < lightValue) {
            block = lightValue;
        }
        return sky << 20 | block << 4;
    }

    private void allocLightData() {
        if (lightData == null) {
            lightData = new int[SIZE * SIZE * SIZE];
            aoData = new float[SIZE * SIZE * SIZE];
            java.util.Arrays.fill(lightData, -1);
        }
    }

    private void ensureLightData(int i, BlockPos pos) {
        allocLightData();
        if (lightData[i] < 0) {
            IBlockState s = getBlockState(pos);
            int packed = packedLight(s, pos.getX(), pos.getY(), pos.getZ());
            lightData[i] = (packed << 1) | (s.getLightOpacity(this, pos) < 15 ? 1 : 0);
            aoData[i] = s.getAmbientOcclusionLightValue();
        }
    }

    /** Vanilla has only three small overrides of Block.getPackedLightmapCoords:
     * liquids max this/up, magma is constant, and stairs delegate to their model
     * state. Classifying the declaring method once lets the halo fill use the
     * cached combined-light arrays directly for the overwhelmingly common
     * unoverridden implementation while unknown/modded overrides still run the
     * exact Java method. */
    private static int lightKind(IBlockState state) {
        Class<?> type = state.getBlock().getClass();
        Integer cached = LIGHT_KINDS.get(type);
        if (cached != null) {
            return cached;
        }
        int kind = LIGHT_SLOW;
        try {
            Class<?> declaring = type.getMethod("getPackedLightmapCoords", IBlockState.class,
                    IBlockAccess.class, BlockPos.class).getDeclaringClass();
            if (declaring == Block.class) {
                kind = LIGHT_DEFAULT;
            } else if (declaring == BlockLiquid.class) {
                kind = LIGHT_LIQUID;
            } else if (declaring == BlockMagma.class) {
                kind = LIGHT_CONSTANT;
            }
        } catch (ReflectiveOperationException ignored) {
        }
        LIGHT_KINDS.put(type, kind);
        return kind;
    }

    private int packedLight(IBlockState state, int x, int y, int z) {
        int kind = lightKind(state);
        if (kind == LIGHT_CONSTANT) {
            return 15728880;
        }
        volumePos.setPos(x, y, z);
        if (kind == LIGHT_LIQUID) {
            int here = getCombinedLight(volumePos, 0);
            volumePos.setPos(x, y + 1, z);
            int up = getCombinedLight(volumePos, 0);
            int blockHere = here & 0xff;
            int blockUp = up & 0xff;
            int skyHere = here >> 16 & 0xff;
            int skyUp = up >> 16 & 0xff;
            return (Math.max(blockHere, blockUp)) | (Math.max(skyHere, skyUp) << 16);
        }
        if (kind != LIGHT_DEFAULT) {
            return state.getPackedLightmapCoords(this, volumePos);
        }
        int packed = getCombinedLight(volumePos, state.getLightValue());
        if (packed == 0 && state.getBlock() instanceof BlockSlab) {
            volumePos.setPos(x, y - 1, z);
            IBlockState down = getBlockState(volumePos);
            return getCombinedLight(volumePos, down.getLightValue(this, volumePos));
        }
        return packed;
    }

    /** Memoized {@code state.getPackedLightmapCoords(world, pos)} for the
     * state at {@code pos} — the light-matrix call pattern. */
    public int lightPacked(BlockPos pos) {
        if (!cached(pos)) {
            return getBlockState(pos).getPackedLightmapCoords(this, pos);
        }
        int i = slot(pos);
        ensureLightData(i, pos);
        return lightData[i] >>> 1;
    }

    /** Memoized {@code state.getLightOpacity(world, pos) < 15} (1/0). */
    public int lightOpaque(BlockPos pos) {
        if (!cached(pos)) {
            return getBlockState(pos).getLightOpacity(this, pos) < 15 ? 1 : 0;
        }
        int i = slot(pos);
        ensureLightData(i, pos);
        return lightData[i] & 1;
    }

    /** Memoized {@code state.getAmbientOcclusionLightValue()}. */
    public float lightAo(BlockPos pos) {
        if (!cached(pos)) {
            return getBlockState(pos).getAmbientOcclusionLightValue();
        }
        int i = slot(pos);
        ensureLightData(i, pos);
        return aoData[i];
    }

    /** Stride of one z step in the light-data arrays (x stride is 1). */
    public static final int STRIDE_Z = SIZE;
    /** Stride of one y step in the light-data arrays. */
    public static final int STRIDE_Y = SIZE * SIZE;

    /**
     * Fills the 3x3x3 light volume centred on (cx,cy,cz) for direct array
     * reads. Returns the slot of the (cx-1,cy-1,cz-1) corner when the whole
     * volume is inside the cached halo, or -1 when any of it is outside
     * (world-border y clipping) and the caller must use the per-position
     * accessors instead. After a non-negative return the entries
     * {@code base + x + z*STRIDE_Z + y*STRIDE_Y} (x,y,z in 0..2) of
     * {@link #lightDataArray}/{@link #aoDataArray} are populated.
     *
     * <p>The light matrix of every smooth-AO cell reads exactly this volume,
     * and adjacent cells overlap heavily — filling it here once per position
     * replaces the per-access bounds/slot/null re-computation the individual
     * accessors do three times per position.
     */
    public int fillLightVolume(int cx, int cy, int cz) {
        if (cx - 1 < minX || cx + 1 >= minX + SIZE
                || cz - 1 < minZ || cz + 1 >= minZ + SIZE
                || cy - 1 < minY || cy + 1 > maxY) {
            return -1;
        }
        allocLightData();
        int bx = cx - 1 - minX;
        int bz = cz - 1 - minZ;
        int by = cy - 1 - baseY;
        int base = bx + SIZE * (bz + SIZE * by);
        BlockPos.MutableBlockPos mp = this.volumePos;
        for (int y = 0; y <= 2; y++) {
            for (int z = 0; z <= 2; z++) {
                int row = base + y * STRIDE_Y + z * STRIDE_Z;
                for (int x = 0; x <= 2; x++) {
                    int i = row + x;
                    if (lightData[i] < 0) {
                        mp.setPos(cx + x - 1, cy + y - 1, cz + z - 1);
                        IBlockState s = getBlockState(mp);
                        int packed = packedLight(s, mp.getX(), mp.getY(), mp.getZ());
                        lightData[i] = (packed << 1) | (s.getLightOpacity(this, mp) < 15 ? 1 : 0);
                        aoData[i] = s.getAmbientOcclusionLightValue();
                    }
                }
            }
        }
        return base;
    }

    /** Capture-only: fill every halo slot, including positions no smooth-path
     * cell ever queried (the flat-lighting path reads neighbor light directly).
     * Positions outside the cached range delegate exactly like the accessors. */
    public void fillAllLightData() {
        allocLightData();
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int y = 0; y < SIZE; y++) {
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int i = x + SIZE * (z + SIZE * y);
                    if (lightData[i] < 0) {
                        mp.setPos(minX + x, baseY + y, minZ + z);
                        IBlockState s = getBlockState(mp);
                        int packed = packedLight(s, mp.getX(), mp.getY(), mp.getZ());
                        lightData[i] = (packed << 1) | (s.getLightOpacity(this, mp) < 15 ? 1 : 0);
                        aoData[i] = s.getAmbientOcclusionLightValue();
                    }
                }
            }
        }
    }

    /** Bulk-copies the halo's raw state ids and zero-light combined values in
     * shader slot order. This is the same data the per-position accessors
     * return, but avoids 5,832 mutable-position calls in every GPU input pack. */
    public void exportHalo(int[] rawOut, int rawOffset, int[] combinedOut, int combinedOffset) {
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int y = 0; y < SIZE; y++) {
            int wy = baseY + y;
            boolean cachedY = wy >= minY && wy <= maxY;
            for (int z = 0; z < SIZE; z++) {
                for (int x = 0; x < SIZE; x++) {
                    int i = x + SIZE * (z + SIZE * y);
                    if (cachedY) {
                        IBlockState state = states[i];
                        if (state == null) {
                            mp.setPos(minX + x, wy, minZ + z);
                            state = getBlockState(mp);
                        }
                        rawOut[rawOffset + i] = net.minecraft.block.Block.getStateId(state);
                        int packed = light[i];
                        if (packed < 0) {
                            mp.setPos(minX + x, wy, minZ + z);
                            packed = getCombinedLight(mp, 0);
                        }
                        combinedOut[combinedOffset + i] = packed;
                    } else {
                        mp.setPos(minX + x, wy, minZ + z);
                        rawOut[rawOffset + i] = net.minecraft.block.Block.getStateId(delegate.getBlockState(mp));
                        combinedOut[combinedOffset + i] = delegate.getCombinedLight(mp, 0);
                    }
                }
            }
        }
    }

    /** Raw light-data array; valid entries only after {@link #fillLightVolume}. */
    public int[] lightDataArray() {
        return lightData;
    }

    /** Raw AO array; valid entries only after {@link #fillLightVolume}. */
    public float[] aoDataArray() {
        return aoData;
    }

    @Override
    public boolean isAirBlock(BlockPos pos) {
        IBlockState state = getBlockState(pos);
        return state.getBlock().isAir(state, this, pos);
    }

    @Override
    public Biome getBiome(BlockPos pos) {
        if (!cached(pos)) {
            return delegate.getBiome(pos);
        }
        int x = pos.getX() - minX;
        int z = pos.getZ() - minZ;
        int i = x + SIZE * z;
        Biome biome = biomes[i];
        if (biome == null) {
            biome = delegate.getBiome(pos);
            biomes[i] = biome;
        }
        return biome;
    }

    @Override
    public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean fallback) {
        if (pos.getY() < 0 || pos.getY() >= 256 || !cached(pos)) {
            return delegate.isSideSolid(pos, side, fallback);
        }
        IBlockState state = getBlockState(pos);
        return state.getBlock().isSideSolid(state, this, pos, side);
    }

    @Override
    public int getStrongPower(BlockPos pos, EnumFacing direction) {
        return getBlockState(pos).getStrongPower(this, pos, direction);
    }

    @Nullable
    @Override
    public TileEntity getTileEntity(BlockPos pos) {
        return delegate.getTileEntity(pos);
    }

    @Override
    public WorldType getWorldType() {
        return delegate.getWorldType();
    }
}
