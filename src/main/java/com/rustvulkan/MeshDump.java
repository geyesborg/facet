/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.io.DataOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.minecraft.block.Block;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.BlockModelRenderer;
import net.minecraft.client.renderer.BlockRendererDispatcher;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.biome.Biome;

/**
 * Golden-export harness for the GPU mesher (docs/GPU_MESHER.md): with
 * {@code -Drustvulkan.meshdump=<dir>} every JavaMesher compile appends its
 * exact inputs (state/light/biome volume, resolved states) and outputs
 * (per-layer vertex bytes) to {@code sections.bin}, while the static
 * per-state facts and baked-quad data go to {@code statetable.bin}
 * (deduplicated). A replay harness then drives the WGSL port with these
 * inputs and byte-compares — parity proven offline, no game loop needed.
 *
 * <p>Structured scalar fields use {@link DataOutputStream}'s big-endian
 * encoding; finished layer payloads are copied byte-for-byte. Dumping stops
 * after {@code rustvulkan.meshdump.max} sections (default 256) — enough
 * diversity, bounded disk.
 */
public final class MeshDump {
    private static final String DIR = System.getProperty("rustvulkan.meshdump",
            System.getenv("RUSTVULKAN_MESHDUMP"));
    private static final int MAX = Integer.getInteger("rustvulkan.meshdump.max", 256);
    /** Static gate so the hot mesher path can skip even the ThreadLocal read. */
    public static final boolean ACTIVE = DIR != null;
    private static final int SIZE = 18;
    private static final int VOL = SIZE * SIZE * SIZE;

    private static int dumped;
    private static boolean failed;
    private static DataOutputStream sections;
    private static DataOutputStream table;
    private static final Map<IBlockState, Integer> rawDone = new HashMap<>();
    private static final Map<Object, Integer> modelDone = new HashMap<>();
    private static int syntheticIds;

    private MeshDump() {
    }

    public static boolean enabled() {
        return DIR != null && !failed && dumped < MAX;
    }

    /** Allocates the resolved-state capture array when dumping. */
    public static int[] captureArray() {
        return enabled() ? new int[4096] : null;
    }

    // ---- Per-compile tint capture (ThreadLocal: compiles are per-thread) --
    // colorMultiplier depends on biome noise — deep to port — so the harness
    // captures the exact multiplier per (cell, tintIndex) as emission computes
    // it. Replay validates everything else; production ports the noise later.
    private static final class TintSession {
        BlockPos origin;
        final java.util.List<long[]> entries = new java.util.ArrayList<>();
    }

    private static final ThreadLocal<TintSession> TINT = new ThreadLocal<>();

    /** Writes the fluid sprite UV constants the fluid meshing math interpolates
     * from: per sprite min/max U/V in atlas space. */
    public static synchronized void dumpFluidSprites(
            net.minecraft.client.renderer.texture.TextureAtlasSprite[] lava,
            net.minecraft.client.renderer.texture.TextureAtlasSprite[] water,
            net.minecraft.client.renderer.texture.TextureAtlasSprite waterOverlay) {
        if (!enabled()) {
            return;
        }
        try {
            java.io.DataOutputStream o = new java.io.DataOutputStream(new java.io.BufferedOutputStream(
                    new java.io.FileOutputStream(new java.io.File(DIR, "fluids.bin"))));
            for (net.minecraft.client.renderer.texture.TextureAtlasSprite[] pair : new net.minecraft.client.renderer.texture.TextureAtlasSprite[][]{water, lava}) {
                for (net.minecraft.client.renderer.texture.TextureAtlasSprite s : pair) {
                    o.writeFloat(s.getMinU());
                    o.writeFloat(s.getMaxU());
                    o.writeFloat(s.getMinV());
                    o.writeFloat(s.getMaxV());
                }
            }
            o.writeFloat(waterOverlay.getMinU());
            o.writeFloat(waterOverlay.getMaxU());
            o.writeFloat(waterOverlay.getMinV());
            o.writeFloat(waterOverlay.getMaxV());
            o.close();
        } catch (Throwable t) {
            t.printStackTrace();
        }
    }

    public static void beginSection(BlockPos origin) {
        if (!enabled()) {
            return;
        }
        TintSession s = new TintSession();
        s.origin = origin;
        TINT.set(s);
    }

