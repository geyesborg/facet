package org.soutalab.celtium.forge.terrain;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.chunk.Chunk;

import java.util.Arrays;

/**
 * Fills a {@link WorldSectionSnapshot} from the live world: block states as table ids, block
 * and sky light, resolved tint colours, and - when the Fluidlogged API is present - the logged
 * fluids of the section's own cells. This is the only terrain-lane class that reads the world;
 * everything downstream works on the snapshot's flat arrays.
 * <p>
 * Tint resolution: when the face table says a state takes a tint, the colour is resolved here,
 * once per (column, state) per fill and cached for the column's other cells - the client's block
 * colour handlers first (they cover biome grass/foliage/water and every modded handler), with
 * the biome's grass colour as the fallback when a handler answers "no tint" for a state the
 * model marks as tinted. Liquid states resolve through {@link #resolveLiquidTint} instead:
 * vanilla's fluid renderer applies the handlers to fluids unconditionally (keyed by block,
 * never by model tint index - a liquid's model quads carry none), so a liquid is resolved
 * whether or not its model marks it, and a handler answering "no tint" means no tint, not
 * the grass fallback. Liquid resolutions stay outside the (column, state) cache: the cache
 * holds only resolutions established as pure functions of (column, state).
 */
public final class ForgeSectionScanner {
    private ForgeSectionScanner() {
    }

    // The resolveTint share of the scan (G2-30's added instruments): fill accumulates the
    // tint resolutions of one section into locals and publishes them here at the end, so
    // the cell loop pays two clock reads per actual resolution (a P1-1 cache miss) and
    // no bracket calls at all. The driver drains both totals when it prints its
    // setup-statistics window.
    private static long tintNanosTotal;
    private static long tintCellsTotal;

    /** {@return the tint-resolution nanoseconds accumulated since the last drain}, resetting the total. */
    static long drainTintNanos() {
        long value = tintNanosTotal;
        tintNanosTotal = 0L;
        return value;
    }

    /** {@return the tinted cells resolved since the last drain}, resetting the total. */
    static long drainTintCells() {
        long value = tintCellsTotal;
        tintCellsTotal = 0L;
        return value;
    }

    // D11-b P1-4: the fill's working set, reused across fills instead of allocated per
    // section. Fills run on the render thread only (the driver's setup pass), so the
    // statics are single-owner; the chunk-shaped arrays are re-nulled at the head of
    // every fill before they are repopulated for the new section's neighbourhood.
    private static final net.minecraft.world.chunk.storage.ExtendedBlockStorage[][][] STORAGES =
            new net.minecraft.world.chunk.storage.ExtendedBlockStorage[3][3][3];
    private static final byte[][][][] SKY_LIGHT_DATA = new byte[3][3][3][];
    private static final byte[][][][] BLOCK_LIGHT_DATA = new byte[3][3][3][];
    private static final Chunk[][] CHUNKS = new Chunk[3][3];
    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    // D11-b P1-1: the tint column cache. Biome colours (grass, foliage, water) are a
    // function of the world column (wx, wz), so a section's 18x18 columns resolve each
    // tinted state at most once instead of once per cell; the entry key carries the
    // state id alongside the column, so a state-dependent handler (redstone's power
    // colour, say) still resolves once per distinct state in the column. The table is
    // a small open-addressed scratch, cleared per fill; tintCells/tintNanos count the
    // resolutions actually performed (the cache misses), which is the resolveTint share
    // the instruments exist to attribute.
    private static final int TINT_CACHE_SLOTS = 1024;
    private static final long TINT_CACHE_EMPTY = Long.MIN_VALUE;
    private static final long[] TINT_CACHE_KEYS = new long[TINT_CACHE_SLOTS];
    private static final int[] TINT_CACHE_VALUES = new int[TINT_CACHE_SLOTS];

    // D11-b P1-3: the previous cell's state and its table id. Block states are
    // singletons and terrain is long runs of one state (air, stone), so the identity
    // check retires nearly every Block.BLOCK_STATE_IDS lookup in the 5,832-cell loop.
    private static IBlockState lastState;
    private static int lastStateId;

