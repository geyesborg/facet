/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package net.minecraft.client.renderer.chunk;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import com.rustvulkan.JavaTerrain;
import com.rustvulkan.SectionWorld;
import com.rustvulkan.javagpu.GpuMeshCompute;
import com.rustvulkan.javagpu.GpuMeshInput;
import com.rustvulkan.javagpu.GpuMeshTable;
import com.rustvulkan.mixin.RenderChunkBridge;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.client.renderer.RegionRenderCacheBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.color.BlockColors;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.client.renderer.tileentity.TileEntityRendererDispatcher;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.tileentity.TileEntitySpecialRenderer;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.world.IBlockAccess;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;
import net.minecraft.world.ChunkCache;
import net.minecraft.world.WorldType;
import net.minecraft.world.chunk.Chunk;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.model.pipeline.VertexBufferConsumer;
import net.minecraftforge.client.model.pipeline.VertexLighterFlat;
import net.minecraftforge.client.model.pipeline.VertexLighterSmoothAo;
import net.minecraftforge.common.ForgeModContainer;

/**
 * Drop-in replacement for {@link RenderChunk#rebuildChunk} that produces a
 * byte-identical {@link CompiledChunk} while doing less work: vanilla resolves
 * the block state (actual state, extended state, model lookup) once per
 * (cell, render layer) inside {@code BlockRendererDispatcher.renderBlock};
 * here it is resolved once per cell and emission is fully inlined — MODEL
 * cells drive Forge's {@code VertexLighter} classes directly and LIQUID cells
 * run a port of {@code BlockFluidRenderer.renderFluid}, so no vanilla emitter
 * is invoked per cell. Per-state facts (render type, layer mask, opaque, tile
 * entity) are cached because block states are interned registry objects.
 *
 * This class lives in {@code net.minecraft.client.renderer.chunk} because
 * {@link CompiledChunk#setLayerUsed} is protected.
 *
 * Enabled with the {@code javaterrain} vanilla-off token (see
 * {@link JavaTerrain#enabled()}); {@code -Drustvulkan.fastmesh=false} opts out.
 * Any unexpected failure falls back to vanilla's own {@code rebuildChunk}.
 */
public final class JavaMesher {
    private static final boolean ENABLED = JavaTerrain.enabled()
            && !"false".equalsIgnoreCase(System.getProperty("rustvulkan.fastmesh", "true"));
    // fastmesh tier: 5 = fused vertex writes, <=4 = Forge lighter pipeline
    // (4 = v4 behaviour, useful for A/B timing).
    private static final int FASTMESH_TIER = Integer.getInteger("rustvulkan.fastmesh.tier", 5);
    // Opt-in production-table/input audit for the GPU mesher. Validation
    // compares readback with CPU output; use mode consumes the GPU result as
    // the authoritative layer bytes for dispatchable sections.
    private static final boolean GPU_MESH_AUDIT = gpuMeshAuditEnabled();
    private static final GpuMeshTable GPU_MESH_TABLE = new GpuMeshTable();
    private static int gpuMeshSections;
    private static int gpuMeshDispatchable;
    private static int gpuMeshRenderableCells;
    private static int gpuMeshEligibleCells;
    private static String gpuMeshFirstIneligible;
    private static final java.util.concurrent.atomic.AtomicInteger GPU_VALIDATE_SECTIONS =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger GPU_VALIDATE_EXACT =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger GPU_VALIDATE_MISMATCHES =
            new java.util.concurrent.atomic.AtomicInteger();
    private static final java.util.concurrent.atomic.AtomicInteger GPU_VALIDATE_OVERFLOWS =
            new java.util.concurrent.atomic.AtomicInteger();
    private static String gpuMeshFirstMismatch;
    private static boolean gpuMeshLoggedMissingCompute;
    private static long gpuMeshResolveNs;
    private static long gpuMeshPackNs;
    private static long gpuPackFillNs;
    private static long gpuPackVolumeNs;
    private static long gpuPackCopyNs;
    private static long gpuPackGateNs;
    private static long gpuMeshDispatchNs;
    private static long gpuMeshInnerNs;
    private static long gpuMeshUploadNs;
    private static long gpuMeshEncodeNs;
    private static long gpuMeshMapNs;
    private static long gpuMeshCopyNs;
    private static long gpuMeshWriteNs;
    private static int fusedQuads;
    private static int pipedQuads;
    private static int rebuilds;
    private static long rebuildNs;
    private static int lwLattice;
    private static int lwGeneric;

    // ---- Lattice weight table -------------------------------------------
    // calcLightmap's clamps/weights and getAo's factors are pure functions of
    // the (x,y,z) lighting coord, which is BLOCK-LOCAL: vertex positions are
    // in block units, so for grid-aligned quads (full-cube faces — the vast
    // majority of emitted quads) the coords are exact half-integers in
    // [-1,1]. That is only 5^3 = 125 distinct triples, so the weights are
    // precomputed once at class init into a direct-indexed table (no hashing,
    // no collisions) and replayed with the identical float-op order — the
    // result is bit-exact, just without the divides/branches per vertex.
    // Non-lattice coords (fractional model positions, offsets) fall back to
    // the verbatim calcLightmap/getAo.
    private static final int LW_STRIDE = 32;
    private static final float[] LW = new float[125 * LW_STRIDE];
    private static final byte[] LWAO = new byte[125 * 8];

    /** Read-only lattice tables shared with the GPU input packer. They are
     * immutable after class initialization and must use the identical CPU
     * computation because the shader replays their accumulation order. */
    public static float[] latticeWeights() {
        return LW;
    }

    public static byte[] latticeAoIndices() {
        return LWAO;
    }

    static {
        float[] w = new float[LW_STRIDE];
        for (int xi = 0; xi < 5; xi++) {
            for (int yi = 0; yi < 5; yi++) {
                for (int zi = 0; zi < 5; zi++) {
                    float x = (xi - 2) * 0.5f;
                    float y = (yi - 2) * 0.5f;
                    float z = (zi - 2) * 0.5f;
                    int li = xi * 25 + yi * 5 + zi;
                    computeLwEntry(x, y, z, LW, li * LW_STRIDE, LWAO, li * 8);
                }
            }
        }
    }

    /** Verbatim calcLightmap transform/weight math + getAo factors for one
     * lattice coord triple, storing instead of accumulating. Class-init only. */
    private static void computeLwEntry(float x, float y, float z,
            float[] w, int wb, byte[] aoIdx, int ab) {
        // getAo factors first, from the original coords.
        int sx = x < 0 ? 1 : 2;
        int sy = y < 0 ? 1 : 2;
        int sz = z < 0 ? 1 : 2;
        float axo = x < 0 ? x + 1 : x;
        float ayo = y < 0 ? y + 1 : y;
        float azo = z < 0 ? z + 1 : z;
        w[wb + 25] = 0 + axo;   // xHi
        w[wb + 26] = 1 - axo;   // xLo
        w[wb + 27] = 0 + ayo;
        w[wb + 28] = 1 - ayo;
        w[wb + 29] = 0 + azo;
        w[wb + 30] = 1 - azo;
        // AO term indices in original accumulation order (z = lsb):
        // term t: x-index (sx - xb), xb = t>=4 ? 0 : 1, likewise yb/zb.
        for (int t = 0; t < 8; t++) {
            int xb = t >= 4 ? 0 : 1;
            int yb = (t & 2) != 0 ? 0 : 1;
            int zb = (t & 1) != 0 ? 0 : 1;
            aoIdx[ab + t] = (byte) ((sx - xb) * 9 + (sy - yb) * 3 + (sz - zb));
        }
        // calcLightmap transform on the original x,y,z.
        x *= 2;
        y *= 2;
        z *= 2;
        float l2 = x * x + y * y + z * z;
        if (l2 > 6 - 2e-2f) {
            float s = (float) Math.sqrt((6 - 2e-2f) / l2);
            x *= s;
            y *= s;
            z *= s;
        }
        float ax = x > 0 ? x : -x;
        float ay = y > 0 ? y : -y;
        float az = z > 0 ? z : -z;
        float e1 = 1 + 1e-4f;
        if (ax > 2 - 1e-4f && ay <= e1 && az <= e1) {
            x = x < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        } else if (ay > 2 - 1e-4f && az <= e1 && ax <= e1) {
            y = y < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        } else if (az > 2 - 1e-4f && ax <= e1 && ay <= e1) {
            z = z < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        }
        ax = x > 0 ? x : -x;
        ay = y > 0 ? y : -y;
        az = z > 0 ? z : -z;
        if (ax <= e1 && ay + az > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (ay + az);
            y *= s;
            z *= s;
        } else if (ay <= e1 && az + ax > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (az + ax);
            z *= s;
            x *= s;
        } else if (az <= e1 && ax + ay > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (ax + ay);
            x *= s;
            y *= s;
        } else if (ax + ay + az > 4 - 1e-4f) {
            float s = (4 - 1e-4f) / (ax + ay + az);
            x *= s;
            y *= s;
            z *= s;
        }
        // Corner weight loop: store w[ci*3+axis], accumulate s in the
        // original interleaved order (bx,by,bz per corner).
        float s = 0f;
        int ci = 0;
        for (int ix = 0; ix <= 1; ix++) {
            for (int iy = 0; iy <= 1; iy++) {
                for (int iz = 0; iz <= 1; iz++) {
                    float vx = x * (1 - ix * 2);
                    float vy = y * (1 - iy * 2);
                    float vz = z * (1 - iz * 2);
                    float s3 = vx + vy + vz + 4;
                    float sx2 = vy + vz + 3;
                    float sy2 = vz + vx + 3;
                    float sz2 = vx + vy + 3;
                    float bw = (2 * vx + vy + vz + 6) / (s3 * sy2 * sz2 * (vx + 2));
                    float yw = (2 * vy + vz + vx + 6) / (s3 * sz2 * sx2 * (vy + 2));
                    float zw = (2 * vz + vx + vy + 6) / (s3 * sx2 * sy2 * (vz + 2));
                    s += bw;
                    s += yw;
                    s += zw;
                    w[wb + ci * 3] = bw;
                    w[wb + ci * 3 + 1] = yw;
                    w[wb + ci * 3 + 2] = zw;
                    ci++;
                }
            }
        }
        w[wb + 24] = s;
    }

    /**
     * Lattice index for lighting coord (x,y,z), or -1 if any component is
     * not an exact half-integer in [-1,1]. Doubling is exact in binary
     * floating point, so the integer test on x*2 is exact.
     */
    private static int latticeIndex(float x, float y, float z) {
        float x2 = x * 2;
        float y2 = y * 2;
        float z2 = z * 2;
        if (x2 < -2f || x2 > 2f || y2 < -2f || y2 > 2f || z2 < -2f || z2 > 2f) {
            return -1;
        }
        int xi = (int) x2;
        int yi = (int) y2;
        int zi = (int) z2;
        if (x2 != xi || y2 != yi || z2 != zi) {
            return -1;
        }
        return (xi + 2) * 25 + (yi + 2) * 5 + (zi + 2);
    }

    /** Bit-exact replay of calcLightmap for a lattice coord, using the
     * precomputed weights in the original accumulation order. */
    private static void latticeLightmap(CellLight cl, int li, float[] lightmap) {
        int wb = li * LW_STRIDE;
        float bl = 0f;
        float sl = 0f;
        for (int ci = 0; ci < 8; ci++) {
            float bw = LW[wb + ci * 3];
            bl += bw * cl.blockLight[ci];
            sl += bw * cl.skyLight[ci];
            float yw = LW[wb + ci * 3 + 1];
            bl += yw * cl.blockLight[8 + ci];
            sl += yw * cl.skyLight[8 + ci];
            float zw = LW[wb + ci * 3 + 2];
            bl += zw * cl.blockLight[16 + ci];
            sl += zw * cl.skyLight[16 + ci];
        }
        float s = LW[wb + 24];
        bl /= s;
        sl /= s;
        lightmap[0] = MathHelper.clamp(bl, 0f, 15f * 0x20 / 0xFFFF);
        lightmap[1] = MathHelper.clamp(sl, 0f, 15f * 0x20 / 0xFFFF);
    }

    /** Bit-exact replay of getAo for a lattice coord. */
    private static float latticeAo(CellLight cl, int li) {
        int wb = li * LW_STRIDE;
        int ab = li * 8;
        float xHi = LW[wb + 25];
        float xLo = LW[wb + 26];
        float yHi = LW[wb + 27];
        float yLo = LW[wb + 28];
        float zHi = LW[wb + 29];
        float zLo = LW[wb + 30];
        float[] ao = cl.ao;
        float a = 0;
        for (int t = 0; t < 8; t++) {
            float xf = t >= 4 ? xHi : xLo;
            float yf = (t & 2) != 0 ? yHi : yLo;
            float zf = (t & 1) != 0 ? zHi : zLo;
            a += ao[LWAO[ab + t]] * xf * yf * zf;
        }
        return MathHelper.clamp(a, 0, 1);
    }

    /** Per-registry-state facts that never depend on world position. */
    private static final class CellInfo {
        final EnumBlockRenderType renderType;
        final int layerMask;
        final boolean defaultInvisible;
        final boolean opaque;
        final boolean hasTileEntity;

        final boolean actualStateOverridden;
        final boolean extendedStateOverridden;

        CellInfo(IBlockState state) {
            Block block = state.getBlock();
            this.renderType = state.getRenderType();
            int mask = 0;
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                if (block.canRenderInLayer(state, layer)) {
                    mask |= 1 << layer.ordinal();
                }
            }
            this.layerMask = mask;
            this.defaultInvisible = block.getDefaultState().getRenderType() == EnumBlockRenderType.INVISIBLE;
            this.opaque = state.isOpaqueCube();
            this.hasTileEntity = block.hasTileEntity(state);
            // Blocks that do not override getActualState/getExtendedState get
            // the Block-class defaults, which just return the input state —
            // the virtual calls (and the extended-state event path) can be
            // skipped outright with identical results. JFR showed these at
            // ~10% of compile samples.
            this.actualStateOverridden = overrides(block,
                    "getActualState", IBlockState.class, IBlockAccess.class, BlockPos.class);
            this.extendedStateOverridden = overrides(block,
                    "getExtendedState", IBlockState.class, IBlockAccess.class, BlockPos.class);
        }