    /** Records one exact tint multiplier for a (cell, tintIndex) pair. */
    public static void recordTint(BlockPos pos, int tintIndex, int multiplier) {
        TintSession s = TINT.get();
        if (s == null) {
            return;
        }
        int cx = pos.getX() - s.origin.getX();
        int cy = pos.getY() - s.origin.getY();
        int cz = pos.getZ() - s.origin.getZ();
        s.entries.add(new long[]{cx + 16 * (cz + 16 * cy), tintIndex, multiplier});
    }

    /** (cell, tint, mult) triples collected during this thread's compile. */
    public static long[][] tintEntries() {
        TintSession s = TINT.get();
        if (s == null) {
            return new long[0][];
        }
        long[][] out = s.entries.toArray(new long[0][]);
        TINT.remove();
        return out;
    }

    /**
     * Writes one section record. Called once per compile from JavaMesher,
     * after all layers finished. Synchronized: compiles run on the batcher
     * threads.
     *
     * @param rawIds      Block.getStateId per halo slot x + 18*(z + 18*y)
     * @param lightData   verbatim SectionWorld light data array (may have -1 holes)
     * @param aoData      verbatim SectionWorld ao array
     * @param biomeIds    biome id per halo column x + 18*z
     * @param resolved    per inner cell (x + 16*(z + 16*y), xyz in 0..15):
     *                    registry id of the resolved extended state, or a
     *                    negative synthetic id for unregistered states, or 0
     *                    when the cell never resolved (not MODEL/invisible)
     * @param layerBytes  per layer (4), the exact finished vertex bytes
     * @param cameraX/Y/Z the rebuildChunk camera position used by translucent sorting
     */
    public static synchronized void dump(BlockPos origin, int[] rawIds, int[] lightData,
            int[] combinedLight, float[] aoData, byte[] biomeIds, int[] resolved, byte[][] layerBytes, long[][] tints,
            float cameraX, float cameraY, float cameraZ) {
        if (!enabled()) {
            return;
        }
        try {
            if (sections == null) {
                sections = new DataOutputStream(new java.io.BufferedOutputStream(
                        new FileOutputStream(DIR + "/sections.bin"), 1 << 20));
                sections.writeInt(0x4D534333); // 'MSC3'
            }
            DataOutputStream o = sections;
            o.writeInt(origin.getX());
            o.writeInt(origin.getY());
            o.writeInt(origin.getZ());
            o.writeFloat(cameraX);
            o.writeFloat(cameraY);
            o.writeFloat(cameraZ);
            for (int i = 0; i < VOL; i++) {
                o.writeInt(rawIds[i]);
            }
            for (int i = 0; i < VOL; i++) {
                o.writeInt(lightData[i]);
            }
            for (int i = 0; i < VOL; i++) {
                o.writeInt(combinedLight[i]);
            }
            for (int i = 0; i < VOL; i++) {
                o.writeFloat(aoData[i]);
            }
            for (int i = 0; i < SIZE * SIZE; i++) {
                o.writeByte(biomeIds[i]);
            }
            for (int i = 0; i < 4096; i++) {
                o.writeInt(resolved[i]);
            }
            o.writeInt(tints.length);
            for (long[] t : tints) {
                o.writeInt((int) t[0]);
                o.writeInt((int) t[1]);
                o.writeInt((int) t[2]);
            }
            for (int l = 0; l < 4; l++) {
                byte[] b = layerBytes[l];
                o.writeInt(b == null ? 0 : b.length);
                if (b != null) {
                    o.write(b);
                }
            }
            dumped++;
            if (dumped >= MAX) {
                close();
                System.err.println("[meshdump] done, " + dumped + " sections");
            }
        } catch (Throwable t) {
            failed = true;
            close();
            System.err.println("[meshdump] failed:");
            t.printStackTrace();
        }
    }

    /**
     * Exports the raw-state facts for {@code state} once. Must be called for
     * every state id that appears in a section record (raw or resolved).
     */
    public static void exportState(IBlockState state) {
        if (!enabled() || rawDone.containsKey(state)) {
            return;
        }
        try {
            exportStateNow(state);
        } catch (Throwable t) {
            failed = true;
            close();
            System.err.println("[meshdump] failed:");
            t.printStackTrace();
        }
    }