    public static void fill(WorldSectionSnapshot snapshot, IBlockAccess world,
                            ForgeBlockFaceData table, FluidloggedProbe fluids,
                            int sectionX, int sectionY, int sectionZ) {
        snapshot.fill(sectionX, sectionY, sectionZ);
        // Direct chunk-storage reads. The first version of this scanner asked the world for
        // every one of the 18^3 cells (getBlockState + getCombinedLight per cell, each a
        // chunk-map lookup): ~2 ms per section on the render thread, which capped the build
        // pipeline at ~96 sections per 200 ms frame in the Gate G1 flight scene and kept the
        // warm window at ~171 ms. Reading the 3x3x3 chunk storages directly is the same
        // information the world getters return (the light rules below replicate
        // Chunk.getLightFor, including the null-storage canSeeSky rule), at array-read cost.
        net.minecraft.world.World realWorld = world instanceof net.minecraft.world.World w ? w : null;
        // The reused working set (P1-4): the previous fill's neighbourhood is dropped
        // before this section's is gathered.
        net.minecraft.world.chunk.storage.ExtendedBlockStorage[][][] storages = STORAGES;
        // The storages' raw light bytes, in the same [cx][cz][sy] shape: the cell loop reads
        // light straight from these instead of two Chunk.getLightFor calls per cell (11,664
        // virtual calls per section). A null entry means "no array": for block light that
        // cannot happen on a live storage, and for sky light it is exactly the dimensions
        // whose provider has no sky light - the case getLightFor answers 0 for.
        byte[][][][] skyLightData = SKY_LIGHT_DATA;
        byte[][][][] blockLightData = BLOCK_LIGHT_DATA;
        Chunk[][] chunks = CHUNKS;
        for (int cx = 0; cx < 3; cx++) {
            for (int cz = 0; cz < 3; cz++) {
                chunks[cx][cz] = null;
                for (int sy = 0; sy < 3; sy++) {
                    storages[cx][cz][sy] = null;
                    skyLightData[cx][cz][sy] = null;
                    blockLightData[cx][cz][sy] = null;
                }
            }
        }
        Arrays.fill(TINT_CACHE_KEYS, TINT_CACHE_EMPTY);
        if (realWorld != null) {
            for (int cx = 0; cx < 3; cx++) {
                for (int cz = 0; cz < 3; cz++) {
                    Chunk chunk = realWorld.getChunk(sectionX + cx - 1, sectionZ + cz - 1);
                    chunks[cx][cz] = chunk;
                    if (chunk == null) {
                        continue;
                    }
                    net.minecraft.world.chunk.storage.ExtendedBlockStorage[] sections =
                            chunk.getBlockStorageArray();
                    for (int sy = 0; sy < 3; sy++) {
                        int sectionIndex = sectionY + sy - 1;
                        if (sectionIndex >= 0 && sectionIndex < sections.length) {
                            net.minecraft.world.chunk.storage.ExtendedBlockStorage storage =
                                    sections[sectionIndex];
                            storages[cx][cz][sy] = storage;
                            if (storage != null) {
                                net.minecraft.world.chunk.NibbleArray sky = storage.getSkyLight();
                                skyLightData[cx][cz][sy] = sky == null ? null : sky.getData();
                                net.minecraft.world.chunk.NibbleArray block = storage.getBlockLight();
                                blockLightData[cx][cz][sy] = block == null ? null : block.getData();
                            }
                        }
                    }
                }
            }
        }
        BlockPos.MutableBlockPos pos = POS;
        long tintNanos = 0L;
        long tintCells = 0L;
        int baseX = sectionX * 16 - 1;
        int baseY = sectionY * 16 - 1;
        int baseZ = sectionZ * 16 - 1;
        for (int y = 0; y < WorldSectionSnapshot.SIZE; y++) {
            int wy = baseY + y;
            for (int z = 0; z < WorldSectionSnapshot.SIZE; z++) {
                int wz = baseZ + z;
                for (int x = 0; x < WorldSectionSnapshot.SIZE; x++) {
                    int wx = baseX + x;
                    int index = WorldSectionSnapshot.index(x, y, z);
                    if (realWorld == null || wy < 0 || wy > 255) {
                        // Off the world (or no world handle): air, with the light the
                        // world's own out-of-range rule answers (sky full, block none).
                        snapshot.setCell(index, 0, 0, 15, WorldSectionSnapshot.NO_TINT);
                        snapshot.setNeighborBrightness(index, true);
                        continue;
                    }
                    int cx = (wx >> 4) - sectionX + 1;
                    int cz = (wz >> 4) - sectionZ + 1;
                    int sy = (wy >> 4) - sectionY + 1;
                    net.minecraft.world.chunk.storage.ExtendedBlockStorage storage =
                            storages[cx][cz][sy];
                    int lx = wx & 15;
                    int ly = wy & 15;
                    int lz = wz & 15;
                    if (storage == null) {
                        // No storage: air. Light follows Chunk.getLightFor's null-storage
                        // rule - sky is full where the column can see the sky, else dark.
                        Chunk chunk = chunks[cx][cz];
                        int sky = chunk != null && wy >= chunk.getHeightValue(lx, lz) ? 15 : 0;
                        snapshot.setCell(index, 0, 0, sky, WorldSectionSnapshot.NO_TINT);
                        snapshot.setNeighborBrightness(index, true);
                        continue;
                    }
                    IBlockState state = storage.get(lx, ly, lz);
                    int id;
                    if (state == lastState) {
                        id = lastStateId;
                    } else {
                        id = Block.BLOCK_STATE_IDS.get(state);
                        lastState = state;
                        lastStateId = id;
                    }
                    // The chunk's own light read, from the storage's raw NibbleArray bytes:
                    // Chunk.getLightFor's storage-present branches are exactly these reads -
                    // BLOCK is the block array's nibble, SKY is 0 when the sky array is null
                    // (a provider without sky light) and its nibble otherwise (verified
                    // against the decompiled Chunk / ExtendedBlockStorage / NibbleArray).
                    byte[] blockData = blockLightData[cx][cz][sy];
                    int blockLight = blockData == null ? 0 : lightNibble(blockData, lx, ly, lz);
                    byte[] skyData = skyLightData[cx][cz][sy];
                    int skyLight = skyData == null ? 0 : lightNibble(skyData, lx, ly, lz);
                    int tint = WorldSectionSnapshot.NO_TINT;
                    if (table.isLiquid(id)) {
                        // R-106: liquids resolve on every cell, outside the (column,
                        // state) cache below - the cache holds only resolutions
                        // established as pure functions of (column, state), and the
                        // liquid tint's purity is not established (ruling #16289).
                        pos.setPos(wx, wy, wz);
                        tint = resolveLiquidTint(world, pos, state);
                    } else if (table.stateUsesTint(id)) {
                        // P1-1: one resolution per (column, state) per fill. The probe
                        // walks the open-addressed scratch; a full walk without a hit
                        // or an empty slot resolves directly and is not cached.
                        long key = ((long) (z * WorldSectionSnapshot.SIZE + x) << 32)
                                | (id & 0xFFFFFFFFL);
                        int slot = (int) ((key ^ (key >>> 33)) & (TINT_CACHE_SLOTS - 1));
                        int probes = 0;
                        while (TINT_CACHE_KEYS[slot] != key
                                && TINT_CACHE_KEYS[slot] != TINT_CACHE_EMPTY
                                && ++probes < 8) {
                            slot = (slot + 1) & (TINT_CACHE_SLOTS - 1);
                        }
                        if (TINT_CACHE_KEYS[slot] == key) {
                            tint = TINT_CACHE_VALUES[slot];
                        } else {
                            pos.setPos(wx, wy, wz);
                            long tintStart = System.nanoTime();
                            tint = resolveTint(world, pos, state);
                            tintNanos += System.nanoTime() - tintStart;
                            tintCells++;
                            if (TINT_CACHE_KEYS[slot] == TINT_CACHE_EMPTY) {
                                TINT_CACHE_KEYS[slot] = key;
                                TINT_CACHE_VALUES[slot] = tint;
                            }
                        }
                    }
                    snapshot.setCell(index, id, blockLight, skyLight, tint);
                    snapshot.setNeighborBrightness(index, table.stateUseNeighborBrightness(id));
                }
            }
        }
        // The snapshot's light must become render light (what World.getCombinedLight
        // returns per cell), not the raw stored values: states that use neighbour
        // brightness take the maximum over their neighbours. That pass is pure
        // snapshot-array work, so it no longer runs here on the render thread - the
        // build worker applies it at the head of TerrainBuildScheduler.build
        // (S2-b-perf CPU-3). The fluid pass below does not touch the light arrays,
        // so moving the rule past it changes nothing.
        if (fluids != null && fluids.present() && world instanceof net.minecraft.world.World realWorld2) {
            Chunk chunk = realWorld2.getChunk(sectionX, sectionZ);
            int[] sectionFluids = fluids.sectionFluids(chunk, sectionY);
            if (sectionFluids.length == 4096) {
                for (int y = 0; y < 16; y++) {
                    for (int z = 0; z < 16; z++) {
                        for (int x = 0; x < 16; x++) {
                            int fluid = sectionFluids[x + 16 * (z + 16 * y)];
                            if (fluid != 0) {
                                snapshot.setFluid(
                                        WorldSectionSnapshot.index(x + 1, y + 1, z + 1), fluid);
                            }
                        }
                    }
                }
            }
        }
        tintNanosTotal += tintNanos;
        tintCellsTotal += tintCells;
    }