        private static boolean overrides(Block block, String name, Class<?>... params) {
            try {
                return block.getClass().getMethod(name, params).getDeclaringClass() != Block.class;
            } catch (Throwable t) {
                return true; // assume overridden if reflection fails
            }
        }
    }

    // Per-worker-thread identity cache: states are interned singletons and
    // CellInfo is a deterministic function of the state, so each batcher
    // thread keeps its own uncontended map — no ConcurrentHashMap bin
    // walking/treeification and no Cleanroom computeIfAbsent hook on the hot
    // path (JFR showed this at >10% of compile time).
    private static final ThreadLocal<Map<IBlockState, CellInfo>> CELL_INFO =
            ThreadLocal.withInitial(java.util.IdentityHashMap::new);
    private static final ThreadLocal<int[]> CELL_INFO_EPOCH = ThreadLocal.withInitial(() -> new int[] {-1});
    private static volatile int cellInfoEpoch;

    /** The per-thread CellInfo map, cleared after {@link #invalidateStateCaches}. */
    private static Map<IBlockState, CellInfo> cellInfo() {
        Map<IBlockState, CellInfo> map = CELL_INFO.get();
        int[] seen = CELL_INFO_EPOCH.get();
        int epoch = cellInfoEpoch;
        if (seen[0] != epoch) {
            map.clear();
            seen[0] = epoch;
        }
        return map;
    }

    /** RenderGlobal.loadRenderers TAIL: graphics toggles (leaves' layer and
     * opacity follow fancy graphics) and resource reloads change per-state
     * render facts, which every cache here and on the GPU path derived. */
    public static void invalidateStateCaches() {
        cellInfoEpoch++;
        GpuMeshCompute compute = GpuMeshCompute.get();
        if (compute != null) {
            compute.invalidateStateCaches(GPU_MESH_TABLE);
        } else {
            GPU_MESH_TABLE.invalidateStateFacts();
        }
    }
    private static volatile boolean loggedFirst;

    /** Forge's light pipeline is the active emitter when enabled; the v3 path
     * drives the same {@code VertexLighter} classes directly. */
    private static final boolean PIPELINE = ForgeModContainer.forgeLightPipelineEnabled;

    /** Per-worker-thread emitter state: the same lighter/consumer pair Forge's
     * {@code ForgeBlockModelRenderer} uses, minus its per-call re-setup. */
    private static final class Emit {
        final VertexBufferConsumer consumer = new VertexBufferConsumer();
        final VertexLighterSmoothAo smooth;
        final VertexLighterFlat flat;
        final BlockColors colors;
        final CellLight light = new CellLight();
        final BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        final int[] quadInts = new int[28];
        final float[] lm = new float[2];
        Class<?> lastPipeClass;
        boolean lastPipeVal;
        boolean infoDone;
        boolean lightDone;

        Emit(BlockColors colors) {
            this.colors = colors;
            smooth = new VertexLighterSmoothAo(colors);
            flat = new VertexLighterFlat(colors);
        }
    }

    /**
     * Per-cell lighting state — a fused port of Forge's {@code BlockInfo}:
     * either the flat variant ({@code updateShift} + {@code updateFlatLighting}:
     * block offset, isFullCube, 7 packed lightmap coords) or the smooth-AO
     * variant ({@code updateShift} + {@code updateLightMatrix}: the 3×3×3
     * light/AO neighbourhood folded into per-axis bilinear tables). All arrays
     * are reused across cells; every slot is rewritten per update.
     */
    private static final class CellLight {
        float shx, shy, shz;
        boolean full;
        final int[] packed = new int[7];
        // Flat [x*9+y*3+z] neighbourhood tables (was [3][3][3]).
        final int[] t = new int[27];
        final int[] s = new int[27];
        final int[] b = new int[27];
        // Flat [dir*8+ix*4+iy*2+iz] bilinear light tables (was [3][2][2][2]).
        final float[] skyLight = new float[24];
        final float[] blockLight = new float[24];
        final float[] ao = new float[27];
        int cachedTint = -1;
        int cachedMultiplier = -1;
    }

    private static final ThreadLocal<Emit> EMIT =
            ThreadLocal.withInitial(() -> new Emit(Minecraft.getMinecraft().getBlockColors()));
    private static final ThreadLocal<java.util.IdentityHashMap<IBlockState, java.util.IdentityHashMap<IBakedModel, Integer>>> GPU_MODEL_IDS =
            ThreadLocal.withInitial(java.util.IdentityHashMap::new);

    // Fluid sprites mirror BlockFluidRenderer's initAtlasSprites; fetched once
    // because the atlas is stable by the time chunks compile.
    private static TextureAtlasSprite[] lavaSprites;
    private static TextureAtlasSprite[] waterSprites;
    private static TextureAtlasSprite waterOverlay;

    private static synchronized void initFluidSprites() {
        if (waterSprites != null) {
            return;
        }
        TextureMap map = Minecraft.getMinecraft().getTextureMapBlocks();
        lavaSprites = new TextureAtlasSprite[]{
            map.getAtlasSprite("minecraft:blocks/lava_still"),
            map.getAtlasSprite("minecraft:blocks/lava_flow")};
        waterSprites = new TextureAtlasSprite[]{
            map.getAtlasSprite("minecraft:blocks/water_still"),
            map.getAtlasSprite("minecraft:blocks/water_flow")};
        waterOverlay = map.getAtlasSprite("minecraft:blocks/water_overlay");
        com.rustvulkan.MeshDump.dumpFluidSprites(lavaSprites, waterSprites, waterOverlay);
    }

    /** Runtime atlas rectangles in the harness order: water still/flow, lava
     * still/flow, then water overlay. Animated fluid UVs are atlas-frame UVs;
     * vanilla bakes them into quads at compile time, so the GPU table must use
     * the same current sprite objects. */
    public static synchronized float[][] fluidSpriteUvs() {
        initFluidSprites();
        TextureAtlasSprite[] sprites = {waterSprites[0], waterSprites[1], lavaSprites[0], lavaSprites[1], waterOverlay};
        float[][] out = new float[5][4];
        for (int i = 0; i < sprites.length; i++) {
            out[i][0] = sprites[i].getMinU();
            out[i][1] = sprites[i].getMaxU();
            out[i][2] = sprites[i].getMinV();
            out[i][3] = sprites[i].getMaxV();
        }
        return out;
    }

    private JavaMesher() {
    }

    private static boolean gpuMeshAuditEnabled() {
        if (Boolean.getBoolean("rustvulkan.gpumesher.audit")) {
            return true;
        }
        java.io.File file = new java.io.File("rustvulkan-dev.properties");
        if (!file.isFile()) {
            return false;
        }
        java.util.Properties properties = new java.util.Properties();
        try (java.io.FileInputStream in = new java.io.FileInputStream(file)) {
            properties.load(in);
            return Boolean.parseBoolean(properties.getProperty("gpumesher.audit", "false"))
                    || Boolean.parseBoolean(properties.getProperty("gpumesher.validate", "false"))
                    || Boolean.parseBoolean(properties.getProperty("gpumesher.use", "false"));
        } catch (java.io.IOException | IllegalArgumentException ignored) {
            return false;
        }
    }

    /**
     * @return true when the compile was handled (caller must cancel vanilla).
     */
    public static boolean rebuild(RenderChunk chunk, float x, float y, float z,
            ChunkCompileTaskGenerator generator) {
        if (!ENABLED) {
            return false;
        }
        if (!loggedFirst) {
            loggedFirst = true;
            System.err.println("[javamesher] active");
        }
        long startNs = System.nanoTime();
        try {
            doRebuild(chunk, x, y, z, generator);
            rebuildNs += System.nanoTime() - startNs;
            if ((++rebuilds & 0x1FF) == 0) {
                System.err.println("[javamesher] rebuilds=" + rebuilds
                        + " fusedQuads=" + fusedQuads + " pipedQuads=" + pipedQuads
                        + " lattice=" + lwLattice + " generic=" + lwGeneric
                        + String.format(java.util.Locale.ROOT, " avgMs=%.3f", rebuildNs / (rebuilds * 1.0e6)));
            }
            return true;
        } catch (Throwable t) {
            // Partial BufferBuilder writes are discarded by vanilla's own
            // preRenderBlocks begin(), so falling back is safe.
            fallbackCount++;
            if (fallbackCount <= 3) {
                System.err.println("[javamesher] fell back to vanilla (" + fallbackCount + "):");
                t.printStackTrace();
            } else if ((fallbackCount & 0x3FF) == 0) {
                System.err.println("[javamesher] fell back to vanilla x" + fallbackCount);
            }
            return false;
        }
    }

    private static int fallbackCount;

    private static void doRebuild(RenderChunk chunk, float x, float y, float z,
            ChunkCompileTaskGenerator generator) {
        RenderChunkBridge bridge = (RenderChunkBridge) (Object) chunk;
        CompiledChunk compiledchunk = new CompiledChunk();
        BlockPos blockpos = bridge.rvPosition();
        BlockPos blockpos1 = blockpos.add(15, 15, 15);
        generator.getLock().lock();

        try {
            if (generator.getStatus() != ChunkCompileTaskGenerator.Status.COMPILING) {
                return;
            }

            generator.setCompiledChunk(compiledchunk);
        } finally {
            generator.getLock().unlock();
        }

        VisGraph visgraph = new VisGraph();
        Set<TileEntity> set = new HashSet<>();
        ChunkCache worldView = bridge.rvWorldView();
        if (!worldView.isEmpty()) {
            RenderChunk.renderChunksUpdated++;
            boolean[] aboolean = new boolean[BlockRenderLayer.values().length];
            BlockRendererDispatcher dispatcher = Minecraft.getMinecraft().getBlockRendererDispatcher();
            BlockColors blockColors = Minecraft.getMinecraft().getBlockColors();
            BlockModelRenderer modelRenderer = dispatcher.getBlockModelRenderer();
            RegionRenderCacheBuilder cacheBuilder = generator.getRegionRenderCacheBuilder();
            if (GpuMeshCompute.asyncEnabled()) {
                // Region builders are pooled; a stale pending entry from an
                // aborted compile must never inject into this reuse.
                java.util.List<BufferBuilder> layerBuilders = new java.util.ArrayList<>(4);
                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    layerBuilders.add(cacheBuilder.getWorldRendererByLayer(layer));
                }
                com.rustvulkan.javagpu.GpuMeshAsync.clearBuilders(layerBuilders);
            }
            boolean debugWorld = worldView.getWorldType() == WorldType.DEBUG_ALL_BLOCK_STATES;
            SectionWorld sectionWorld = new SectionWorld(worldView, blockpos);
            Emit emit = PIPELINE ? EMIT.get() : null;
            int[] dumpResolved = com.rustvulkan.MeshDump.captureArray();
            if (dumpResolved != null) {
                com.rustvulkan.MeshDump.beginSection(blockpos);
            }
            byte[][] dumpLayers = dumpResolved != null ? new byte[4][] : null;
            // The GPU path reproduces Forge's light pipeline; with it disabled the
            // CPU uses vanilla's BlockModelRenderer, which the shader doesn't model.
            int[] gpuResolved = GPU_MESH_AUDIT && PIPELINE ? new int[4096] : null;
            GpuMeshInput gpuInput = null;
            boolean gpuUse = false;
            int gpuPossibleLayers = 0;
            if (gpuResolved != null && GpuMeshCompute.useEnabled() && GpuMeshCompute.get() != null) {
                long phaseNs = System.nanoTime();
                resolveGpuModels(sectionWorld, blockpos, blockpos1, debugWorld, dispatcher, gpuResolved);
                long resolveEndNs = System.nanoTime();
                gpuInput = GpuMeshInput.capture(sectionWorld, blockpos, GPU_MESH_TABLE, gpuResolved,
                        GpuMeshCompute.residentEnabled());
                long packEndNs = System.nanoTime();
                gpuMeshResolveNs += resolveEndNs - phaseNs;
                gpuMeshPackNs += packEndNs - resolveEndNs;
                gpuPackFillNs += gpuInput.fillLightNs;
                gpuPackVolumeNs += gpuInput.volumePackNs;
                gpuPackCopyNs += gpuInput.arrayCopyNs;
                gpuPackGateNs += gpuInput.gateNs;
                gpuUse = gpuInput.dispatchable() && !com.rustvulkan.javagpu.GpuMeshAsync.cpuForced(blockpos);
            }
            byte[][] gpuCpuLayers = gpuResolved != null && !gpuUse && GpuMeshCompute.validationEnabled()
                    ? new byte[4][] : null;

            try {
            for (BlockPos.MutableBlockPos pos : BlockPos.getAllInBoxMutable(blockpos, blockpos1)) {
                IBlockState raw = sectionWorld.getBlockState(pos);
                Block block = raw.getBlock();
                CellInfo info = cellInfo().computeIfAbsent(raw, CellInfo::new);

                if (info.opaque) {
                    visgraph.setOpaqueCube(pos);
                }

                if (info.hasTileEntity) {
                    TileEntity tileentity = worldView.getTileEntity(pos, Chunk.EnumCreateEntityType.CHECK);
                    if (tileentity != null) {
                        TileEntitySpecialRenderer<TileEntity> renderer =
                                TileEntityRendererDispatcher.instance.getRenderer(tileentity);
                        if (renderer != null) {
                            if (renderer.isGlobalRenderer(tileentity)) {
                                set.add(tileentity);
                            } else {
                                compiledchunk.addTileEntity(tileentity);
                            }
                        }
                    }
                }

                if (info.layerMask == 0 || info.defaultInvisible) {
                    continue;
                }
                gpuPossibleLayers |= info.layerMask;
                if (gpuUse) {
                    continue;
                }

                // renderBlock's state resolution, once per cell instead of
                // once per layer: render type comes from the raw state,
                // everything else from the actual then extended state.
                IBlockState drawn = raw;
                if (!debugWorld && info.actualStateOverridden) {
                    try {
                        drawn = raw.getActualState(sectionWorld, pos);
                    } catch (Exception ignored) {
                    }
                }
                IBlockState extended = null;
                IBakedModel model = null;
                long rand = 0;
                boolean smoothFlag = false;
                boolean resolved = false;

                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    if ((info.layerMask & (1 << layer.ordinal())) == 0) {
                        continue;
                    }
                    ForgeHooksClient.setRenderLayer(layer);
                    int j = layer.ordinal();
                    BufferBuilder bufferbuilder = cacheBuilder.getWorldRendererByLayerId(j);
                    if (!compiledchunk.isLayerStarted(layer)) {
                        compiledchunk.setLayerStarted(layer);
                        bridge.rvPreRenderBlocks(bufferbuilder, blockpos);
                    }

                    if (!resolved) {
                        resolved = true;
                        switch (info.renderType) {
                            case MODEL:
                                model = dispatcher.getModelForState(drawn);
                                extended = info.extendedStateOverridden
                                        ? drawn.getBlock().getExtendedState(drawn, sectionWorld, pos)
                                        : drawn;
                                if (dumpResolved != null && extended != null) {
                                    int cx = pos.getX() - blockpos.getX();
                                    int cy = pos.getY() - blockpos.getY();
                                    int cz = pos.getZ() - blockpos.getZ();
                                    int resId = com.rustvulkan.MeshDump.resolvedId(extended);
                                    dumpResolved[cx + 16 * (cz + 16 * cy)] = resId;
                                    com.rustvulkan.MeshDump.exportModel(extended, resId, extended, model);
                                }
                                if (gpuResolved != null && extended != null) {
                                    int cx = pos.getX() - blockpos.getX();
                                    int cy = pos.getY() - blockpos.getY();
                                    int cz = pos.getZ() - blockpos.getZ();
                                    gpuResolved[cx + 16 * (cz + 16 * cy)] =
                                            GPU_MESH_TABLE.modelId(extended, model);
                                }
                                if (emit != null) {
                                    rand = MathHelper.getPositionRandom(pos);
                                    smoothFlag = Minecraft.isAmbientOcclusionEnabled()
                                            && extended.getLightValue(sectionWorld, pos) == 0
                                            && model.isAmbientOcclusion(extended);
                                    emit.infoDone = false;
                                    emit.lightDone = false;
                                    emit.consumer.setOffset(pos);
                                }
                                break;
                            default:
                                break;
                        }
                    }

                    boolean drew;
                    switch (info.renderType) {
                        case MODEL:
                            if (emit != null) {
                                drew = emitModel(emit, sectionWorld, model, extended, pos,
                                        bufferbuilder, smoothFlag, rand);
                            } else {
                                drew = modelRenderer.renderModel(sectionWorld, model, extended, pos, bufferbuilder, true);
                            }
                            break;
                        case LIQUID:
                            drew = emitFluid(blockColors, sectionWorld, drawn, pos, bufferbuilder);
                            break;
                        default:
                            drew = false;
                            break;
                    }
                    aboolean[j] |= drew;
                }
                ForgeHooksClient.setRenderLayer(null);
            }

            if (emit != null) {
                emit.smooth.resetBlockInfo();
                emit.flat.resetBlockInfo();
            }

            if (gpuUse && GpuMeshCompute.asyncEnabled()) {
                // Deferred completion: enqueue without blocking, register the
                // builders for upload-time injection and mark every layer
                // started (conservative superset — the injection no-ops empty
                // layers). The worker never waits on the GPU.
                long phaseNs = System.nanoTime();
                GpuMeshCompute.Handle handle = GpuMeshCompute.get().enqueue(gpuInput, GPU_MESH_TABLE, x, y, z);
                java.util.List<BufferBuilder> layerBuilders = new java.util.ArrayList<>(4);
                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    layerBuilders.add(cacheBuilder.getWorldRendererByLayer(layer));
                }
                com.rustvulkan.javagpu.GpuMeshAsync.register(layerBuilders, handle, x, y, z, blockpos);
                gpuMeshDispatchNs += System.nanoTime() - phaseNs;
                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    // Only layers some cell can emit: the shader reads the same
                    // state layer-mask facts, so the union is a proven superset
                    // of what the GPU can produce, and the rest never upload.
                    if ((gpuPossibleLayers & (1 << layer.ordinal())) == 0) {
                        continue;
                    }
                    BufferBuilder bufferbuilder = cacheBuilder.getWorldRendererByLayerId(layer.ordinal());
                    if (!compiledchunk.isLayerStarted(layer)) {
                        compiledchunk.setLayerStarted(layer);
                        bridge.rvPreRenderBlocks(bufferbuilder, blockpos);
                    }
                }
            } else if (gpuUse) {
                long phaseNs = System.nanoTime();
                GpuMeshCompute.Result result = GpuMeshCompute.get().dispatch(gpuInput, GPU_MESH_TABLE, x, y, z);
                long dispatchEndNs = System.nanoTime();
                gpuMeshDispatchNs += dispatchEndNs - phaseNs;
                gpuMeshInnerNs += result.uploadNs + result.encodeSubmitNs + result.mapWaitNs + result.resultCopyNs;
                gpuMeshUploadNs += result.uploadNs;
                gpuMeshEncodeNs += result.encodeSubmitNs;
                gpuMeshMapNs += result.mapWaitNs;
                gpuMeshCopyNs += result.resultCopyNs;
                if (result.notDispatchable()) {
                    // A resident-mode neighbour slot carried state the shader
                    // cannot reproduce — CPU emission was already skipped, so
                    // restart through the vanilla fallback.
                    throw new IllegalStateException("resident GPU section not dispatchable");
                }
                if (result.overflowed()) {
                    throw new IllegalStateException("GPU mesh output capacity overflow");
                }
                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    int j = layer.ordinal();
                    int vertices = result.layerVertices(j);
                    if (vertices == 0) {
                        continue;
                    }
                    BufferBuilder bufferbuilder = cacheBuilder.getWorldRendererByLayerId(j);
                    if (!compiledchunk.isLayerStarted(layer)) {
                        compiledchunk.setLayerStarted(layer);
                        bridge.rvPreRenderBlocks(bufferbuilder, blockpos);
                    }
                    bufferbuilder.addVertexData(result.layerVertexData(j));
                    aboolean[j] = true;
                }
                gpuMeshWriteNs += System.nanoTime() - dispatchEndNs;
                // Sync mode never consumes direct-output staging.
                result.releaseStaging();
            }

            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                if (aboolean[layer.ordinal()]) {
                    compiledchunk.setLayerUsed(layer);
                }

                if (compiledchunk.isLayerStarted(layer)) {
                    bridge.rvPostRenderBlocks(layer, x, y, z,
                            cacheBuilder.getWorldRendererByLayer(layer), compiledchunk);
                    if (dumpLayers != null) {
                        dumpLayers[layer.ordinal()] = com.rustvulkan.MeshDump.layerBytes(
                                cacheBuilder.getWorldRendererByLayer(layer));
                    }
                    if (gpuCpuLayers != null) {
                        gpuCpuLayers[layer.ordinal()] = com.rustvulkan.MeshDump.layerBytes(
                                cacheBuilder.getWorldRendererByLayer(layer));
                    }
                }
            }

            if (gpuResolved != null) {
                long captureStartNs = System.nanoTime();
                GpuMeshInput input = gpuInput != null ? gpuInput
                        : GpuMeshInput.capture(sectionWorld, blockpos, GPU_MESH_TABLE, gpuResolved,
                                GpuMeshCompute.residentEnabled());
                if (gpuInput == null) {
                    long captureEndNs = System.nanoTime();
                    gpuMeshPackNs += captureEndNs - captureStartNs;
                    gpuPackFillNs += input.fillLightNs;
                    gpuPackVolumeNs += input.volumePackNs;
                    gpuPackCopyNs += input.arrayCopyNs;
                    gpuPackGateNs += input.gateNs;
                }
                gpuMeshSections++;
                gpuMeshRenderableCells += input.renderableCells;
                gpuMeshEligibleCells += input.eligibleCells;
                if (input.dispatchable()) {
                    gpuMeshDispatchable++;
                } else if (gpuMeshFirstIneligible == null) {
                    gpuMeshFirstIneligible = input.firstIneligibility;
                }
                if (gpuCpuLayers != null) {
                    validateGpuSection(input, gpuCpuLayers, x, y, z, sectionWorld);
                }
                if ((gpuMeshSections & 0x3f) == 0) {
                    System.err.println("[gpumesher] audit sections=" + gpuMeshSections
                            + " dispatchable=" + gpuMeshDispatchable
                            + " cells=" + gpuMeshEligibleCells + "/" + gpuMeshRenderableCells
                            + " models=" + GPU_MESH_TABLE.modelCount()
                            + (GPU_VALIDATE_SECTIONS.get() == 0 ? ""
                                : " validate=" + GPU_VALIDATE_EXACT.get() + "/" + GPU_VALIDATE_SECTIONS.get()
                                    + " mismatches=" + GPU_VALIDATE_MISMATCHES.get()
                                    + " overflows=" + GPU_VALIDATE_OVERFLOWS.get())
                            + (gpuMeshFirstIneligible == null ? "" : " firstIneligible=" + gpuMeshFirstIneligible)
                            + (gpuMeshFirstMismatch == null ? "" : " firstMismatch=" + gpuMeshFirstMismatch)
                            + GpuMeshCompute.batchStats()
                            + String.format(java.util.Locale.ROOT,
                                " gpuMs[resolve/pack/dispatch/write]=%.3f/%.3f/%.3f/%.3f",
                                gpuMeshResolveNs / (gpuMeshSections * 1.0e6),
                                gpuMeshPackNs / (gpuMeshSections * 1.0e6),
                                gpuMeshDispatchNs / (gpuMeshSections * 1.0e6),
                                gpuMeshWriteNs / (gpuMeshSections * 1.0e6))
                            + String.format(java.util.Locale.ROOT,
                                " innerMs[up/enc/map/copy/lock]=%.3f/%.3f/%.3f/%.3f/%.3f",
                                gpuMeshUploadNs / (gpuMeshSections * 1.0e6),
                                gpuMeshEncodeNs / (gpuMeshSections * 1.0e6),
                                gpuMeshMapNs / (gpuMeshSections * 1.0e6),
                                gpuMeshCopyNs / (gpuMeshSections * 1.0e6),
                                (gpuMeshDispatchNs - gpuMeshInnerNs) / (gpuMeshSections * 1.0e6))
                            + String.format(java.util.Locale.ROOT,
                                " packMs[fill/vol/copy/gate]=%.3f/%.3f/%.3f/%.3f",
                                gpuPackFillNs / (gpuMeshSections * 1.0e6),
                                gpuPackVolumeNs / (gpuMeshSections * 1.0e6),
                                gpuPackCopyNs / (gpuMeshSections * 1.0e6),
                                gpuPackGateNs / (gpuMeshSections * 1.0e6)));
                }
            }

            if (dumpResolved != null) {
                dumpSection(sectionWorld, blockpos, dumpResolved, dumpLayers, x, y, z);
            }
            } catch (Throwable t) {
                // A layer buffer left mid-build makes the next compile's
                // begin() throw "Already building!" — close them so the
                // vanilla fallback can run.
                for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                    if (compiledchunk.isLayerStarted(layer)) {
                        try {
                            cacheBuilder.getWorldRendererByLayer(layer).finishDrawing();
                        } catch (Throwable ignored) {
                        }
                    }
                }
                throw t;
            }
        }

        compiledchunk.setVisibility(visgraph.computeVisibility());
        bridge.rvLockCompileTask().lock();

        try {
            Set<TileEntity> set1 = new HashSet<>(set);
            Set<TileEntity> set2 = new HashSet<>(bridge.rvSetTileEntities());
            set1.removeAll(bridge.rvSetTileEntities());
            set2.removeAll(set);
            bridge.rvSetTileEntities().clear();
            bridge.rvSetTileEntities().addAll(set);
            bridge.rvRenderGlobal().updateTileEntities(set2, set1);
        } finally {
            bridge.rvLockCompileTask().unlock();
        }
    }

    /** Per-worker fast path for the table's synchronized model registry. A
     * section reuses a few dozen state/model pairs thousands of times; only
     * genuinely new pairs cross the registry lock. */
    private static int gpuModelId(IBlockState extended, IBakedModel model) {
        java.util.IdentityHashMap<IBlockState, java.util.IdentityHashMap<IBakedModel, Integer>> outer = GPU_MODEL_IDS.get();
        java.util.IdentityHashMap<IBakedModel, Integer> inner = outer.get(extended);
        if (inner != null) {
            Integer cached = inner.get(model);
            if (cached != null) {
                return cached;
            }
        } else {
            inner = new java.util.IdentityHashMap<>();
            outer.put(extended, inner);
        }
        int id = GPU_MESH_TABLE.modelId(extended, model);
        inner.put(model, id);
        return id;
    }

    /** Resolves the same actual/extended state and model objects the CPU
     * compile would resolve, without emitting quads. This is the production
     * GPU prepass: model identity and weighted-random state are fixed before
     * input packing, while tile entities/visibility still use the normal
     * section traversal. */
    private static void resolveGpuModels(SectionWorld sectionWorld, BlockPos blockpos, BlockPos blockpos1,
            boolean debugWorld, BlockRendererDispatcher dispatcher, int[] gpuResolved) {
        for (BlockPos.MutableBlockPos pos : BlockPos.getAllInBoxMutable(blockpos, blockpos1)) {
            IBlockState raw = sectionWorld.getBlockState(pos);
            CellInfo info = cellInfo().computeIfAbsent(raw, CellInfo::new);
            if (info.layerMask == 0 || info.defaultInvisible
                    || info.renderType != net.minecraft.util.EnumBlockRenderType.MODEL) {
                continue;
            }
            IBlockState drawn = raw;
            if (!debugWorld && info.actualStateOverridden) {
                try {
                    drawn = raw.getActualState(sectionWorld, pos);
                } catch (Exception ignored) {
                }
            }
            IBakedModel model = dispatcher.getModelForState(drawn);
            IBlockState extended = info.extendedStateOverridden
                    ? drawn.getBlock().getExtendedState(drawn, sectionWorld, pos)
                    : drawn;
            if (extended != null) {
                int cx = pos.getX() - blockpos.getX();
                int cy = pos.getY() - blockpos.getY();
                int cz = pos.getZ() - blockpos.getZ();
                gpuResolved[cx + 16 * (cz + 16 * cy)] = gpuModelId(extended, model);
            }
        }
    }

    /** Blocking byte-exactness probe for the first compute slice. CPU output
     * remains authoritative; this only measures whether the production-packed
     * inputs and wgpu-native dispatch reproduce it. */
    private static void validateGpuSection(GpuMeshInput input, byte[][] cpuLayers,
            float cameraX, float cameraY, float cameraZ, SectionWorld world) {
        if (!input.dispatchable()) {
            return;
        }
        GpuMeshCompute compute = GpuMeshCompute.get();
        if (compute == null) {
            if (!gpuMeshLoggedMissingCompute) {
                gpuMeshLoggedMissingCompute = true;
                System.err.println("[gpumesher] validation requested but compute pipeline is unavailable");
            }
            return;
        }
        GPU_VALIDATE_SECTIONS.incrementAndGet();
        try {
            long dispatchStartNs = System.nanoTime();
            GpuMeshCompute.Result result = compute.dispatch(input, GPU_MESH_TABLE, cameraX, cameraY, cameraZ);
            result.releaseStaging();
            long dispatchEndNs = System.nanoTime();
            gpuMeshDispatchNs += dispatchEndNs - dispatchStartNs;
            gpuMeshInnerNs += result.uploadNs + result.encodeSubmitNs + result.mapWaitNs + result.resultCopyNs;
            gpuMeshUploadNs += result.uploadNs;
            gpuMeshEncodeNs += result.encodeSubmitNs;
            gpuMeshMapNs += result.mapWaitNs;
            gpuMeshCopyNs += result.resultCopyNs;
            if (result.notDispatchable()) {
                // Resident-mode dispatch fallback: count as skipped, like a
                // capture-time ineligible section.
                GPU_VALIDATE_SECTIONS.decrementAndGet();
                return;
            }
            if (result.overflowed()) {
                GPU_VALIDATE_OVERFLOWS.incrementAndGet();
                if (gpuMeshFirstMismatch == null) {
                    gpuMeshFirstMismatch = "dense/sorted capacity overflow";
                }
                return;
            }
            if (input.resident && GpuMeshCompute.residentHaloEnabled()) {
                // Resident/halo A/B: re-dispatch the same captured input with the
                // resident bit cleared and diff the two GPU results directly.
                input.resident = false;
                GpuMeshCompute.Result halo = compute.dispatch(input, GPU_MESH_TABLE,
                        cameraX, cameraY, cameraZ);
                halo.releaseStaging();
                input.resident = true;
                String xdiff = null;
                for (int layer = 0; layer < 4 && xdiff == null; layer++) {
                    int rv = result.layerVertices(layer), hv = halo.layerVertices(layer);
                    if (rv != hv) {
                        xdiff = "layer " + layer + " verts res=" + rv + " halo=" + hv;
                        break;
                    }
                    for (int w = 0; w < rv * 7; w++) {
                        int a = layer == 3 ? result.sortedWord(w) : result.denseWord(layer, w);
                        int b = layer == 3 ? halo.sortedWord(w) : halo.denseWord(layer, w);
                        if (a != b) {
                            xdiff = "layer " + layer + " word " + w + " res=0x"
                                    + Integer.toHexString(a) + " halo=0x" + Integer.toHexString(b);
                            break;
                        }
                    }
                }
                if (xdiff != null) {
                    System.err.println("[gpumesher] residentXdiff section=" + input.origin + " " + xdiff);
                }
            }
            String mismatch = compareGpuLayers(result, cpuLayers, input, world);
            if (mismatch == null) {
                GPU_VALIDATE_EXACT.incrementAndGet();
            } else {
                int mismatchNo = GPU_VALIDATE_MISMATCHES.incrementAndGet();
                if (gpuMeshFirstMismatch == null) {
                    gpuMeshFirstMismatch = mismatch;
                }
                if (mismatchNo <= 8) {
                    try {
                        java.nio.file.Path dir = java.nio.file.Paths.get("build", "gpumesher-mismatch");
                        java.nio.file.Files.createDirectories(dir);
                        java.io.DataOutputStream ds = new java.io.DataOutputStream(
                                new java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(
                                        dir.resolve("m" + mismatchNo + ".bin"))));
                        ds.writeInt(input.origin.getX());
                        ds.writeInt(input.origin.getY());
                        ds.writeInt(input.origin.getZ());
                        for (int layer = 0; layer < 4; layer++) {
                            int nv = result.layerVertices(layer);
                            ds.writeInt(nv);
                            for (int w = 0; w < nv * 7; w++) {
                                ds.writeInt(layer == 3 ? result.sortedWord(w) : result.denseWord(layer, w));
                            }
                        }
                        ds.writeInt(result.sortedQuads());
                        for (byte[] cpu : cpuLayers) {
                            ds.writeInt(cpu == null ? 0 : cpu.length);
                            if (cpu != null) {
                                ds.write(cpu);
                            }
                        }
                        ds.close();
                    } catch (Throwable ignored) {
                    }
                    String storeDiag = compute.verifyStore(input, GPU_MESH_TABLE, world);
                    System.err.println("[gpumesher] mismatch #" + mismatchNo + " section="
                            + input.origin + " " + mismatch.substring(0, Math.min(mismatch.length(), 700))
                            + (storeDiag == null ? "" : " store=" + storeDiag.substring(0, Math.min(storeDiag.length(), 500))));
                }
            }
        } catch (Throwable t) {
            GPU_VALIDATE_MISMATCHES.incrementAndGet();
            if (gpuMeshFirstMismatch == null) {
                gpuMeshFirstMismatch = "dispatch exception " + t;
            }
            if (GPU_VALIDATE_MISMATCHES.get() <= 2) {
                t.printStackTrace();
            }
        }
    }

    private static int combinedWithLight(int zeroLight, int lightValue) {
        int sky = zeroLight >>> 20;
        int block = (zeroLight >>> 4) & 0xfff;
        if (block < lightValue) {
            block = lightValue;
        }
        return sky << 20 | block << 4;
    }

    private static int shaderPackedLightAs(GpuMeshInput input, GpuMeshTable.Facts facts, int vslot) {
        if (facts.lightPackedKind == GpuMeshTable.LIGHT_CONSTANT) {
            return 15728880;
        }
        if (facts.lightPackedKind == GpuMeshTable.LIGHT_LIQUID) {
            int here = input.words[GpuMeshInput.SEC_COMBINED + vslot];
            int up = input.words[GpuMeshInput.SEC_COMBINED + vslot + 324];
            return Math.max(here & 0xff, up & 0xff)
                    | Math.max((here >> 16) & 0xff, (up >> 16) & 0xff) << 16;
        }
        int packed = combinedWithLight(input.words[GpuMeshInput.SEC_COMBINED + vslot], facts.lightValue);
        if (packed == 0 && (facts.classBits & GpuMeshTable.CLASS_SLAB) != 0) {
            int below = vslot - 324;
            IBlockState belowState = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + below]);
            GpuMeshTable.Facts belowFacts = GPU_MESH_TABLE.facts(belowState);
            packed = combinedWithLight(input.words[GpuMeshInput.SEC_COMBINED + below], belowFacts.lightValue);
        }
        return packed;
    }

    private static int shaderPackedLightAt(GpuMeshInput input, int vslot) {
        IBlockState state = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + vslot]);
        return shaderPackedLightAs(input, GPU_MESH_TABLE.facts(state), vslot);
    }

    private static int countMatrixDiffs(GpuMeshInput input, SectionWorld world, int cx, int cy, int cz) {
        if (cx < 0 || cx > 15 || cy < 0 || cy > 15 || cz < 0 || cz > 15) {
            return -1;
        }
        int diffs = 0;
        int baseX = input.origin.getX() + cx;
        int baseY = input.origin.getY() + cy;
        int baseZ = input.origin.getZ() + cz;
        int vslot = (cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1));
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int slot = vslot + dx + 18 * dz + 324 * dy;
                    mp.setPos(baseX + dx, baseY + dy, baseZ + dz);
                    IBlockState nstate = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + slot]);
                    GpuMeshTable.Facts nfacts = GPU_MESH_TABLE.facts(nstate);
                    if (world.lightPacked(mp) != shaderPackedLightAt(input, slot)
                            || (world.lightOpaque(mp) != (nfacts.lightOpacity < 15 ? 1 : 0))
                            || world.lightAo(mp) != nfacts.aoLightValue) {
                        diffs++;
                    }
                }
            }
        }
        return diffs;
    }

    private static String mismatchDetail(GpuMeshCompute.Result result, byte[] cpu, int layer,
            int word, GpuMeshInput input, SectionWorld world) {
        int vertex = word / 7;
        int element = word % 7;
        java.nio.ByteBuffer cpuBuf = java.nio.ByteBuffer.wrap(cpu).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        int[] gpu = new int[7];
        int[] expected = new int[7];
        for (int i = 0; i < 7; i++) {
            int w = vertex * 7 + i;
            gpu[i] = layer == 3 ? result.sortedWord(w) : result.denseWord(layer, w);
            expected[i] = cpuBuf.getInt(w * 4);
        }
        float px = Float.intBitsToFloat(gpu[0]);
        float py = Float.intBitsToFloat(gpu[1]);
        float pz = Float.intBitsToFloat(gpu[2]);
        int cx = Math.max(0, Math.min(15, (int) Math.floor(px)));
        int cy = Math.max(0, Math.min(15, (int) Math.floor(py)));
        int cz = Math.max(0, Math.min(15, (int) Math.floor(pz)));
        int vslot = (cx + 1) + 18 * ((cz + 1) + 18 * (cy + 1));
        IBlockState state = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + vslot]);
        GpuMeshTable.Facts facts = GPU_MESH_TABLE.facts(state);
        BlockPos pos = new BlockPos(input.origin.getX() + cx, input.origin.getY() + cy, input.origin.getZ() + cz);
        int hostPacked = state.getPackedLightmapCoords(world, pos);
        int shaderPacked = shaderPackedLightAt(input, vslot);
        StringBuilder out = new StringBuilder();
        out.append(" v").append(vertex).append('/').append(element)
                .append(" pos=").append(px).append(',').append(py).append(',').append(pz)
                .append(" cell=").append(cx).append(',').append(cy).append(',').append(cz)
                .append(' ').append(facts.registryName)
                .append(" aoEnabled=").append(Minecraft.isAmbientOcclusionEnabled())
                .append(" modelAo=").append(GPU_MESH_TABLE.modelsSnapshot()
                        .get(input.words[GpuMeshInput.SEC_RES + cx + 16 * (cz + 16 * cy)]) != null
                        && GPU_MESH_TABLE.modelsSnapshot()
                            .get(input.words[GpuMeshInput.SEC_RES + cx + 16 * (cz + 16 * cy)]).ambientOcclusion)
                .append(" kind=").append(facts.lightPackedKind)
                .append(" lv=").append(facts.lightValue)
                .append(" op=").append(facts.lightOpacity)
                .append(" ao=").append(facts.aoLightValue)
                .append(" hostPacked=0x").append(Integer.toHexString(hostPacked))
                .append(" shaderPacked=0x").append(Integer.toHexString(shaderPacked))
                .append(" combined=0x").append(Integer.toHexString(input.words[GpuMeshInput.SEC_COMBINED + vslot]))
                .append(" flatDiffs=");
        BlockPos.MutableBlockPos mpFlat = new BlockPos.MutableBlockPos();
        int flatDiffs = 0;
        for (int side = -1; side < 6; side++) {
            int dx = side < 0 ? 0 : EnumFacing.values()[side].getXOffset();
            int dy = side < 0 ? 0 : EnumFacing.values()[side].getYOffset();
            int dz = side < 0 ? 0 : EnumFacing.values()[side].getZOffset();
            int slot = vslot + dx + 18 * dz + 324 * dy;
            mpFlat.setPos(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
            int host = state.getPackedLightmapCoords(world, mpFlat);
            int shader = shaderPackedLightAs(input, facts, slot);
            if (host != shader) {
                flatDiffs++;
                out.append('[').append(side).append(" h=0x").append(Integer.toHexString(host))
                        .append("/s=0x").append(Integer.toHexString(shader)).append(']');
            }
        }
        if (flatDiffs == 0) {
            out.append("none");
        }
        out.append(" lightDiffs=");
        int diffs = 0;
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int slot = vslot + dx + 18 * dz + 324 * dy;
                    mp.setPos(pos.getX() + dx, pos.getY() + dy, pos.getZ() + dz);
                    int host = world.lightPacked(mp);
                    int shader = shaderPackedLightAt(input, slot);
                    IBlockState nstate = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + slot]);
                    GpuMeshTable.Facts nfacts = GPU_MESH_TABLE.facts(nstate);
                    int hostOpaque = world.lightOpaque(mp);
                    int shaderOpaque = nfacts.lightOpacity < 15 ? 1 : 0;
                    if (host != shader || hostOpaque != shaderOpaque) {
                        diffs++;
                        if (diffs <= 8) {
                            out.append('[').append(dx).append(',').append(dy).append(',').append(dz)
                                    .append(' ').append(nfacts.registryName)
                                    .append(" h=0x").append(Integer.toHexString(host))
                                    .append("/s=0x").append(Integer.toHexString(shader))
                                    .append(" t=").append(hostOpaque).append('/').append(shaderOpaque)
                                    .append(']');
                        }
                    }
                }
            }
        }
        if (diffs == 0) {
            out.append("none");
        }
        out.append(" candidates=");
        for (int ay = 0; ay <= 1; ay++) {
            for (int az = 0; az <= 1; az++) {
                for (int ax = 0; ax <= 1; ax++) {
                    int acx = cx - ax;
                    int acy = cy - ay;
                    int acz = cz - az;
                    int count = countMatrixDiffs(input, world, acx, acy, acz);
                    if (count >= 0) {
                        int av = (acx + 1) + 18 * ((acz + 1) + 18 * (acy + 1));
                        IBlockState astate = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + av]);
                        out.append('[').append(acx).append(',').append(acy).append(',').append(acz)
                                .append(' ').append(astate.getBlock().getRegistryName())
                                .append(':').append(count).append(']');
                    }
                }
            }
        }
        out.append(" aoDiffs=");
        int aoDiffs = 0;
        for (int ay = 0; ay <= 1; ay++) {
            for (int az = 0; az <= 1; az++) {
                for (int ax = 0; ax <= 1; ax++) {
                    int acx = cx - ax, acy = cy - ay, acz = cz - az;
                    if (acx < 0 || acx > 15 || acy < 0 || acy > 15 || acz < 0 || acz > 15) {
                        continue;
                    }
                    int av = (acx + 1) + 18 * ((acz + 1) + 18 * (acy + 1));
                    IBlockState astate = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + av]);
                    BlockPos apos = new BlockPos(input.origin.getX() + acx, input.origin.getY() + acy,
                            input.origin.getZ() + acz);
                    Emit aEmit = EMIT.get();
                    updateLightMatrix(aEmit, world, astate, apos);
                    for (int nf = 0; nf < 6; nf++) {
                        EnumFacing f = EnumFacing.values()[nf];
                        float lx = px - acx - .5f + f.getXOffset() * .5f;
                        float ly = py - acy - .5f + f.getYOffset() * .5f;
                        float lz = pz - acz - .5f + f.getZOffset() * .5f;
                        int lli = latticeIndex(lx, ly, lz);
                        if (lli >= 0) {
                            out.append("{c").append(acx).append(',').append(acy).append(',').append(acz)
                                    .append(" f").append(nf).append(" ao=")
                                    .append(Integer.toHexString(Float.floatToRawIntBits(latticeAo(aEmit.light, lli))))
                                    .append('}');
                        }
                    }
                    int li = 0;
                    for (int x = 0; x < 3; x++) {
                        for (int y = 0; y < 3; y++) {
                            for (int z = 0; z < 3; z++) {
                                int slot = av + (x - 1) + 18 * (z - 1) + 324 * (y - 1);
                                GpuMeshTable.Facts sf = GPU_MESH_TABLE.facts(
                                        Block.getStateById(input.words[GpuMeshInput.SEC_RAW + slot]));
                                int gpuAo = Float.floatToRawIntBits(sf.aoLightValue);
                                int gpuT = sf.lightOpacity < 15 ? 1 : 0;
                                int cpuAo = Float.floatToRawIntBits(aEmit.light.ao[li]);
                                if (gpuAo != cpuAo || gpuT != aEmit.light.t[li]) {
                                    aoDiffs++;
                                    if (aoDiffs <= 6) {
                                        out.append('[').append(acx).append(',').append(acy).append(',').append(acz)
                                                .append(" d").append(x - 1).append(',').append(y - 1).append(',').append(z - 1)
                                                .append(" ao g/c=").append(Integer.toHexString(gpuAo)).append('/')
                                                .append(Integer.toHexString(cpuAo)).append(" t=").append(gpuT).append('/')
                                                .append(aEmit.light.t[li]).append(']');
                                    }
                                }
                                li++;
                            }
                        }
                    }
                }
            }
        }
        if (aoDiffs == 0) {
            out.append("none");
        }
        out.append(" matrix=");
        for (int dy = -1; dy <= 1; dy++) {
            for (int dz = -1; dz <= 1; dz++) {
                for (int dx = -1; dx <= 1; dx++) {
                    int slot = vslot + dx + 18 * dz + 324 * dy;
                    int packed = shaderPackedLightAt(input, slot);
                    IBlockState nstate = Block.getStateById(input.words[GpuMeshInput.SEC_RAW + slot]);
                    GpuMeshTable.Facts nfacts = GPU_MESH_TABLE.facts(nstate);
                    out.append(Integer.toHexString(packed)).append(',')
                            .append(nfacts.lightOpacity < 15 ? 1 : 0).append(',')
                            .append(Integer.toHexString(Float.floatToRawIntBits(nfacts.aoLightValue))).append(';');
                }
            }
        }
        Emit debugEmit = EMIT.get();
        updateLightMatrix(debugEmit, world, state, pos);
        out.append(" cpuS=");
        for (float v : debugEmit.light.skyLight) {
            out.append(Integer.toHexString(Float.floatToRawIntBits(v))).append(',');
        }
        out.append(" cpuB=");
        for (float v : debugEmit.light.blockLight) {
            out.append(Integer.toHexString(Float.floatToRawIntBits(v))).append(',');
        }
        out.append(" gpu=");
        for (int v : gpu) {
            out.append(Integer.toHexString(v)).append(' ');
        }
        out.append("cpu=");
        for (int v : expected) {
            out.append(Integer.toHexString(v)).append(' ');
        }
        return out.toString();
    }

    private static String compareGpuLayers(GpuMeshCompute.Result result, byte[][] cpuLayers,
            GpuMeshInput input, SectionWorld world) {
        for (int layer = 0; layer < 4; layer++) {
            byte[] cpu = cpuLayers[layer];
            int cpuBytes = cpu == null ? 0 : cpu.length;
            int vertices = result.layerVertices(layer);
            java.nio.ByteBuffer cpuBuf = java.nio.ByteBuffer.wrap(cpu == null ? new byte[0] : cpu)
                    .order(java.nio.ByteOrder.LITTLE_ENDIAN);
            if (vertices * 28 != cpuBytes) {
                int shared = Math.min(vertices * 7, cpuBytes / 4);
                for (int word = 0; word < shared; word++) {
                    int gpu = layer == 3 ? result.sortedWord(word) : result.denseWord(layer, word);
                    int expected = cpuBuf.getInt(word * 4);
                    if (gpu != expected) {
                        return "layer " + layer + " byte count gpu=" + (vertices * 28) + " cpu=" + cpuBytes
                                + " firstDiff word " + word + " gpu=0x" + Integer.toHexString(gpu)
                                + " cpu=0x" + Integer.toHexString(expected)
                                + mismatchDetail(result, cpu, layer, word, input, world);
                    }
                }
                return "layer " + layer + " byte count gpu=" + (vertices * 28) + " cpu=" + cpuBytes
                        + " sharedPrefixExact";
            }
            if (layer == 3 && result.sortedQuads() * 4 != vertices) {
                return "layer 3 sorted quad count gpuQuads=" + result.sortedQuads()
                        + " denseVertices=" + vertices;
            }
            int words = vertices * 7;
            for (int word = 0; word < words; word++) {
                int gpu = layer == 3 ? result.sortedWord(word) : result.denseWord(layer, word);
                int expected = cpuBuf.getInt(word * 4);
                if (gpu != expected) {
                    return "layer " + layer + " word " + word + " gpu=0x" + Integer.toHexString(gpu)
                            + " cpu=0x" + Integer.toHexString(expected)
                            + mismatchDetail(result, cpu, layer, word, input, world);
                }
            }
        }
        return null;
    }

    /** Assembles the meshdump input volume for one finished compile: forces
     * the whole 18³ light volume memoized, then dumps raw ids, light/ao
     * arrays, biome ids and the resolved-cell map. Replay-harness input. */
    private static void dumpSection(SectionWorld world, BlockPos origin,
            int[] resolved, byte[][] layers, float cameraX, float cameraY, float cameraZ) {
        // Force the full light volume so the arrays are complete (memoized —
        // entries the compile already filled cost nothing).
        BlockPos.MutableBlockPos mp = new BlockPos.MutableBlockPos();
        for (int cy = 0; cy < 16; cy++) {
            for (int cz = 0; cz < 16; cz++) {
                for (int cx = 0; cx < 16; cx++) {
                    world.fillLightVolume(origin.getX() + cx, origin.getY() + cy, origin.getZ() + cz);
                }
            }
        }
        int[] rawIds = new int[18 * 18 * 18];
        int[] combinedLight = new int[18 * 18 * 18];
        byte[] biomeIds = new byte[18 * 18];
        for (int y = 0; y < 18; y++) {
            for (int z = 0; z < 18; z++) {
                for (int x = 0; x < 18; x++) {
                    mp.setPos(origin.getX() + x - 1, origin.getY() + y - 1, origin.getZ() + z - 1);
                    IBlockState state = world.getBlockState(mp);
                    int slot = x + 18 * (z + 18 * y);
                    rawIds[slot] = Block.getStateId(state);
                    combinedLight[slot] = world.getCombinedLight(mp, 0);
                    com.rustvulkan.MeshDump.exportState(state);
                    if (y == 0) {
                        biomeIds[x + 18 * z] = (byte) com.rustvulkan.MeshDump.biomeId(world.getBiome(mp));
                    }
                }
            }
        }
        if (com.rustvulkan.MeshDump.enabled()) {
            world.fillAllLightData();
        }
        int[] light = world.lightDataArray();
        float[] ao = world.aoDataArray();
        com.rustvulkan.MeshDump.dump(origin, rawIds,
                light == null ? new int[18 * 18 * 18] : light,
                combinedLight,
                ao == null ? new float[18 * 18 * 18] : ao,
                biomeIds, resolved, layers, com.rustvulkan.MeshDump.tintEntries(),
                cameraX, cameraY, cameraZ);
    }

    /**
     * Equivalent of {@code ForgeBlockModelRenderer.render(...)} for one
     * (cell, layer): same quad order (general first, then faces), same
     * {@code updateBlockInfo} lazily before the first non-empty list — except
     * it runs at most once per cell instead of once per list, which is
     * byte-identical because {@code BlockInfo} depends only on
     * (world, state, pos).
     */
    private static boolean emitModel(Emit emit, SectionWorld world, IBakedModel model,
            IBlockState state, BlockPos pos, BufferBuilder buffer, boolean smooth, long rand) {
        VertexLighterFlat lighter = smooth ? emit.smooth : emit.flat;
        emit.consumer.setBuffer(buffer);
        lighter.setParent(emit.consumer);
        lighter.setWorld(world);
        lighter.setState(state);
        lighter.setBlockPos(pos);

        boolean empty = true;
        boolean colorDisabled = buffer.isColorDisabled();
        List<BakedQuad> quads = model.getQuads(state, null, rand);
        if (!quads.isEmpty()) {
            for (BakedQuad quad : quads) {
                emitQuad(emit, world, state, pos, buffer, quad, colorDisabled, smooth, lighter);
            }
            empty = false;
        }
        for (EnumFacing side : EnumFacing.values()) {
            quads = model.getQuads(state, side, rand);
            if (!quads.isEmpty() && state.shouldSideBeRendered(world, pos, side)) {
                for (BakedQuad quad : quads) {
                    emitQuad(emit, world, state, pos, buffer, quad, colorDisabled, smooth, lighter);
                }
                empty = false;
            }
        }
        return !empty;
    }

    private static void ensureInfo(Emit emit, VertexLighterFlat lighter) {
        if (!emit.infoDone) {
            lighter.updateBlockInfo();
            emit.infoDone = true;
        }
    }

    private static void ensureLight(Emit emit, SectionWorld world, IBlockState state,
            BlockPos pos, boolean smooth) {
        if (emit.lightDone) {
            return;
        }
        emit.lightDone = true;
        CellLight cl = emit.light;
        Vec3d offset = state.getOffset(world, pos);
        cl.shx = (float) offset.x;
        cl.shy = (float) offset.y;
        cl.shz = (float) offset.z;
        cl.cachedTint = -1;
        cl.cachedMultiplier = -1;
        if (!smooth) {
            cl.full = state.isFullCube();
            cl.packed[0] = state.getPackedLightmapCoords(world, pos);
            for (EnumFacing side : EnumFacing.values()) {
                cl.packed[side.ordinal() + 1] = state.getPackedLightmapCoords(world,
                        emit.mp.setPos(pos.getX() + side.getXOffset(),
                                pos.getY() + side.getYOffset(),
                                pos.getZ() + side.getZOffset()));
            }
        } else {
            updateLightMatrix(emit, world, state, pos);
        }
    }

    /** Port of {@code BlockInfo.updateLightMatrix}: the 3×3×3 neighbourhood
     * folded into per-axis light/AO tables. Light samples come from
     * {@link SectionWorld}'s memoized per-position data — identical values,
     * computed once per position per section instead of once per adjacent
     * cell. */
    private static void updateLightMatrix(Emit emit, SectionWorld world, IBlockState state, BlockPos pos) {
        CellLight cl = emit.light;
        int ox = pos.getX(), oy = pos.getY(), oz = pos.getZ();
        int base = world.fillLightVolume(ox, oy, oz);
        int li = 0;
        if (base >= 0) {
            // Volume path: the whole 3x3x3 neighbourhood is already in the
            // section's flat arrays — direct strided reads, no per-position
            // bounds/slot re-computation. Values identical to the accessors.
            int[] ld = world.lightDataArray();
            float[] ad = world.aoDataArray();
            for (int x = 0; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    int row = base + x + y * SectionWorld.STRIDE_Y;
                    for (int z = 0; z <= 2; z++) {
                        int i = row + z * SectionWorld.STRIDE_Z;
                        int v = ld[i];
                        int brightness = v >>> 1;
                        cl.t[li] = v & 1;
                        cl.s[li] = (brightness >> 0x14) & 0xF;
                        cl.b[li] = (brightness >> 0x04) & 0xF;
                        cl.ao[li] = ad[i];
                        li++;
                    }
                }
            }
        } else {
            for (int x = 0; x <= 2; x++) {
                for (int y = 0; y <= 2; y++) {
                    for (int z = 0; z <= 2; z++) {
                        emit.mp.setPos(ox + x - 1, oy + y - 1, oz + z - 1);
                        int brightness = world.lightPacked(emit.mp);
                        cl.t[li] = world.lightOpaque(emit.mp);
                        cl.s[li] = (brightness >> 0x14) & 0xF;
                        cl.b[li] = (brightness >> 0x04) & 0xF;
                        cl.ao[li] = world.lightAo(emit.mp);
                        li++;
                    }
                }
            }
        }
        for (EnumFacing side : EnumFacing.values()) {
            if (!state.doesSideBlockRendering(world, pos, side)) {
                int x = side.getXOffset() + 1;
                int y = side.getYOffset() + 1;
                int z = side.getZOffset() + 1;
                int si = x * 9 + y * 3 + z;
                int ci = 9 + 3 + 1;
                cl.s[si] = Math.max(cl.s[ci] - 1, cl.s[si]);
                cl.b[si] = Math.max(cl.b[ci] - 1, cl.b[si]);
            }
        }
        for (int x = 0; x < 2; x++) {
            for (int y = 0; y < 2; y++) {
                for (int z = 0; z < 2; z++) {
                    int x1 = x * 2;
                    int y1 = y * 2;
                    int z1 = z * 2;
                    int xyz = x1 * 9 + y1 * 3 + z1;
                    int xz1 = x1 * 9 + 3 + z1;
                    int xy1 = x1 * 9 + y1 * 3 + 1;
                    int yz1 = 9 + y1 * 3 + z1;
                    int x01 = x1 * 9 + 3 + 1;
                    int y01 = 9 + y1 * 3 + 1;
                    int z01 = 9 + 3 + z1;
                    // s/b/t lookups, flat-indexed (same names/order as BlockInfo)
                    int sxyz = cl.s[xyz], bxyz = cl.b[xyz];
                    int txz = cl.t[xz1], txy = cl.t[xy1], tyz = cl.t[yz1];
                    int sxz = cl.s[xz1], sxy = cl.s[xy1], syz = cl.s[yz1];
                    int bxz = cl.b[xz1], bxy = cl.b[xy1], byz = cl.b[yz1];
                    int sx = cl.s[x01], sy = cl.s[y01], sz = cl.s[z01];
                    int bx = cl.b[x01], by = cl.b[y01], bz = cl.b[z01];
                    int tx = cl.t[x01], ty = cl.t[y01], tz = cl.t[z01];
                    int txyz = cl.t[xyz];
                    int o = x * 4 + y * 2 + z;
                    cl.skyLight[o] = combine(sx, sxz, sxy, (txz | txy) != 0 ? sxyz : sx,
                            tx, txz, txy, (txz | txy) != 0 ? txyz : tx);
                    cl.blockLight[o] = combine(bx, bxz, bxy, (txz | txy) != 0 ? bxyz : bx,
                            tx, txz, txy, (txz | txy) != 0 ? txyz : tx);
                    cl.skyLight[8 + o] = combine(sy, sxy, syz, (txy | tyz) != 0 ? sxyz : sy,
                            ty, txy, tyz, (txy | tyz) != 0 ? txyz : ty);
                    cl.blockLight[8 + o] = combine(by, bxy, byz, (txy | tyz) != 0 ? bxyz : by,
                            ty, txy, tyz, (txy | tyz) != 0 ? txyz : ty);
                    cl.skyLight[16 + o] = combine(sz, syz, sxz, (tyz | txz) != 0 ? sxyz : sz,
                            tz, tyz, txz, (tyz | txz) != 0 ? txyz : tz);
                    cl.blockLight[16 + o] = combine(bz, byz, bxz, (tyz | txz) != 0 ? bxyz : bz,
                            tz, tyz, txz, (tyz | txz) != 0 ? txyz : tz);
                }
            }
        }
    }

    /** Port of {@code BlockInfo.combine}. */
    private static float combine(int c, int s1, int s2, int s3, int t0, int t1, int t2, int t3) {
        if (c == 0 && t0 == 0) c = Math.max(0, Math.max(s1, s2) - 1);
        if (s1 == 0 && t1 == 0) s1 = Math.max(0, c - 1);
        if (s2 == 0 && t2 == 0) s2 = Math.max(0, c - 1);
        if (s3 == 0 && t3 == 0) s3 = Math.max(0, Math.max(s1, s2) - 1);
        return (float) (c + s1 + s2 + s3) * 0x20 / (4 * 0xFFFF);
    }

    // ---- Generic-format fused decode -------------------------------------
    // The ITEM fast path hardcodes that format's int layout; any other
    // standard format (BLOCK, custom arrangements of the standard element
    // types) is decoded with the exact semantics of LightUtil.unpack and
    // emitted through the same math, driven by a per-format decode plan.
    // Quads whose class overrides pipe() beyond BakedQuad must pipe — their
    // behaviour is unknowable — as must formats using element types outside
    // {FLOAT, UBYTE, USHORT, BYTE, SHORT}. Both checks are cached and only
    // run for quads that fail the ITEM gate, so standard quads pay nothing.

    /** Element decode info: byte offset within one vertex + type data. */
    private static final class ElemInfo {
        int byteOff;
        int type;   // VertexFormatElement.EnumType ordinal
        int size;   // bytes per component
        int mask;
        int count;
    }

    private static final class QuadPlan {
        final ElemInfo pos = new ElemInfo();
        final ElemInfo color = new ElemInfo();
        final ElemInfo uv0 = new ElemInfo();
        final ElemInfo uv1 = new ElemInfo();
        final ElemInfo normal = new ElemInfo();
        boolean hasColor;
        boolean hasUv0;
        boolean hasUv1;
        boolean hasNormal;
        boolean valid;
    }

    private static final Map<net.minecraft.client.renderer.vertex.VertexFormat, QuadPlan> QUAD_PLANS =
            new ConcurrentHashMap<>();
    private static final Map<Class<?>, Boolean> PIPE_OVERRIDDEN = new ConcurrentHashMap<>();

    private static boolean pipeOverridden(Emit emit, Class<?> cls) {
        if (cls == emit.lastPipeClass) {
            return emit.lastPipeVal;
        }
        Boolean cached = PIPE_OVERRIDDEN.get(cls);
        boolean result;
        if (cached != null) {
            result = cached;
        } else {
            result = pipeOverriddenSlow(cls);
        }
        emit.lastPipeClass = cls;
        emit.lastPipeVal = result;
        return result;
    }

    private static boolean pipeOverriddenSlow(Class<?> cls) {
        boolean overridden = true;
        try {
            overridden = cls.getMethod("pipe",
                    net.minecraftforge.client.model.pipeline.IVertexConsumer.class).getDeclaringClass()
                    != BakedQuad.class;
        } catch (Throwable t) {
            overridden = true;
        }
        PIPE_OVERRIDDEN.put(cls, overridden);
        return overridden;
    }

    private static boolean fillElem(ElemInfo info, net.minecraft.client.renderer.vertex.VertexFormatElement el) {
        int type = el.getType().ordinal();
        // Only the types we replicate unpack() exactly for; UINT/INT are
        // essentially never used in baked quads and fall back to pipe().
        if (type != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.FLOAT.ordinal()
                && type != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.UBYTE.ordinal()
                && type != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.USHORT.ordinal()
                && type != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.BYTE.ordinal()
                && type != net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.SHORT.ordinal()) {
            return false;
        }
        info.type = type;
        info.size = el.getType().getSize();
        info.mask = (256 << (8 * (info.size - 1))) - 1;
        info.count = el.getElementCount();
        return true;
    }

    private static QuadPlan planFor(net.minecraft.client.renderer.vertex.VertexFormat format) {
        QuadPlan cached = QUAD_PLANS.get(format);
        if (cached != null) {
            return cached.valid ? cached : null;
        }
        QuadPlan plan = new QuadPlan();
        plan.valid = true;
        int count = format.getElementCount();
        for (int e = 0; e < count && plan.valid; e++) {
            net.minecraft.client.renderer.vertex.VertexFormatElement el = format.getElement(e);
            ElemInfo target = null;
            switch (el.getUsage()) {
                case POSITION: target = plan.pos; break;
                case COLOR: target = plan.color; break;
                case UV: target = el.getIndex() == 1 ? plan.uv1 : (el.getIndex() == 0 ? plan.uv0 : null); break;
                case NORMAL: target = plan.normal; break;
                default: break;
            }
            if (target != null) {
                if (!fillElem(target, el)) {
                    plan.valid = false;
                    break;
                }
                target.byteOff = format.getOffset(e);
                if (target == plan.pos) {
                    if (el.getElementCount() < 3) {
                        plan.valid = false;
                    }
                } else if (target == plan.color) {
                    plan.hasColor = true;
                } else if (target == plan.uv0) {
                    plan.hasUv0 = true;
                } else if (target == plan.uv1) {
                    plan.hasUv1 = true;
                } else if (target == plan.normal) {
                    plan.hasNormal = true;
                }
            }
        }
        QUAD_PLANS.put(format, plan);
        return plan.valid ? plan : null;
    }

    /** Exact port of one component of {@code LightUtil.unpack}. */
    private static float dec(int[] from, int vertexStartBytes, ElemInfo info, int i) {
        if (i >= info.count) {
            return 0f;
        }
        int pos = vertexStartBytes + info.byteOff + info.size * i;
        int index = pos >> 2;
        int offset = pos & 3;
        int bits = from[index];
        bits = bits >>> (offset * 8);
        if ((pos + info.size - 1) / 4 != index) {
            bits |= from[index + 1] << ((4 - offset) * 8);
        }
        bits &= info.mask;
        if (info.type == net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.FLOAT.ordinal()) {
            return Float.intBitsToFloat(bits);
        }
        if (info.type == net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.UBYTE.ordinal()
                || info.type == net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.USHORT.ordinal()) {
            return (float) bits / info.mask;
        }
        if (info.type == net.minecraft.client.renderer.vertex.VertexFormatElement.EnumType.BYTE.ordinal()) {
            return ((float) (byte) bits) / (info.mask >> 1);
        }
        // SHORT
        return ((float) (short) bits) / (info.mask >> 1);
    }

    /** Per-quad dispatch: standard baked quads take the fused path, anything
     * else (custom formats, UnpackedBakedQuad, pipe() overrides) goes through
     * the real lighter exactly as before. */
    private static void emitQuad(Emit emit, SectionWorld world, IBlockState state, BlockPos pos,
            BufferBuilder buffer, BakedQuad quad, boolean colorDisabled, boolean smooth,
            VertexLighterFlat lighter) {
        if (FASTMESH_TIER >= 5 && quad instanceof BakedQuad
                && quad.getFormat() == DefaultVertexFormats.ITEM
                && quad.getVertexData().length == 28
                && !pipeOverridden(emit, quad.getClass())) {
            fusedQuads++;
            ensureLight(emit, world, state, pos, smooth);
            fastQuad(emit, world, state, pos, buffer, (BakedQuad) quad, colorDisabled, smooth);
        } else if (FASTMESH_TIER >= 5 && quad instanceof BakedQuad
                && !pipeOverridden(emit, quad.getClass())
                && planFor(quad.getFormat()) != null
                && quad.getVertexData().length == quad.getFormat().getSize() / 4 * 4) {
            fusedQuads++;
            ensureLight(emit, world, state, pos, smooth);
            fastQuadGeneric(emit, world, state, pos, buffer, (BakedQuad) quad,
                    colorDisabled, smooth, planFor(quad.getFormat()));
        } else {
            pipedQuads++;
            // Forge's updateBlockInfo (its own 3x3x3 sampling) only exists
            // for this path — computed lazily on the first piped quad of the
            // cell instead of once per quad list, since fused quads never
            // touch the lighter (~99.97% of quads). Bit-identical: BlockInfo
            // depends only on (world, state, pos).
            ensureInfo(emit, lighter);
            quad.pipe(lighter);
        }
    }

    /**
     * Fused port of {@code VertexLighterFlat/SmoothAo.processQuad} +
     * {@code QuadGatheringTransformer} + {@code VertexBufferConsumer} for a
     * standard {@link DefaultVertexFormats#ITEM}-format {@link BakedQuad}:
     * decodes the packed vertex ints once, runs the identical lighting math,
     * and writes the identical 7-int-per-vertex block directly. Per-vertex
     * normals come from the quad's NORMAL_3B element (cross-product fallback
     * only when vertex 0 unpacks to exactly (-1,-1,-1), matching
     * processQuad); ITEM quads carry no UV1 element so no baked-lightmap
     * max() applies. Every float op mirrors the original order.
     */
    private static void fastQuad(Emit emit, SectionWorld world, IBlockState state, BlockPos pos,
            BufferBuilder buffer, BakedQuad quad, boolean colorDisabled, boolean smooth) {
        CellLight cl = emit.light;
        int[] vd = quad.getVertexData();
        int[] out = emit.quadInts;

        // Per-vertex normals from NORMAL_3B (signed byte / 127), or the
        // generated face normal when vertex 0 is exactly (-1,-1,-1).
        float gnx = 0, gny = 0, gnz = 0;
        boolean genNormal = true;
        {
            int n0 = vd[6];
            float nx0 = (float) (byte) (n0 & 0xFF) / 127;
            float ny0 = (float) (byte) ((n0 >>> 8) & 0xFF) / 127;
            float nz0 = (float) (byte) ((n0 >>> 16) & 0xFF) / 127;
            if (nx0 != -1f || ny0 != -1f || nz0 != -1f) {
                genNormal = false;
            }
        }
        if (genNormal) {
            // v1 = pos3 - pos1, v2 = pos2 - pos0, result = v2 x v1 with
            // javax.vecmath cross/normalize semantics (verified against
            // vecmath-1.5.2 bytecode).
            float ax = Float.intBitsToFloat(vd[21]) - Float.intBitsToFloat(vd[7]);
            float ay = Float.intBitsToFloat(vd[22]) - Float.intBitsToFloat(vd[8]);
            float az = Float.intBitsToFloat(vd[23]) - Float.intBitsToFloat(vd[9]);
            float bx = Float.intBitsToFloat(vd[14]) - Float.intBitsToFloat(vd[0]);
            float by = Float.intBitsToFloat(vd[15]) - Float.intBitsToFloat(vd[1]);
            float bz = Float.intBitsToFloat(vd[16]) - Float.intBitsToFloat(vd[2]);
            gnx = by * az - bz * ay;
            gny = ax * bz - az * bx;
            gnz = bx * ay - by * ax;
            float nlen = (float) (1.0 / Math.sqrt((double) (gnx * gnx + gny * gny + gnz * gnz)));
            gnx *= nlen;
            gny *= nlen;
            gnz *= nlen;
        }

        int tint = quad.hasTintIndex() ? quad.getTintIndex() : -1;
        int multiplier = -1;
        if (tint != -1) {
            if (cl.cachedTint == tint) {
                multiplier = cl.cachedMultiplier;
            } else {
                cl.cachedTint = tint;
                cl.cachedMultiplier = emit.colors.colorMultiplier(state, world, pos, tint);
                multiplier = cl.cachedMultiplier;
}
}
if (tint != -1 && com.rustvulkan.MeshDump.ACTIVE) {
    com.rustvulkan.MeshDump.recordTint(pos, tint, multiplier);
}
boolean diffuse = quad.shouldApplyDiffuseLighting();
        float[] lm = emit.lm;

        for (int v = 0; v < 4; v++) {
            int base = v * 7;
            float nx, ny, nz;
            if (genNormal) {
                nx = gnx;
                ny = gny;
                nz = gnz;
            } else {
                int nI = vd[base + 6];
                nx = (float) (byte) (nI & 0xFF) / 127;
                ny = (float) (byte) ((nI >>> 8) & 0xFF) / 127;
                nz = (float) (byte) ((nI >>> 16) & 0xFF) / 127;
            }

            float px = Float.intBitsToFloat(vd[base]) + cl.shx;
            float py = Float.intBitsToFloat(vd[base + 1]) + cl.shy;
            float pz = Float.intBitsToFloat(vd[base + 2]) + cl.shz;
            float x = px - .5f;
            x += nx * .5f;
            float y = py - .5f;
            y += ny * .5f;
            float z = pz - .5f;
            z += nz * .5f;

            float aoV = 1f;
            if (smooth) {
                int li = latticeIndex(x, y, z);
                if (li >= 0) {
                    lwLattice++;
                    latticeLightmap(cl, li, lm);
                    aoV = latticeAo(cl, li);
                } else {
                    lwGeneric++;
                    calcLightmap(cl, x, y, z, lm);
                    aoV = getAo(cl, x, y, z);
                }
            } else {
                updateLightmapFlat(cl, nx, ny, nz, x, y, z, lm);
            }
            float lm0 = lm[0], lm1 = lm[1];

            int cI = vd[base + 3];
            float cr = (cI & 0xFF) / 255.0f;
            float cg = ((cI >>> 8) & 0xFF) / 255.0f;
            float cb = ((cI >>> 16) & 0xFF) / 255.0f;
            float ca = ((cI >>> 24) & 0xFF) / 255.0f;
            if (tint != -1) {
                cr *= (float) (multiplier >> 16 & 0xFF) / 0xFF;
                cg *= (float) (multiplier >> 8 & 0xFF) / 0xFF;
                cb *= (float) (multiplier & 0xFF) / 0xFF;
            }
            if (smooth) {
                cr *= aoV;
                cg *= aoV;
                cb *= aoV;
            }
            if (diffuse) {
                float d = Math.min(nx * nx * 0.6f + ny * ny * ((3f + ny) / 4f) + nz * nz * 0.8f, 1f);
                cr *= d;
                cg *= d;
                cb *= d;
            }
            if (EntityRenderer.anaglyphEnable) {
                float r = cr;
                cr = (r * 30 + cg * 59 + cb * 11) / 100;
                cg = (r * 3 + cg * 7) / 10;
                cb = (r * 3 + cb * 7) / 10;
            }
            if (colorDisabled) {
                cr = cg = cb = ca = 1f;
            }

            out[base] = Float.floatToRawIntBits(px);
            out[base + 1] = Float.floatToRawIntBits(py);
            out[base + 2] = Float.floatToRawIntBits(pz);
            out[base + 3] = (Math.round(cr * 255) & 0xFF)
                    | ((Math.round(cg * 255) & 0xFF) << 8)
                    | ((Math.round(cb * 255) & 0xFF) << 16)
                    | ((Math.round(ca * 255) & 0xFF) << 24);
            out[base + 4] = vd[base + 4];
            out[base + 5] = vd[base + 5];
            out[base + 6] = (Math.round(lm0 * 32767) & 0xFFFF)
                    | ((Math.round(lm1 * 32767) & 0xFFFF) << 16);
        }
        buffer.addVertexData(out);
        buffer.putPosition(pos.getX(), pos.getY(), pos.getZ());
    }

    /**
     * Generic-format variant of {@link #fastQuad}: identical downstream math,
     * but vertex data is decoded through the per-format {@link QuadPlan} with
     * exact {@code LightUtil.unpack} semantics, and the baked-lightmap max()
     * step applies when the input format carries a UV index-1 element
     * (matching {@code dataLength[lightmapIndex] > 1} in processQuad — fed
     * elements always report length 4 because putBakedQuad passes a float[4]).
     * Output packing is unchanged: the consumer format is always BLOCK.
     */
    private static void fastQuadGeneric(Emit emit, SectionWorld world, IBlockState state, BlockPos pos,
            BufferBuilder buffer, BakedQuad quad, boolean colorDisabled, boolean smooth, QuadPlan plan) {
        CellLight cl = emit.light;
        int[] vd = quad.getVertexData();
        int[] out = emit.quadInts;
        int strideBytes = quad.getFormat().getSize();

        // Decode positions first — the cross-product fallback needs all four.
        float[][] pos4 = new float[4][3];
        for (int v = 0; v < 4; v++) {
            int vs = v * strideBytes;
            pos4[v][0] = dec(vd, vs, plan.pos, 0);
            pos4[v][1] = dec(vd, vs, plan.pos, 1);
            pos4[v][2] = dec(vd, vs, plan.pos, 2);
        }

        // Normals: per-vertex decode when the input carries them and vertex 0
        // is not exactly (-1,-1,-1); otherwise the generated face normal.
        float[][] nrm = new float[4][3];
        boolean genNormal = true;
        if (plan.hasNormal && plan.normal.count >= 3) {
            float nx0 = dec(vd, 0, plan.normal, 0);
            float ny0 = dec(vd, 0, plan.normal, 1);
            float nz0 = dec(vd, 0, plan.normal, 2);
            if (nx0 != -1f || ny0 != -1f || nz0 != -1f) {
                genNormal = false;
                for (int v = 0; v < 4; v++) {
                    int vs = v * strideBytes;
                    nrm[v][0] = dec(vd, vs, plan.normal, 0);
                    nrm[v][1] = dec(vd, vs, plan.normal, 1);
                    nrm[v][2] = dec(vd, vs, plan.normal, 2);
                }
            }
        }
        if (genNormal) {
            float ax = pos4[3][0] - pos4[1][0];
            float ay = pos4[3][1] - pos4[1][1];
            float az = pos4[3][2] - pos4[1][2];
            float bx = pos4[2][0] - pos4[0][0];
            float by = pos4[2][1] - pos4[0][1];
            float bz = pos4[2][2] - pos4[0][2];
            float gnx = by * az - bz * ay;
            float gny = ax * bz - az * bx;
            float gnz = bx * ay - by * ax;
            float nlen = (float) (1.0 / Math.sqrt((double) (gnx * gnx + gny * gny + gnz * gnz)));
            gnx *= nlen;
            gny *= nlen;
            gnz *= nlen;
            for (int v = 0; v < 4; v++) {
                nrm[v][0] = gnx;
                nrm[v][1] = gny;
                nrm[v][2] = gnz;
            }
        }

        int tint = quad.hasTintIndex() ? quad.getTintIndex() : -1;
        int multiplier = -1;
        if (tint != -1) {
            if (cl.cachedTint == tint) {
                multiplier = cl.cachedMultiplier;
            } else {
                cl.cachedTint = tint;
                cl.cachedMultiplier = emit.colors.colorMultiplier(state, world, pos, tint);
                multiplier = cl.cachedMultiplier;
}
}
if (tint != -1 && com.rustvulkan.MeshDump.ACTIVE) {
    com.rustvulkan.MeshDump.recordTint(pos, tint, multiplier);
}
boolean diffuse = quad.shouldApplyDiffuseLighting();
        float[] lm = emit.lm;

        for (int v = 0; v < 4; v++) {
            int base = v * 7;
            int vs = v * strideBytes;
            float nx = nrm[v][0];
            float ny = nrm[v][1];
            float nz = nrm[v][2];

            float px = pos4[v][0] + cl.shx;
            float py = pos4[v][1] + cl.shy;
            float pz = pos4[v][2] + cl.shz;
            float x = px - .5f;
            x += nx * .5f;
            float y = py - .5f;
            y += ny * .5f;
            float z = pz - .5f;
            z += nz * .5f;

            float bakedBl = 0f;
            float bakedSl = 0f;
            if (plan.hasUv1) {
                bakedBl = dec(vd, vs, plan.uv1, 0);
                bakedSl = dec(vd, vs, plan.uv1, 1);
            }

            float aoV = 1f;
            if (smooth) {
                int li = latticeIndex(x, y, z);
                if (li >= 0) {
                    latticeLightmap(cl, li, lm);
                    aoV = latticeAo(cl, li);
                } else {
                    calcLightmap(cl, x, y, z, lm);
                    aoV = getAo(cl, x, y, z);
                }
            } else {
                updateLightmapFlat(cl, nx, ny, nz, x, y, z, lm);
            }
            float lm0 = lm[0], lm1 = lm[1];
            if (plan.hasUv1) {
                if (bakedBl > lm0) lm0 = bakedBl;
                if (bakedSl > lm1) lm1 = bakedSl;
            }

            float cr = 0f, cg = 0f, cb = 0f, ca = 0f;
            if (plan.hasColor) {
                cr = dec(vd, vs, plan.color, 0);
                cg = dec(vd, vs, plan.color, 1);
                cb = dec(vd, vs, plan.color, 2);
                ca = dec(vd, vs, plan.color, 3);
            }
            if (tint != -1) {
                cr *= (float) (multiplier >> 16 & 0xFF) / 0xFF;
                cg *= (float) (multiplier >> 8 & 0xFF) / 0xFF;
                cb *= (float) (multiplier & 0xFF) / 0xFF;
            }
            if (smooth) {
                cr *= aoV;
                cg *= aoV;
                cb *= aoV;
            }
            if (diffuse) {
                float d = Math.min(nx * nx * 0.6f + ny * ny * ((3f + ny) / 4f) + nz * nz * 0.8f, 1f);
                cr *= d;
                cg *= d;
                cb *= d;
            }
            if (EntityRenderer.anaglyphEnable) {
                float r = cr;
                cr = (r * 30 + cg * 59 + cb * 11) / 100;
                cg = (r * 3 + cg * 7) / 10;
                cb = (r * 3 + cb * 7) / 10;
            }
            if (colorDisabled) {
                cr = cg = cb = ca = 1f;
            }

            out[base] = Float.floatToRawIntBits(px);
            out[base + 1] = Float.floatToRawIntBits(py);
            out[base + 2] = Float.floatToRawIntBits(pz);
            out[base + 3] = (Math.round(cr * 255) & 0xFF)
                    | ((Math.round(cg * 255) & 0xFF) << 8)
                    | ((Math.round(cb * 255) & 0xFF) << 16)
                    | ((Math.round(ca * 255) & 0xFF) << 24);
            // UV0 passthrough: output element is FLOAT, so pack() writes the
            // decoded float bits verbatim (bit-exact for float inputs, and the
            // same unpack->pack roundtrip vanilla performs otherwise).
            out[base + 4] = plan.hasUv0 ? Float.floatToRawIntBits(dec(vd, vs, plan.uv0, 0)) : 0;
            out[base + 5] = plan.hasUv0 ? Float.floatToRawIntBits(dec(vd, vs, plan.uv0, 1)) : 0;
            out[base + 6] = (Math.round(lm0 * 32767) & 0xFFFF)
                    | ((Math.round(lm1 * 32767) & 0xFFFF) << 16);
        }
        buffer.addVertexData(out);
        buffer.putPosition(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Port of {@code VertexLighterFlat.updateLightmap}. */
    private static void updateLightmapFlat(CellLight cl, float nx, float ny, float nz,
            float x, float y, float z, float[] lm) {
        final float e1 = 1f - 1e-2f;
        final float e2 = 0.95f;
        int side = -1;
        if ((cl.full || y < -e1) && ny < -e2) side = 0;
        else if ((cl.full || y > e1) && ny > e2) side = 1;
        else if ((cl.full || z < -e1) && nz < -e2) side = 2;
        else if ((cl.full || z > e1) && nz > e2) side = 3;
        else if ((cl.full || x < -e1) && nx < -e2) side = 4;
        else if ((cl.full || x > e1) && nx > e2) side = 5;
        int i = side < 0 ? 0 : side + 1;
        int brightness = cl.packed[i];
        lm[0] = ((float) ((brightness >> 0x04) & 0xF) * 0x20) / 0xFFFF;
        lm[1] = ((float) ((brightness >> 0x14) & 0xF) * 0x20) / 0xFFFF;
    }

    /** Port of {@code VertexLighterSmoothAo.calcLightmap} — verbatim. */
    private static void calcLightmap(CellLight cl, float x, float y, float z, float[] lightmap) {
        x *= 2;
        y *= 2;
        z *= 2;
        float l2 = x * x + y * y + z * z;
        if (l2 > 6 - 2e-2f) {
            float s = (float) Math.sqrt((6 - 2e-2f) / l2);
            x *= s;
            y *= s;
            z *= s;
        }
        float ax = x > 0 ? x : -x;
        float ay = y > 0 ? y : -y;
        float az = z > 0 ? z : -z;
        float e1 = 1 + 1e-4f;
        if (ax > 2 - 1e-4f && ay <= e1 && az <= e1) {
            x = x < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        } else if (ay > 2 - 1e-4f && az <= e1 && ax <= e1) {
            y = y < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        } else if (az > 2 - 1e-4f && ax <= e1 && ay <= e1) {
            z = z < 0 ? -2 + 1e-4f : 2 - 1e-4f;
        }
        ax = x > 0 ? x : -x;
        ay = y > 0 ? y : -y;
        az = z > 0 ? z : -z;
        if (ax <= e1 && ay + az > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (ay + az);
            y *= s;
            z *= s;
        } else if (ay <= e1 && az + ax > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (az + ax);
            z *= s;
            x *= s;
        } else if (az <= e1 && ax + ay > 3f - 1e-4f) {
            float s = (3f - 1e-4f) / (ax + ay);
            x *= s;
            y *= s;
        } else if (ax + ay + az > 4 - 1e-4f) {
            float s = (4 - 1e-4f) / (ax + ay + az);
            x *= s;
            y *= s;
            z *= s;
        }

        float bl = 0f;
        float sl = 0f;
        float s = 0f;
        for (int ix = 0; ix <= 1; ix++) {
            for (int iy = 0; iy <= 1; iy++) {
                for (int iz = 0; iz <= 1; iz++) {
                    float vx = x * (1 - ix * 2);
                    float vy = y * (1 - iy * 2);
                    float vz = z * (1 - iz * 2);
                    float s3 = vx + vy + vz + 4;
                    float sx = vy + vz + 3;
                    float sy = vz + vx + 3;
                    float sz = vx + vy + 3;
                    float bx = (2 * vx + vy + vz + 6) / (s3 * sy * sz * (vx + 2));
                    s += bx;
                    int ci = ix * 4 + iy * 2 + iz;
                    bl += bx * cl.blockLight[ci];
                    sl += bx * cl.skyLight[ci];
                    float by = (2 * vy + vz + vx + 6) / (s3 * sz * sx * (vy + 2));
                    s += by;
                    bl += by * cl.blockLight[8 + ci];
                    sl += by * cl.skyLight[8 + ci];
                    float bz = (2 * vz + vx + vy + 6) / (s3 * sx * sy * (vz + 2));
                    s += bz;
                    bl += bz * cl.blockLight[16 + ci];
                    sl += bz * cl.skyLight[16 + ci];
                }
            }
        }
        bl /= s;
        sl /= s;
        lightmap[0] = MathHelper.clamp(bl, 0f, 15f * 0x20 / 0xFFFF);
        lightmap[1] = MathHelper.clamp(sl, 0f, 15f * 0x20 / 0xFFFF);
    }

    /** Port of {@code VertexLighterSmoothAo.getAo} — verbatim. */
    private static float getAo(CellLight cl, float x, float y, float z) {
        int sx = x < 0 ? 1 : 2;
        int sy = y < 0 ? 1 : 2;
        int sz = z < 0 ? 1 : 2;
        if (x < 0) x++;
        if (y < 0) y++;
        if (z < 0) z++;
        float a = 0;
        float[] ao = cl.ao;
        a += ao[(sx - 1) * 9 + (sy - 1) * 3 + (sz - 1)] * (1 - x) * (1 - y) * (1 - z);
        a += ao[(sx - 1) * 9 + (sy - 1) * 3 + (sz - 0)] * (1 - x) * (1 - y) * (0 + z);
        a += ao[(sx - 1) * 9 + (sy - 0) * 3 + (sz - 1)] * (1 - x) * (0 + y) * (1 - z);
        a += ao[(sx - 1) * 9 + (sy - 0) * 3 + (sz - 0)] * (1 - x) * (0 + y) * (0 + z);
        a += ao[(sx - 0) * 9 + (sy - 1) * 3 + (sz - 1)] * (0 + x) * (1 - y) * (1 - z);
        a += ao[(sx - 0) * 9 + (sy - 1) * 3 + (sz - 0)] * (0 + x) * (1 - y) * (0 + z);
        a += ao[(sx - 0) * 9 + (sy - 0) * 3 + (sz - 1)] * (0 + x) * (0 + y) * (1 - z);
        a += ao[(sx - 0) * 9 + (sy - 0) * 3 + (sz - 0)] * (0 + x) * (0 + y) * (0 + z);
        return MathHelper.clamp(a, 0, 1);
    }

    /**
     * Byte-exact port of {@code BlockFluidRenderer.renderFluid} +
     * {@code getFluidHeight}: identical vertex sequence and math, but all
     * neighbour reads go through the {@link SectionWorld} cache and neighbour
     * positions reuse one pooled scratch pos instead of allocating per query.
     * Fluid heights are only sampled when a face that uses them is visible
     * (vanilla samples them unconditionally — the values are unused otherwise).
     */
    private static boolean emitFluid(BlockColors colors, SectionWorld world, IBlockState state,
            BlockPos pos, BufferBuilder buffer) {
        initFluidSprites();
        BlockLiquid blockliquid = (BlockLiquid) state.getBlock();
        boolean isLava = state.getMaterial() == Material.LAVA;
        TextureAtlasSprite[] sprites = isLava ? lavaSprites : waterSprites;
        int color = colors.colorMultiplier(state, world, pos, 0);
        com.rustvulkan.MeshDump.recordTint(pos, 0, color);
        float f = (color >> 16 & 0xFF) / 255.0F;
        float f1 = (color >> 8 & 0xFF) / 255.0F;
        float f2 = (color & 0xFF) / 255.0F;
        int x = pos.getX();
        int y = pos.getY();
        int z = pos.getZ();
        boolean flag1 = state.shouldSideBeRendered(world, pos, EnumFacing.UP);
        boolean flag2 = state.shouldSideBeRendered(world, pos, EnumFacing.DOWN);
        boolean[] aboolean = new boolean[]{
            state.shouldSideBeRendered(world, pos, EnumFacing.NORTH),
            state.shouldSideBeRendered(world, pos, EnumFacing.SOUTH),
            state.shouldSideBeRendered(world, pos, EnumFacing.WEST),
            state.shouldSideBeRendered(world, pos, EnumFacing.EAST)};
        if (!flag1 && !flag2 && !aboolean[0] && !aboolean[1] && !aboolean[2] && !aboolean[3]) {
            return false;
        }

        boolean flag3 = false;
        Material material = state.getMaterial();
        boolean needHeights = flag1 || aboolean[0] || aboolean[1] || aboolean[2] || aboolean[3];
        float f7 = 0.0F, f8 = 0.0F, f9 = 0.0F, f10 = 0.0F;
        if (needHeights) {
            f7 = getFluidHeight(world, x, y, z, material);
            f8 = getFluidHeight(world, x, y, z + 1, material);
            f9 = getFluidHeight(world, x + 1, y, z + 1, material);
            f10 = getFluidHeight(world, x + 1, y, z, material);
        }
        double d0 = x;
        double d1 = y;
        double d2 = z;
        BlockPos.PooledMutableBlockPos scratch = BlockPos.PooledMutableBlockPos.retain();
        try {
        if (flag1) {
            flag3 = true;
            float f12 = BlockLiquid.getSlopeAngle(world, pos, material, state);
            TextureAtlasSprite textureatlassprite = f12 > -999.0F ? sprites[1] : sprites[0];
            f7 -= 0.001F;
            f8 -= 0.001F;
            f9 -= 0.001F;
            f10 -= 0.001F;
            float f13;
            float f14;
            float f15;
            float f16;
            float f17;
            float f18;
            float f19;
            float f20;
            if (f12 < -999.0F) {
                f13 = textureatlassprite.getInterpolatedU(0.0);
                f17 = textureatlassprite.getInterpolatedV(0.0);
                f14 = f13;
                f18 = textureatlassprite.getInterpolatedV(16.0);
                f15 = textureatlassprite.getInterpolatedU(16.0);
                f19 = f18;
                f16 = f15;
                f20 = f17;
            } else {
                float f21 = MathHelper.sin(f12) * 0.25F;
                float f22 = MathHelper.cos(f12) * 0.25F;
                float f23 = 8.0F;
                f13 = textureatlassprite.getInterpolatedU(8.0F + (-f22 - f21) * 16.0F);
                f17 = textureatlassprite.getInterpolatedV(8.0F + (-f22 + f21) * 16.0F);
                f14 = textureatlassprite.getInterpolatedU(8.0F + (-f22 + f21) * 16.0F);
                f18 = textureatlassprite.getInterpolatedV(8.0F + (f22 + f21) * 16.0F);
                f15 = textureatlassprite.getInterpolatedU(8.0F + (f22 + f21) * 16.0F);
                f19 = textureatlassprite.getInterpolatedV(8.0F + (f22 - f21) * 16.0F);
                f16 = textureatlassprite.getInterpolatedU(8.0F + (f22 - f21) * 16.0F);
                f20 = textureatlassprite.getInterpolatedV(8.0F + (-f22 - f21) * 16.0F);
            }

            int k2 = state.getPackedLightmapCoords(world, pos);
            int l2 = k2 >> 16 & 65535;
            int i3 = k2 & 65535;
            float f24 = 1.0F * f;
            float f25 = 1.0F * f1;
            float f26 = 1.0F * f2;
            buffer.pos(d0 + 0.0, d1 + f7, d2 + 0.0)
                .color(f24, f25, f26, 1.0F)
                .tex(f13, f17)
                .lightmap(l2, i3)
                .endVertex();
            buffer.pos(d0 + 0.0, d1 + f8, d2 + 1.0)
                .color(f24, f25, f26, 1.0F)
                .tex(f14, f18)
                .lightmap(l2, i3)
                .endVertex();
            buffer.pos(d0 + 1.0, d1 + f9, d2 + 1.0)
                .color(f24, f25, f26, 1.0F)
                .tex(f15, f19)
                .lightmap(l2, i3)
                .endVertex();
            buffer.pos(d0 + 1.0, d1 + f10, d2 + 0.0)
                .color(f24, f25, f26, 1.0F)
                .tex(f16, f20)
                .lightmap(l2, i3)
                .endVertex();
            scratch.setPos(x, y + 1, z);
            if (blockliquid.shouldRenderSides(world, scratch)) {
                buffer.pos(d0 + 0.0, d1 + f7, d2 + 0.0)
                    .color(f24, f25, f26, 1.0F)
                    .tex(f13, f17)
                    .lightmap(l2, i3)
                    .endVertex();
                buffer.pos(d0 + 1.0, d1 + f10, d2 + 0.0)
                    .color(f24, f25, f26, 1.0F)
                    .tex(f16, f20)
                    .lightmap(l2, i3)
                    .endVertex();
                buffer.pos(d0 + 1.0, d1 + f9, d2 + 1.0)
                    .color(f24, f25, f26, 1.0F)
                    .tex(f15, f19)
                    .lightmap(l2, i3)
                    .endVertex();
                buffer.pos(d0 + 0.0, d1 + f8, d2 + 1.0)
                    .color(f24, f25, f26, 1.0F)
                    .tex(f14, f18)
                    .lightmap(l2, i3)
                    .endVertex();
            }
        }

        if (flag2) {
            float f35 = sprites[0].getMinU();
            float f36 = sprites[0].getMaxU();
            float f37 = sprites[0].getMinV();
            float f38 = sprites[0].getMaxV();
            scratch.setPos(x, y - 1, z);
            int l1 = state.getPackedLightmapCoords(world, scratch);
            int i2 = l1 >> 16 & 65535;
            int j2 = l1 & 65535;
            buffer.pos(d0, d1, d2 + 1.0).color(0.5F, 0.5F, 0.5F, 1.0F).tex(f35, f38).lightmap(i2, j2).endVertex();
            buffer.pos(d0, d1, d2).color(0.5F, 0.5F, 0.5F, 1.0F).tex(f35, f37).lightmap(i2, j2).endVertex();
            buffer.pos(d0 + 1.0, d1, d2).color(0.5F, 0.5F, 0.5F, 1.0F).tex(f36, f37).lightmap(i2, j2).endVertex();
            buffer.pos(d0 + 1.0, d1, d2 + 1.0)
                .color(0.5F, 0.5F, 0.5F, 1.0F)
                .tex(f36, f38)
                .lightmap(i2, j2)
                .endVertex();
            flag3 = true;
        }

        for (int i1 = 0; i1 < 4; i1++) {
            int j1 = 0;
            int k1 = 0;
            if (i1 == 0) {
                k1--;
            }
            if (i1 == 1) {
                k1++;
            }
            if (i1 == 2) {
                j1--;
            }
            if (i1 == 3) {
                j1++;
            }

            scratch.setPos(x + j1, y, z + k1);
            TextureAtlasSprite textureatlassprite1 = sprites[1];
            if (!isLava) {
                IBlockState nstate = world.getBlockState(scratch);
                if (nstate.getBlockFaceShape(world, scratch, EnumFacing.VALUES[i1 + 2].getOpposite())
                        == BlockFaceShape.SOLID) {
                    textureatlassprite1 = waterOverlay;
                }
            }

            if (aboolean[i1]) {
                float f39;
                float f40;
                double d3;
                double d4;
                double d5;
                double d6;
                if (i1 == 0) {
                    f39 = f7;
                    f40 = f10;
                    d3 = d0;
                    d5 = d0 + 1.0;
                    d4 = d2 + 0.001F;
                    d6 = d2 + 0.001F;
                } else if (i1 == 1) {
                    f39 = f9;
                    f40 = f8;
                    d3 = d0 + 1.0;
                    d5 = d0;
                    d4 = d2 + 1.0 - 0.001F;
                    d6 = d2 + 1.0 - 0.001F;
                } else if (i1 == 2) {
                    f39 = f8;
                    f40 = f7;
                    d3 = d0 + 0.001F;
                    d5 = d0 + 0.001F;
                    d4 = d2 + 1.0;
                    d6 = d2;
                } else {
                    f39 = f10;
                    f40 = f9;
                    d3 = d0 + 1.0 - 0.001F;
                    d5 = d0 + 1.0 - 0.001F;
                    d4 = d2;
                    d6 = d2 + 1.0;
                }

                flag3 = true;
                float f41 = textureatlassprite1.getInterpolatedU(0.0);
                float f27 = textureatlassprite1.getInterpolatedU(8.0);
                float f28 = textureatlassprite1.getInterpolatedV((1.0F - f39) * 16.0F * 0.5F);
                float f29 = textureatlassprite1.getInterpolatedV((1.0F - f40) * 16.0F * 0.5F);
                float f30 = textureatlassprite1.getInterpolatedV(8.0);
                int j = state.getPackedLightmapCoords(world, scratch);
                int k = j >> 16 & 65535;
                int l = j & 65535;
                float f31 = i1 < 2 ? 0.8F : 0.6F;
                float f32 = 1.0F * f31 * f;
                float f33 = 1.0F * f31 * f1;
                float f34 = 1.0F * f31 * f2;
                buffer.pos(d3, d1 + f39, d4).color(f32, f33, f34, 1.0F).tex(f41, f28).lightmap(k, l).endVertex();
                buffer.pos(d5, d1 + f40, d6).color(f32, f33, f34, 1.0F).tex(f27, f29).lightmap(k, l).endVertex();
                buffer.pos(d5, d1 + 0.0, d6).color(f32, f33, f34, 1.0F).tex(f27, f30).lightmap(k, l).endVertex();
                buffer.pos(d3, d1 + 0.0, d4).color(f32, f33, f34, 1.0F).tex(f41, f30).lightmap(k, l).endVertex();
                if (textureatlassprite1 != waterOverlay) {
                    buffer.pos(d3, d1 + 0.0, d4).color(f32, f33, f34, 1.0F).tex(f41, f30).lightmap(k, l).endVertex();
                    buffer.pos(d5, d1 + 0.0, d6).color(f32, f33, f34, 1.0F).tex(f27, f30).lightmap(k, l).endVertex();
                    buffer.pos(d5, d1 + f40, d6).color(f32, f33, f34, 1.0F).tex(f27, f29).lightmap(k, l).endVertex();
                    buffer.pos(d3, d1 + f39, d4).color(f32, f33, f34, 1.0F).tex(f41, f28).lightmap(k, l).endVertex();
                }
            }
        }
        } finally {
            scratch.release();
        }

        return flag3;
    }

    /** Port of {@code BlockFluidRenderer.getFluidHeight} on raw coordinates. */
    private static float getFluidHeight(SectionWorld world, int x, int y, int z, Material material) {
        BlockPos.PooledMutableBlockPos p = BlockPos.PooledMutableBlockPos.retain();
        try {
            int i = 0;
            float f = 0.0F;
            for (int j = 0; j < 4; j++) {
                int dx = -(j & 1);
                int dz = -(j >> 1 & 1);
                p.setPos(x + dx, y + 1, z + dz);
                if (world.getBlockState(p).getMaterial() == material) {
                    return 1.0F;
                }
                IBlockState state = world.getBlockState(p.setPos(x + dx, y, z + dz));
                Material m = state.getMaterial();
                if (m == material) {
                    int k = state.getValue(BlockLiquid.LEVEL);
                    if (k >= 8 || k == 0) {
                        f += BlockLiquid.getLiquidHeightPercent(k) * 10.0F;
                        i += 10;
                    }
                    f += BlockLiquid.getLiquidHeightPercent(k);
                    i++;
                } else if (!m.isSolid()) {
                    f++;
                    i++;
                }
            }
            return 1.0F - f / i;
        } finally {
            p.release();
        }
    }
}