    private static synchronized void exportStateNow(IBlockState state) throws IOException {
        if (rawDone.containsKey(state)) {
            return;
        }
        rawDone.put(state, 1);
        if (table == null) {
            table = new DataOutputStream(new java.io.BufferedOutputStream(
                    new FileOutputStream(DIR + "/statetable.bin"), 1 << 20));
            table.writeInt(0x4D535431); // 'MST1'
        }
        DataOutputStream o = table;
        Block block = state.getBlock();
        o.writeInt(1); // record kind: raw facts
        o.writeInt(Block.getStateId(state));
        o.writeInt(state.getRenderType().ordinal());
        int mask = 0;
        for (net.minecraft.util.BlockRenderLayer layer : net.minecraft.util.BlockRenderLayer.values()) {
            if (block.canRenderInLayer(state, layer)) {
                mask |= 1 << layer.ordinal();
            }
        }
        o.writeInt(mask);
        o.writeInt(block.getDefaultState().getRenderType() == net.minecraft.util.EnumBlockRenderType.INVISIBLE ? 1 : 0);
        o.writeInt(state.isOpaqueCube() ? 1 : 0);
        o.writeInt(state.isFullCube() ? 1 : 0);
        o.writeInt(block.hasTileEntity(state) ? 1 : 0);
        o.writeFloat(state.getAmbientOcclusionLightValue());
        o.writeInt(state.getLightOpacity());
        o.writeInt(state.getLightValue());
        // Offset type ordinal mirror of Block.EnumOffsetType (NONE/XZ/XYZ)
        // plus whether the class overrides the culling queries.
        o.writeInt(block.getOffsetType().ordinal());
        o.writeInt(overrides(block, "shouldSideBeRendered",
                IBlockState.class, net.minecraft.world.IBlockAccess.class, BlockPos.class, EnumFacing.class) ? 1 : 0);
        o.writeInt(overrides(block, "doesSideBlockRendering",
                IBlockState.class, net.minecraft.world.IBlockAccess.class, BlockPos.class, EnumFacing.class) ? 1 : 0);
        writeString(o, block.getClass().getName());
        writeString(o, block.getRegistryName() == null ? "?" : block.getRegistryName().toString());
        // Fluid/culling facts (v2 facts extension): material flags, liquid level,
        // bounding box, per-face block-face-shape solid bits.
        net.minecraft.block.material.Material mat = state.getMaterial();
        int mflags = 0;
        if (mat == net.minecraft.block.material.Material.WATER) mflags |= 1;
        if (mat == net.minecraft.block.material.Material.LAVA) mflags |= 2;
        if (mat.isSolid()) mflags |= 4;
        if (mat.blocksMovement()) mflags |= 8;
        o.writeInt(mflags);
        int level = -1;
        if ((mflags & 3) != 0) {
            try {
                level = state.getValue(net.minecraft.block.BlockLiquid.LEVEL);
            } catch (Throwable t) {
                level = -1;
            }
        }
        o.writeInt(level);
        o.writeInt(state.isFullBlock() ? 1 : 0);
        try {
            net.minecraft.util.math.AxisAlignedBB bb = state.getBoundingBox(
                    com.rustvulkan.MeshDump.dummyAccess(), net.minecraft.util.math.BlockPos.ORIGIN);
            o.writeFloat((float) bb.minX);
            o.writeFloat((float) bb.minY);
            o.writeFloat((float) bb.minZ);
            o.writeFloat((float) bb.maxX);
            o.writeFloat((float) bb.maxY);
            o.writeFloat((float) bb.maxZ);
        } catch (Throwable t) {
            o.writeFloat(0); o.writeFloat(0); o.writeFloat(0);
            o.writeFloat(1); o.writeFloat(1); o.writeFloat(1);
        }
        int shape = 0;
        for (int fi = 0; fi < 6; fi++) {
            try {
                if (state.getBlockFaceShape(com.rustvulkan.MeshDump.dummyAccess(),
                        net.minecraft.util.math.BlockPos.ORIGIN,
                        net.minecraft.util.EnumFacing.values()[fi]) == net.minecraft.block.state.BlockFaceShape.SOLID) {
                    shape |= 1 << fi;
                }
            } catch (Throwable t) {
                shape |= 1 << fi;
            }
        }
        o.writeInt(shape);
        o.flush();
    }

    /** Minimal IBlockAccess for state queries that need one (most vanilla
     * implementations ignore it). */
    private static net.minecraft.world.IBlockAccess dummyAccess() {
        return net.minecraft.world.IBlockAccess.class.cast(java.lang.reflect.Proxy.newProxyInstance(
                MeshDump.class.getClassLoader(), new Class<?>[]{net.minecraft.world.IBlockAccess.class},
                (proxy, method, args) -> {
                    Class<?> r = method.getReturnType();
                    if (r == boolean.class) return false;
                    if (r == int.class) return 0;
                    if (r == float.class) return 0f;
                    return null;
                }));
    }