    /**
     * One cell's light value from a {@code NibbleArray}'s raw bytes, in the array's own
     * arithmetic (decompiled {@code NibbleArray.get}): the coordinate index is
     * {@code y << 8 | z << 4 | x}, an even index is the byte's low nibble, an odd index the
     * high nibble. Package-private so the equivalence with {@code NibbleArray.get} is
     * unit-testable without a world.
     */
    static int lightNibble(byte[] data, int x, int y, int z) {
        int index = (y << 8) | (z << 4) | x;
        int b = data[index >> 1];
        return (index & 1) == 0 ? b & 15 : (b >> 4) & 15;
    }

    /**
     * The tint of a liquid cell: the block colour handlers' answer, taken as-is. Vanilla's
     * fluid renderer multiplies the fluid texel by the answer's channels, so an answer of
     * -1 (no handler registered for the block, or the handler declining) renders as white -
     * which is {@link WorldSectionSnapshot#NO_TINT} here. The grass fallback of
     * {@link #resolveTint} must never apply to liquids: it would dye handler-less liquids
     * grass-green.
     */
    private static int resolveLiquidTint(IBlockAccess world, BlockPos pos, IBlockState state) {
        try {
            return liquidTintFromColor(
                    Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, 0));
        } catch (Throwable ignored) {
            return WorldSectionSnapshot.NO_TINT;
        }
    }

    /** Maps a {@code BlockColors.colorMultiplier} answer to a liquid cell's snapshot tint. */
    static int liquidTintFromColor(int color) {
        return color == -1 ? WorldSectionSnapshot.NO_TINT : color & 0xFFFFFF;
    }

    private static int resolveTint(IBlockAccess world, BlockPos pos, IBlockState state) {
        try {
            int color = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, 0);
            if (color != -1) {
                return color & 0xFFFFFF;
            }
        } catch (Throwable ignored) {
            // Fall through to the biome colour.
        }
        try {
            return world.getBiome(pos).getGrassColorAtPos(pos) & 0xFFFFFF;
        } catch (Throwable ignored) {
            return WorldSectionSnapshot.NO_TINT;
        }
    }
}