    private static boolean overrides(Block block, String name, Class<?>... params) {
        try {
            return block.getClass().getMethod(name, params).getDeclaringClass() != Block.class;
        } catch (Throwable t) {
            return true;
        }
    }

    /**
     * Exports one resolved model: quad lists per layer × (general + 6 faces),
     * keyed by the resolved id used in section records. Deduped by identity
     * of the (state, model) pair key the caller passes.
     *
     * @param key   dedupe key — the resolved state object
     * @param resId id written into section records (registry or synthetic)
     */
    public static void exportModel(Object key, int resId, IBlockState state, IBakedModel model) {
        if (!enabled() || modelDone.containsKey(key)) {
            return;
        }
        try {
            exportModelNow(resId, state, model);
        } catch (Throwable t) {
            failed = true;
            close();
            System.err.println("[meshdump] failed:");
            t.printStackTrace();
        }
    }

    private static synchronized void exportModelNow(int resId, IBlockState state, IBakedModel model) throws IOException {
        if (modelDone.containsKey(state)) {
            return;
        }
        modelDone.put(state, 1);
        if (table == null) {
            table = new DataOutputStream(new java.io.BufferedOutputStream(
                    new FileOutputStream(DIR + "/statetable.bin"), 1 << 20));
            table.writeInt(0x4D535431);
        }
        DataOutputStream o = table;
        // WeightedBakedModel selects a variant per position — capture the
        // variant structure so replay/production can replicate the pure
        // selection math (getRandomModel: abs((int)rand >> 16) % totalWeight).
        java.util.List<Object> variants = weightedVariants(model);
        if (variants != null) {
            o.writeInt(5); // record kind: weighted model, per-layer quad lists
            o.writeInt(resId);
            o.writeInt(model.isAmbientOcclusion(state) ? 1 : 0);
            writeString(o, model.getClass().getName());
            o.writeInt(variants.size());
            for (Object v : variants) {
                o.writeInt(weightedWeight(v));
                writeLayeredQuads(o, weightedModel(v), state);
            }
            o.flush();
            return;
        }
        o.writeInt(4); // record kind: resolved model, per-layer quad lists
        o.writeInt(resId);
        o.writeInt(model.isAmbientOcclusion(state) ? 1 : 0);
        writeString(o, model.getClass().getName());
        writeLayeredQuads(o, model, state);
        o.flush();
    }

    /** Writes general + 6 face quad lists once per render layer. Custom baked
     * models may branch on MinecraftForgeClient.getRenderLayer() (BuildCraft's
     * pipe model does), so capturing only the compile-time layer is not a
     * semantic model of what vanilla would emit in the other layers. */
    private static void writeLayeredQuads(DataOutputStream o, IBakedModel model, IBlockState state) throws IOException {
        net.minecraft.util.BlockRenderLayer previous = net.minecraftforge.client.MinecraftForgeClient.getRenderLayer();
        try {
            for (net.minecraft.util.BlockRenderLayer layer : net.minecraft.util.BlockRenderLayer.values()) {
                net.minecraftforge.client.ForgeHooksClient.setRenderLayer(layer);
                writeQuads(o, model, state);
            }
        } finally {
            net.minecraftforge.client.ForgeHooksClient.setRenderLayer(previous);
        }
    }

    private static void writeQuads(DataOutputStream o, IBakedModel model, IBlockState state) throws IOException {
        for (int f = -1; f < 6; f++) {
            EnumFacing face = f < 0 ? null : EnumFacing.values()[f];
            List<BakedQuad> quads = model.getQuads(state, face, 0);
            o.writeInt(quads.size());
            for (BakedQuad q : quads) {
                int[] data = q.getVertexData();
                o.writeInt(data.length);
                o.writeInt(q.getFace().ordinal());
                o.writeInt(q.getTintIndex());
                o.writeInt(q.shouldApplyDiffuseLighting() ? 1 : 0);
                writeString(o, q.getClass().getName());
                VertexFormat fmt = q.getFormat();
                o.writeInt(fmt.getElementCount());
                for (int e = 0; e < fmt.getElementCount(); e++) {
                    VertexFormatElement el = fmt.getElement(e);
                    o.writeInt(el.getUsage().ordinal());
                    o.writeInt(el.getType().ordinal());
                    o.writeInt(el.getElementCount());
                    o.writeInt(el.getIndex());
                }
                for (int v : data) {
                    o.writeInt(v);
                }
            }
        }
    }

    private static java.lang.reflect.Field weightedModelsField;
    private static java.lang.reflect.Field weightedModelField;
    private static java.lang.reflect.Field itemWeightField;

    /** The variant list of a WeightedBakedModel, or null for other models.
     * Entries are the raw WeightedModel objects (reflection — harness only). */
    @SuppressWarnings("unchecked")
    private static java.util.List<Object> weightedVariants(IBakedModel model) {
        if (!(model instanceof net.minecraft.client.renderer.block.model.WeightedBakedModel)) {
            return null;
        }
        try {
            if (weightedModelsField == null) {
                for (java.lang.reflect.Field f : net.minecraft.client.renderer.block.model.WeightedBakedModel.class.getDeclaredFields()) {
                    if (f.getType() == java.util.List.class) {
                        weightedModelsField = f;
                        weightedModelsField.setAccessible(true);
                        System.err.println("[meshdump] weighted models field: " + f.getName());
                        break;
                    }
                }
                if (weightedModelsField == null) throw new NoSuchFieldException("no List field");
            }
            java.util.List<Object> out = (java.util.List<Object>) (java.util.List<?>) weightedModelsField.get(model);
            if (!loggedWeighted) {
                loggedWeighted = true;
                System.err.println("[meshdump] weighted model capture active, " + out.size() + " variants");
            }
            return out;
        } catch (Throwable t) {
            System.err.println("[meshdump] weighted reflection failed:");
            t.printStackTrace();
            return null;
        }
    }

    private static boolean loggedWeighted;

    private static int weightedWeight(Object weightedModelEntry) {
        try {
            if (itemWeightField == null) {
                for (java.lang.reflect.Field f : net.minecraft.util.WeightedRandom.Item.class.getDeclaredFields()) {
                    if (f.getType() == int.class) {
                        itemWeightField = f;
                        itemWeightField.setAccessible(true);
                        break;
                    }
                }
                if (itemWeightField == null) return 1;
            }
            return itemWeightField.getInt(weightedModelEntry);
        } catch (Throwable t) {
            return 1;
        }
    }

    private static IBakedModel weightedModel(Object weightedModelEntry) {
        try {
            if (weightedModelField == null) {
                for (java.lang.reflect.Field f : weightedModelEntry.getClass().getDeclaredFields()) {
                    if (net.minecraft.client.renderer.block.model.IBakedModel.class.isAssignableFrom(f.getType())) {
                        weightedModelField = f;
                        weightedModelField.setAccessible(true);
                        break;
                    }
                }
                if (weightedModelField == null) return null;
            }
            return (IBakedModel) weightedModelField.get(weightedModelEntry);
        } catch (Throwable t) {
            return (IBakedModel) null;
        }
    }

    /** Id for a resolved state in section records: synthetic, stable per
     * state-object identity — extended states are often unregistered
     * wrappers, so registry ids can't key them. 0 means "never resolved". */
    public static synchronized int resolvedId(IBlockState state) {
        Integer existing = RESOLVED_IDS.get(state);
        if (existing != null) {
            return existing;
        }
        int id = ++syntheticIds;
        RESOLVED_IDS.put(state, id);
        return id;
    }

    private static final java.util.IdentityHashMap<IBlockState, Integer> RESOLVED_IDS = new java.util.IdentityHashMap<>();

    private static void writeString(DataOutputStream o, String s) throws IOException {
        byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        o.writeInt(b.length);
        o.write(b);
    }

    public static synchronized void close() {
        try {
            if (sections != null) {
                sections.close();
                sections = null;
            }
            if (table != null) {
                table.close();
                table = null;
            }
        } catch (IOException ignored) {
        }
    }

    /** Copies the finished bytes out of a layer buffer (post finishDrawing —
     * the buffer is flipped, so the data is the remaining span). */
    public static byte[] layerBytes(net.minecraft.client.renderer.BufferBuilder b) {
        ByteBuffer buf = b.getByteBuffer().duplicate();
        byte[] out = new byte[buf.remaining()];
        buf.get(out);
        return out;
    }

    /** Biome id lookup for the dump. */
    public static int biomeId(Biome biome) {
        return Biome.getIdForBiome(biome);
    }
}
