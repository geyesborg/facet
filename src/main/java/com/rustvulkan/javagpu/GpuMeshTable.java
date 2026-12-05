/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.BlockMagma;
import net.minecraft.block.BlockOldLeaf;
import net.minecraft.block.BlockSlab;
import net.minecraft.block.BlockStairs;
import net.minecraft.block.BlockPlanks;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.WeightedBakedModel;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.BlockRenderLayer;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.AxisAlignedBB;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.client.model.pipeline.IVertexConsumer;

/**
 * Semantic state/model table for the Java-owned GPU mesher.
 *
 * <p>This is deliberately independent of wgpu: it resolves the same static
 * facts and baked-quad records the offline MSC3 harness validated, decides
 * whether those records are inside the proven behaviour envelope, and keeps
 * the exact raw vertex data needed by the compute decoder. Upload packing and
 * dispatch live in the later compute pipeline layer.</p>
 *
 * <p>Eligibility is conservative. Anything outside the harness-proven vanilla
 * or explicitly audited mod behaviour returns a reason string and the section
 * remains on JavaMesher's CPU path.</p>
 */
public final class GpuMeshTable {
    /** Maximum baked-quad record supported by the harness table: 28 ints total. */
    public static final int QUAD_DATA_CAP_INTS = 28;
    /** Harness/prototype per-cell output capacity, in vertices per layer. */
    public static final int CELL_VERTEX_CAP = 128;

    // GpuFacts.d tint resolver kinds, matching mesh_replay_gpu.wgsl where possible.
    public static final int TINT_NONE = 0;
    public static final int TINT_GRASS = 1;
    public static final int TINT_FOLIAGE = 2;
    public static final int TINT_WATER = 3;
    public static final int TINT_BIRCH_CONSTANT = 4;
    public static final int TINT_LAVA_CONSTANT = 5;
    /** Spruce/pine constant. Not in the original capture audit; kept distinct
     * so the shader must implement it deliberately instead of guessing. */
    public static final int TINT_SPRUCE_CONSTANT = 6;

    public static final int COLOR_BIRCH = 8431445;   // ColorizerFoliage.getFoliageColorBirch
    public static final int COLOR_SPRUCE = 6396257;  // ColorizerFoliage.getFoliageColorPine

    // Class bits packed into GpuFacts.b.w by the harness.
    public static final int CLASS_DEFAULT_INVISIBLE = 1;
    public static final int CLASS_FENCE_LIKE = 1 << 1;
    public static final int CLASS_SNOW = 1 << 2;
    public static final int CLASS_LEAVES = 1 << 3;
    public static final int CLASS_PISTONISH_STAIRS = 1 << 4;
    public static final int CLASS_BEACON = 1 << 5;
    public static final int CLASS_CAULDRON = 1 << 6;
    public static final int CLASS_HOPPER = 1 << 7;
    public static final int CLASS_SLAB = 1 << 8;
    public static final int CLASS_NEIGHBOR_BRIGHT = 1 << 9;

    public static final int LIGHT_CUSTOM = 0;
    public static final int LIGHT_DEFAULT = 1;
    public static final int LIGHT_LIQUID = 2;
    public static final int LIGHT_CONSTANT = 3;

    /** Static facts for one raw registry state. */
    public static final class Facts {
        public final int stateId;
        public final int renderType;
        public final int layerMask;
        public final boolean defaultInvisible;
        public final boolean opaqueCube;
        public final boolean fullCube;
        public final boolean hasTileEntity;
        public final int lightValue;
        public final int lightOpacity;
        public final int offsetType;
        public final int materialFlags;
        public final int liquidLevel;
        public final boolean fullBlock;
        public final int faceShapeSolid;
        public final int classBits;
        public final int tintKind;
        public final int tintConstant;
        public final float aoLightValue;
        public final int lightPackedKind;
        public final String lightPackedImpl;
        public final String lightOpacityImpl;
        public final String lightValueImpl;
        public final float[] bbox = new float[6];
        /** getBoundingBox consulted the world (e.g. chest pairing): the shader
         * holds only the capture-time box, so face culling can't be modeled. */
        public boolean bboxDynamic;
        public final String className;
        public final String registryName;
        public final String shouldSideImpl;
        public final String doesSideImpl;

        private Facts(IBlockState state) {
            Block block = state.getBlock();
            stateId = Block.getStateId(state);
            renderType = state.getRenderType().ordinal();
            int mask = 0;
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                if (block.canRenderInLayer(state, layer)) {
                    mask |= 1 << layer.ordinal();
                }
            }
            layerMask = mask;
            defaultInvisible = block.getDefaultState().getRenderType()
                    == net.minecraft.util.EnumBlockRenderType.INVISIBLE;
            opaqueCube = state.isOpaqueCube();
            fullCube = state.isFullCube();
            hasTileEntity = block.hasTileEntity(state);
            lightValue = state.getLightValue();
            lightOpacity = state.getLightOpacity();
            offsetType = block.getOffsetType().ordinal();
            className = block.getClass().getName();
            registryName = block.getRegistryName() == null ? "?" : block.getRegistryName().toString();
            shouldSideImpl = implementationName(block, "shouldSideBeRendered",
                    IBlockState.class, IBlockAccess.class, BlockPos.class, EnumFacing.class);
            doesSideImpl = implementationName(block, "doesSideBlockRendering",
                    IBlockState.class, IBlockAccess.class, BlockPos.class, EnumFacing.class);
            aoLightValue = state.getAmbientOcclusionLightValue();
            lightPackedImpl = implementationName(block, "getPackedLightmapCoords",
                    IBlockState.class, IBlockAccess.class, BlockPos.class);
            lightOpacityImpl = implementationName(block, "getLightOpacity",
                    IBlockState.class, IBlockAccess.class, BlockPos.class);
            lightValueImpl = implementationName(block, "getLightValue",
                    IBlockState.class, IBlockAccess.class, BlockPos.class);
            lightPackedKind = lightPackedKind(block, lightPackedImpl);

            Material material = state.getMaterial();
            int mf = 0;
            if (material == Material.WATER) {
                mf |= 1;
            }
            if (material == Material.LAVA) {
                mf |= 2;
            }
            if (material.isSolid()) {
                mf |= 4;
            }
            if (material.blocksMovement()) {
                mf |= 8;
            }
            materialFlags = mf;
            int level = -1;
            if ((mf & 3) != 0) {
                try {
                    level = state.getValue(BlockLiquid.LEVEL);
                } catch (Throwable ignored) {
                    level = -1;
                }
            }
            liquidLevel = level;
            fullBlock = state.isFullBlock();
            AxisAlignedBB bb = null;
            try {
                bb = state.getBoundingBox(dummyAccess(), BlockPos.ORIGIN);
            } catch (Throwable t) {
            }
            AxisAlignedBB bb2 = null;
            try {
                bb2 = state.getBoundingBox(probeAccess(state), BlockPos.ORIGIN);
            } catch (Throwable t) {
            }
            if (bb == null || bb2 == null || !bb.equals(bb2)) {
                bboxDynamic = true;
            }
            if (bb == null) {
                bb = new AxisAlignedBB(0, 0, 0, 1, 1, 1);
            }
            bbox[0] = (float) bb.minX;
            bbox[1] = (float) bb.minY;
            bbox[2] = (float) bb.minZ;
            bbox[3] = (float) bb.maxX;
            bbox[4] = (float) bb.maxY;
            bbox[5] = (float) bb.maxZ;
            int shape = 0;
            for (int face = 0; face < 6; face++) {
                try {
                    if (state.getBlockFaceShape(dummyAccess(), BlockPos.ORIGIN,
                            EnumFacing.values()[face]) == BlockFaceShape.SOLID) {
                        shape |= 1 << face;
                    }
                } catch (Throwable t) {
                    shape |= 1 << face;
                }
            }
            faceShapeSolid = shape;
            classBits = classBits(state, className, shouldSideImpl, defaultInvisible);

            int kind = TINT_NONE;
            int constant = -1;
            switch (registryName) {
                case "minecraft:grass", "minecraft:tallgrass", "minecraft:reeds", "minecraft:double_plant" ->
                        kind = TINT_GRASS;
                case "minecraft:leaves", "minecraft:leaves2", "minecraft:vine" -> kind = TINT_FOLIAGE;
                case "minecraft:water", "minecraft:flowing_water" -> kind = TINT_WATER;
                case "minecraft:lava", "minecraft:flowing_lava" -> {
                    kind = TINT_LAVA_CONSTANT;
                    constant = -1;
                }
                default -> {
                }
            }
            if (block instanceof BlockOldLeaf) {
                try {
                    BlockPlanks.EnumType variant = state.getValue(BlockOldLeaf.VARIANT);
                    if (variant == BlockPlanks.EnumType.BIRCH) {
                        kind = TINT_BIRCH_CONSTANT;
                        constant = COLOR_BIRCH;
                    } else if (variant == BlockPlanks.EnumType.SPRUCE) {
                        kind = TINT_SPRUCE_CONSTANT;
                        constant = COLOR_SPRUCE;
                    }
                } catch (Throwable ignored) {
                    kind = TINT_NONE;
                    constant = -1;
                }
            }
            tintKind = kind;
            tintConstant = constant;
        }
    }

    /** Element decode info equivalent to JavaMesher's QuadPlan element. */
    private static final class ElemInfo {
        int byteOff;
        int type;
        int size;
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

    /** One immutable baked-quad record plus the GPU decode metadata. */
    public static final class Quad {
        public final int[] data = new int[QUAD_DATA_CAP_INTS];
        public final int dataLength;
        public final int face;
        public final int tintIndex;
        public final boolean shade;
        public final boolean supported;
        public final int[] meta = new int[12];

        private Quad(BakedQuad source, QuadPlan plan, boolean pipeSafe) {
            int[] src = source.getVertexData();
            dataLength = src.length;
            System.arraycopy(src, 0, data, 0, Math.min(src.length, data.length));
            face = source.getFace().ordinal();
            tintIndex = source.hasTintIndex() ? source.getTintIndex() : -1;
            shade = source.shouldApplyDiffuseLighting();
            int stride = source.getFormat().getSize();
            // dataLength is ints for the whole four-vertex quad. Numerically
            // that equals the per-vertex byte stride in contiguous formats:
            // stride bytes/vertex * 4 vertices / 4 bytes-per-int == stride.
            supported = pipeSafe && plan != null && dataLength == stride
                    && dataLength <= QUAD_DATA_CAP_INTS
                    && (tintIndex == -1 || tintIndex == 0);
            if (!supported || plan == null) {
                return;
            }
            meta[0] = face;
            meta[1] = tintIndex;
            meta[2] = shade ? 1 : 0;
            meta[3] = stride;
            meta[4] = packElem(plan.pos);
            meta[5] = packElem(plan.color);
            meta[6] = packElem(plan.uv0);
            meta[7] = packElem(plan.uv1);
            meta[8] = packElem(plan.normal);
            float[] generated = generatedNormal(data, plan, stride);
            meta[9] = Float.floatToRawIntBits(generated[0]);
            meta[10] = Float.floatToRawIntBits(generated[1]);
            meta[11] = Float.floatToRawIntBits(generated[2]);
        }
    }

    /** Quad lists in [layer * 7 + faceList] order; faceList 0 is general. */
    public static final class QuadLists {
        @SuppressWarnings("unchecked")
        public final List<Quad>[] lists = new List[28];

        private QuadLists() {
            for (int i = 0; i < lists.length; i++) {
                lists[i] = List.of();
            }
        }

        private int total(int layer) {
            int total = 0;
            for (int face = 0; face < 7; face++) {
                total += lists[layer * 7 + face].size();
            }
            return total;
        }
    }

    public static final class Variant {
        public final int weight;
        public final QuadLists quads;

        private Variant(int weight, QuadLists quads) {
            this.weight = weight;
            this.quads = quads;
        }
    }

    /** One resolved-state model entry. */
    public static final class Model {
        public final int id;
        public final boolean ambientOcclusion;
        public final boolean weighted;
        public final String className;
        public final QuadLists quads;
        public final List<Variant> variants;

        private Model(int id, boolean ambientOcclusion, boolean weighted, String className,
                QuadLists quads, List<Variant> variants) {
            this.id = id;
            this.ambientOcclusion = ambientOcclusion;
            this.weighted = weighted;
            this.className = className;
            this.quads = quads;
            this.variants = variants;
        }
    }

    private final Map<IBlockState, Facts> facts = new ConcurrentHashMap<>();
    private final IdentityHashMap<IBlockState, IdentityHashMap<IBakedModel, Integer>> resolvedIds = new IdentityHashMap<>();
    private final Map<Integer, Model> models = new ConcurrentHashMap<>();
    private int nextModelId = 1;
    private int revision;

    private static final Map<VertexFormat, QuadPlan> QUAD_PLANS = new ConcurrentHashMap<>();
    private static final Map<Class<?>, Boolean> PIPE_OVERRIDDEN = new ConcurrentHashMap<>();
    private static volatile IBlockAccess dummyAccess;

    private static Field weightedModelsField;
    private static Field weightedModelField;
    private static Field itemWeightField;

    /** Facts for a raw registry state, exported once. Existing facts are
     * read without the table lock: input packing asks for every halo cell on
     * every worker thread, and synchronized hits were a serializing hotspot. */
    public Facts facts(IBlockState raw) {
        Facts existing = facts.get(raw);
        if (existing != null) {
            return existing;
        }
        synchronized (this) {
            existing = facts.get(raw);
            if (existing != null) {
                return existing;
            }
            Facts created = new Facts(raw);
            facts.put(raw, created);
            revision++;
            return created;
        }
    }

    /** Registers a resolved extended state + model pair and returns its dense
     * table id. Identity is intentional for both halves: extended states are
     * often unregistered wrapper objects, while a resource reload may reuse a
     * state object with a freshly baked model. Resource reloads are expected
     * to discard the whole GpuMeshTable instance. */
    public synchronized int modelId(IBlockState resolved, IBakedModel model) {
        IdentityHashMap<IBakedModel, Integer> byModel = resolvedIds.get(resolved);
        if (byModel == null) {
            byModel = new IdentityHashMap<>();
            resolvedIds.put(resolved, byModel);
        }
        Integer existing = byModel.get(model);
        if (existing != null) {
            return existing;
        }
        int id = nextModelId++;
        byModel.put(model, id);
        Model exported;
        try {
            exported = exportModel(id, resolved, model);
        } catch (Throwable t) {
            exported = new Model(id, false, false, "export failed: " + t.getClass().getName(),
                    new QuadLists(), List.of());
        }
        models.put(id, exported);
        revision++;
        return id;
    }

    public synchronized Model model(int id) {
        return models.get(id);
    }

    public synchronized int modelCount() {
        return models.size();
    }

    public synchronized int revision() {
        return revision;
    }

    public synchronized int maxRawStateId() {
        int max = 0;
        for (Facts f : facts.values()) {
            max = Math.max(max, f.stateId);
        }
        return max;
    }

    /** Stable snapshots for binary table packing. Model ids are already dense
     * and immutable; copying the maps avoids holding the table lock during
     * upload staging. */
    public synchronized Map<IBlockState, Facts> factsSnapshot() {
        return new HashMap<>(facts);
    }

    public synchronized Map<Integer, Model> modelsSnapshot() {
        return new HashMap<>(models);
    }

    /** Null when this cell is outside the proven GPU envelope; the caller must
     * keep the section on the CPU mesher. Otherwise returns null too? No — use
     * {@link #ineligibilityReason}; this method is the cheap boolean form. */
    public boolean cellEligible(IBlockState raw, int modelId) {
        return ineligibilityReason(raw, modelId) == null;
    }

    /** Human-readable first reason this cell cannot be GPU-meshed, or null. */
    public String ineligibilityReason(IBlockState raw, int modelId) {
        Facts f = facts(raw);
        if (f.defaultInvisible || f.layerMask == 0) {
            return "invisible or layerless";
        }
        if (f.renderType == net.minecraft.util.EnumBlockRenderType.LIQUID.ordinal()) {
            return (f.materialFlags & 3) != 0 ? null : "custom liquid material";
        }
        if (f.renderType != net.minecraft.util.EnumBlockRenderType.MODEL.ordinal()) {
            return "unsupported render type " + f.renderType;
        }
        String culling = cullingIneligibilityReason(f);
        if (culling != null) {
            return culling;
        }
        Model model = models.get(modelId);
        if (model == null) {
            return "unregistered resolved model";
        }
        // The capture-time box only feeds face culling. Fence-like cells always
        // render every face, and models without face-culled quads (vines,
        // other cullface-free models) never reach the test, so a
        // connection-dependent box only matters otherwise.
        if (f.bboxDynamic && (f.classBits & CLASS_FENCE_LIKE) == 0 && hasCulledFaceQuads(model)) {
            return "position-dependent bounding box";
        }
        return modelIneligibilityReason(f, model);
    }

    private static String cullingIneligibilityReason(Facts f) {
        // Block's implementation is the bbox/opaque-neighbour test the shader
        // ports. The three overrides with shader semantics are fence-like
        // always-render, snow layer comparison, and fast/fancy leaves. Any
        // other implementation is arbitrary Java and must stay on CPU.
        boolean base = f.shouldSideImpl.equals(Block.class.getName());
        boolean modelled = (f.classBits & (CLASS_FENCE_LIKE | CLASS_SNOW | CLASS_LEAVES)) != 0;
        if (!base && !modelled) {
            return "unmodelled shouldSideBeRendered implementation " + f.shouldSideImpl;
        }
        if (!f.doesSideImpl.equals(Block.class.getName()) && !f.doesSideImpl.equals("<missing>")) {
            return "unmodelled doesSideBlockRendering implementation " + f.doesSideImpl;
        }
        return null;
    }

    private static boolean hasCulledFaceQuads(Model model) {
        if (model.weighted) {
            for (Variant variant : model.variants) {
                if (hasCulledFaceQuads(variant.quads)) {
                    return true;
                }
            }
            return false;
        }
        return hasCulledFaceQuads(model.quads);
    }

    private static boolean hasCulledFaceQuads(QuadLists quads) {
        for (int layer = 0; layer < 4; layer++) {
            for (int face = 1; face < 7; face++) {
                if (!quads.lists[layer * 7 + face].isEmpty()) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String modelIneligibilityReason(Facts f, Model model) {
        if (!deterministicModelClass(model.className)) {
            return "unaudited model class " + model.className;
        }
        if (model.weighted) {
            if (model.variants.isEmpty()) {
                return "weighted model with no variants";
            }
            for (Variant variant : model.variants) {
                String reason = quadListsIneligibilityReason(f, variant.quads);
                if (reason != null) {
                    return reason;
                }
            }
            return null;
        }
        return quadListsIneligibilityReason(f, model.quads);
    }

    private static String quadListsIneligibilityReason(Facts f, QuadLists quads) {
        for (int layer = 0; layer < 4; layer++) {
            if ((f.layerMask & (1 << layer)) == 0) {
                continue;
            }
            if (quads.total(layer) > CELL_VERTEX_CAP / 4) {
                return "too many quads in layer " + layer;
            }
            for (int face = 0; face < 7; face++) {
                for (Quad quad : quads.lists[layer * 7 + face]) {
                    if (!quad.supported) {
                        return "unsupported baked quad format/class";
                    }
                    if (quad.tintIndex >= 0 && f.tintKind == TINT_NONE) {
                        return "unresolved custom tint handler";
                    }
                }
            }
        }
        return null;
    }

    private static boolean deterministicModelClass(String className) {
        // Vanilla/Forge static baked-model implementations are deterministic for
        // a resolved state. BuildCraft's pipe is the one explicitly audited modded
        // model admitted by the capture proof. Arbitrary lookalike class names are
        // intentionally not enough.
        return className.equals("net.minecraft.client.renderer.block.model.SimpleBakedModel")
                || className.equals("net.minecraft.client.renderer.block.model.WeightedBakedModel")
                || className.contains("VanillaModelWrapper")
                || className.contains("MultipartBakedModel")
                || className.startsWith("buildcraft.") && className.endsWith("ModelPipe");
    }

    private static Model exportModel(int id, IBlockState state, IBakedModel model) {
        boolean ao = model.isAmbientOcclusion(state);
        String className = model.getClass().getName();
        if (className.contains("MultipartBakedModel") && multipartHasRandomPart(model, 0)) {
            // MultipartBakedModel.getQuads hands each part rand, rand+1, ...; a
            // weighted part (e.g. fire's alternating textures) therefore picks a
            // position-dependent variant that one exported quad list can't hold.
            // The label must not match deterministicModelClass, which keys on
            // the class name: this model is unsupported, not empty.
            return new Model(id, ao, false, "random-part multipart",
                    new QuadLists(), List.of());
        }
        List<Object> weighted = weightedVariants(model);
        if (model instanceof WeightedBakedModel && weighted == null) {
            return new Model(id, ao, true, "unreadable weighted model",
                    new QuadLists(), List.of());
        }
        if (weighted != null) {
            List<Variant> variants = new ArrayList<>(weighted.size());
            for (Object entry : weighted) {
                IBakedModel variantModel = weightedModel(entry);
                if (variantModel == null) {
                    return new Model(id, ao, true, "unreadable weighted variant",
                            new QuadLists(), List.of());
                }
                variants.add(new Variant(weightedWeight(entry), captureQuads(state, variantModel)));
            }
            return new Model(id, ao, true, className, new QuadLists(), List.copyOf(variants));
        }
        return new Model(id, ao, false, className, captureQuads(state, model), List.of());
    }

    /** Captures deterministic per-layer quad lists. Render layer is restored
     * exactly because Forge models may branch on MinecraftForgeClient state. */
    private static QuadLists captureQuads(IBlockState state, IBakedModel model) {
        QuadLists out = new QuadLists();
        BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        try {
            for (BlockRenderLayer layer : BlockRenderLayer.values()) {
                ForgeHooksClient.setRenderLayer(layer);
                for (int face = -1; face < 6; face++) {
                    EnumFacing side = face < 0 ? null : EnumFacing.values()[face];
                    List<Quad> packed = new ArrayList<>();
                    for (BakedQuad quad : model.getQuads(state, side, 0)) {
                        packed.add(exportQuad(quad));
                    }
                    out.lists[layer.ordinal() * 7 + face + 1] = List.copyOf(packed);
                }
            }
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
        return out;
    }

    private static Quad exportQuad(BakedQuad quad) {
        return new Quad(quad, planFor(quad.getFormat()), !pipeOverridden(quad.getClass()));
    }

    private static boolean pipeOverridden(Class<?> cls) {
        return PIPE_OVERRIDDEN.computeIfAbsent(cls, GpuMeshTable::pipeOverriddenSlow);
    }

    private static boolean pipeOverriddenSlow(Class<?> cls) {
        try {
            return cls.getMethod("pipe", IVertexConsumer.class).getDeclaringClass() != BakedQuad.class;
        } catch (Throwable t) {
            return true;
        }
    }

    private static boolean fillElem(ElemInfo info, VertexFormatElement element) {
        VertexFormatElement.EnumType type = element.getType();
        if (type != VertexFormatElement.EnumType.FLOAT
                && type != VertexFormatElement.EnumType.UBYTE
                && type != VertexFormatElement.EnumType.USHORT
                && type != VertexFormatElement.EnumType.BYTE
                && type != VertexFormatElement.EnumType.SHORT) {
            return false;
        }
        info.type = type.ordinal();
        info.size = type.getSize();
        info.mask = (256 << (8 * (info.size - 1))) - 1;
        info.count = element.getElementCount();
        return true;
    }

    private static QuadPlan planFor(VertexFormat format) {
        QuadPlan cached = QUAD_PLANS.get(format);
        if (cached != null) {
            return cached.valid ? cached : null;
        }
        QuadPlan plan = new QuadPlan();
        plan.valid = true;
        for (int e = 0; e < format.getElementCount() && plan.valid; e++) {
            VertexFormatElement element = format.getElement(e);
            ElemInfo target = null;
            switch (element.getUsage()) {
                case POSITION -> target = plan.pos;
                case COLOR -> target = plan.color;
                case UV -> target = element.getIndex() == 1 ? plan.uv1
                        : element.getIndex() == 0 ? plan.uv0 : null;
                case NORMAL -> target = plan.normal;
                default -> {
                }
            }
            if (target != null) {
                if (!fillElem(target, element)) {
                    plan.valid = false;
                    break;
                }
                target.byteOff = format.getOffset(e);
                if (target == plan.pos) {
                    if (element.getElementCount() < 3) {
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

    private static int packElem(ElemInfo info) {
        return (info.byteOff & 0xff) | ((info.type & 7) << 8) | ((info.count & 15) << 11)
                | ((info.size & 7) << 15);
    }

    /** Exact LightUtil.unpack component decode for one vertex. */
    private static float dec(int[] from, int vertexStartBytes, ElemInfo info, int component) {
        if (component >= info.count) {
            return 0f;
        }
        int pos = vertexStartBytes + info.byteOff + info.size * component;
        int index = pos >> 2;
        int offset = pos & 3;
        int bits = from[index] >>> (offset * 8);
        if ((pos + info.size - 1) / 4 != index) {
            bits |= from[index + 1] << ((4 - offset) * 8);
        }
        bits &= info.mask;
        if (info.type == VertexFormatElement.EnumType.FLOAT.ordinal()) {
            return Float.intBitsToFloat(bits);
        }
        if (info.type == VertexFormatElement.EnumType.UBYTE.ordinal()
                || info.type == VertexFormatElement.EnumType.USHORT.ordinal()) {
            return (float) bits / info.mask;
        }
        if (info.type == VertexFormatElement.EnumType.BYTE.ordinal()) {
            return (float) (byte) bits / (info.mask >> 1);
        }
        return (float) (short) bits / (info.mask >> 1);
    }

    private static float[] position(int[] data, int stride, ElemInfo pos, int vertex) {
        int start = vertex * stride;
        return new float[]{dec(data, start, pos, 0), dec(data, start, pos, 1), dec(data, start, pos, 2)};
    }

    /** Host-exact generated normal: f32 cross/sum followed by Java's double
     * sqrt/reciprocal chain, matching the harness metadata. Returns zeroes when
     * baked normals are present (the shader then uses the baked elements). */
    private static float[] generatedNormal(int[] data, QuadPlan plan, int stride) {
        float[] zero = {0f, 0f, 0f};
        if (plan.hasNormal && plan.normal.count >= 3) {
            float nx = dec(data, 0, plan.normal, 0);
            float ny = dec(data, 0, plan.normal, 1);
            float nz = dec(data, 0, plan.normal, 2);
            if (nx != -1f || ny != -1f || nz != -1f) {
                return zero;
            }
        }
        float[] p0 = position(data, stride, plan.pos, 0);
        float[] p1 = position(data, stride, plan.pos, 1);
        float[] p2 = position(data, stride, plan.pos, 2);
        float[] p3 = position(data, stride, plan.pos, 3);
        float ax = p3[0] - p1[0];
        float ay = p3[1] - p1[1];
        float az = p3[2] - p1[2];
        float bx = p2[0] - p0[0];
        float by = p2[1] - p0[1];
        float bz = p2[2] - p0[2];
        float nx = by * az - bz * ay;
        float ny = ax * bz - az * bx;
        float nz = bx * ay - by * ax;
        float len = (float) (1.0d / Math.sqrt((double) (nx * nx + ny * ny + nz * nz)));
        return new float[]{nx * len, ny * len, nz * len};
    }

    private static int lightPackedKind(Block block, String impl) {
        if (impl.equals(BlockLiquid.class.getName())) {
            return LIGHT_LIQUID;
        }
        if (impl.equals(BlockMagma.class.getName())) {
            return LIGHT_CONSTANT;
        }
        if (impl.equals(Block.class.getName())) {
            return LIGHT_DEFAULT;
        }
        // Vanilla stair blocks delegate to their full-cube model state. None of
        // vanilla's stair model blocks emits light, so the visible behaviour is
        // identical to Block's default. Modded stair subclasses stay custom:
        // their model state may have different light behaviour.
        if (impl.equals(BlockStairs.class.getName()) && block.getClass() == BlockStairs.class) {
            return LIGHT_DEFAULT;
        }
        return LIGHT_CUSTOM;
    }

    /** Null when the shader can reproduce this state's positional lighting
     * facts exactly. Forge's world/position-sensitive hooks are conservative
     * gates because arbitrary Java implementations cannot be exported. */
    /** Halo (neighbour) states: positional light hooks, and doesSideBlockRendering
     * overrides (slabs, stairs, modded): Forge's Block.shouldSideBeRendered culls
     * against the neighbour's doesSideBlockRendering, while the shader only knows
     * the neighbour's opaque-cube fact. */
    public static String haloIneligibilityReason(Facts f) {
        String light = lightIneligibilityReason(f);
        if (light != null) {
            return light;
        }
        if (!f.doesSideImpl.equals(Block.class.getName()) && !f.doesSideImpl.equals("<missing>")) {
            return "neighbour doesSideBlockRendering implementation " + f.doesSideImpl;
        }
        return null;
    }

    /** Render-setting changes (fancy graphics flips leaves' layer and opacity)
     * and resource reloads go through RenderGlobal.loadRenderers: re-derive
     * every state fact lazily. */
    public void invalidateStateFacts() {
        synchronized (this) {
            facts.clear();
            revision++;
        }
        STATE_EPOCH.incrementAndGet();
    }

    /** Bumped by invalidateStateFacts; per-thread caches derived from facts check it. */
    public static final java.util.concurrent.atomic.AtomicInteger STATE_EPOCH =
            new java.util.concurrent.atomic.AtomicInteger();

    public static String lightIneligibilityReason(Facts f) {
        if (f.lightPackedKind == LIGHT_CUSTOM) {
            return "unmodelled packed-light implementation " + f.lightPackedImpl;
        }
        if (!f.lightOpacityImpl.equals(Block.class.getName())) {
            return "position-dependent light opacity " + f.lightOpacityImpl;
        }
        if (!f.lightValueImpl.equals(Block.class.getName())) {
            return "position-dependent light value " + f.lightValueImpl;
        }
        return null;
    }

    private static int classBits(IBlockState state, String className, String shouldSideImpl,
            boolean defaultInvisible) {
        // The shader implements behaviour, not names. For the three vanilla
        // culling overrides it models, key the bits from the method
        // implementation actually inherited by this block; subclasses that
        // inherit it unchanged therefore stay eligible, while overriding
        // subclasses fail the culling gate below.
        boolean fenceLike = shouldSideImpl.endsWith("BlockFence") || shouldSideImpl.endsWith("BlockPane")
                || shouldSideImpl.endsWith("BlockWall") || shouldSideImpl.endsWith("BlockFenceGate");
        boolean snow = shouldSideImpl.endsWith("BlockSnow");
        boolean leaves = shouldSideImpl.endsWith("BlockLeaves")
                || shouldSideImpl.endsWith("BlockOldLeaf") || shouldSideImpl.endsWith("BlockNewLeaf");
        boolean pistonish = className.contains("Piston") || className.contains("BlockStairs");
        return (defaultInvisible ? CLASS_DEFAULT_INVISIBLE : 0)
                | (fenceLike ? CLASS_FENCE_LIKE : 0)
                | (snow ? CLASS_SNOW : 0)
                | (leaves ? CLASS_LEAVES : 0)
                | (pistonish ? CLASS_PISTONISH_STAIRS : 0)
                | (className.contains("BlockBeacon") ? CLASS_BEACON : 0)
                | (className.contains("BlockCauldron") ? CLASS_CAULDRON : 0)
                | (className.contains("BlockHopper") ? CLASS_HOPPER : 0)
                | ((state.getBlock() instanceof BlockSlab) ? CLASS_SLAB : 0)
                | (neighborBrightness(state) ? CLASS_NEIGHBOR_BRIGHT : 0);
    }

    /** ChunkCache.getLightForExt's neighbour-max input; modded overrides of
     * {@code getUseNeighborBrightness(state)} are honoured because the host
     * evaluates the real method per raw state. A throwing override is
     * treated conservatively as true, matching what the vanilla light query
     * would attempt. */
    private static boolean neighborBrightness(IBlockState state) {
        try {
            return state.useNeighborBrightness();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private static String implementationName(Block block, String name, Class<?>... params) {
        try {
            return block.getClass().getMethod(name, params).getDeclaringClass().getName();
        } catch (Throwable first) {
            // Production instances run SRG names; development runs MCP names.
            // Reflection strings are not reobfuscated, so try the SRG name of
            // vanilla's culling hook explicitly.
            if (name.equals("shouldSideBeRendered")) {
                try {
                    return block.getClass().getMethod("func_176225_a", params).getDeclaringClass().getName();
                } catch (Throwable ignored) {
                }
            }
            if (name.equals("getPackedLightmapCoords")) {
                try {
                    return block.getClass().getMethod("func_185484_c", params).getDeclaringClass().getName();
                } catch (Throwable ignored) {
                }
            }
            return "<missing>";
        }
    }

    private static IBlockAccess dummyAccess() {
        IBlockAccess existing = dummyAccess;
        if (existing != null) {
            return existing;
        }
        synchronized (GpuMeshTable.class) {
            if (dummyAccess == null) {
                dummyAccess = (IBlockAccess) java.lang.reflect.Proxy.newProxyInstance(
                        GpuMeshTable.class.getClassLoader(), new Class<?>[]{IBlockAccess.class},
                        (proxy, method, args) -> {
                            Class<?> result = method.getReturnType();
                            if (result == boolean.class) {
                                return false;
                            }
                            if (result == int.class) {
                                return 0;
                            }
                            if (result == float.class) {
                                return 0f;
                            }
                            return null;
                        });
            }
            return dummyAccess;
        }
    }

    /** IBlockAccess whose getBlockState returns the block's own default state
     * everywhere — used to detect bounding boxes that consult neighbours. */
    private static IBlockAccess probeAccess(IBlockState state) {
        IBlockState neighbor = state.getBlock().getDefaultState();
        return (IBlockAccess) java.lang.reflect.Proxy.newProxyInstance(
                GpuMeshTable.class.getClassLoader(), new Class<?>[]{IBlockAccess.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("getBlockState")) {
                        return neighbor;
                    }
                    Class<?> result = method.getReturnType();
                    if (result == boolean.class) {
                        return false;
                    }
                    if (result == int.class) {
                        return 0;
                    }
                    if (result == float.class) {
                        return 0f;
                    }
                    return null;
                });
    }

    /** True when any selectable part of a multipart model is a weighted model
     * with more than one variant (or a nested multipart that has one). An
     * unreadable part map is conservatively treated as random. */
    private static boolean multipartHasRandomPart(IBakedModel model, int depth) {
        if (depth > 4) {
            return true;
        }
        try {
            for (Class<?> type = model.getClass(); type != null && type != Object.class; type = type.getSuperclass()) {
                for (Field field : type.getDeclaredFields()) {
                    if (!Map.class.isAssignableFrom(field.getType()) || Modifier.isStatic(field.getModifiers())) {
                        continue;
                    }
                    field.setAccessible(true);
                    Object value = field.get(model);
                    if (!(value instanceof Map)) {
                        continue;
                    }
                    for (Object part : ((Map<?, ?>) value).values()) {
                        if (!(part instanceof IBakedModel)) {
                            continue;
                        }
                        IBakedModel partModel = (IBakedModel) part;
                        List<Object> variants = weightedVariants(partModel);
                        if (partModel instanceof WeightedBakedModel && (variants == null || variants.size() > 1)) {
                            return true;
                        }
                        if (partModel.getClass().getName().contains("MultipartBakedModel")
                                && multipartHasRandomPart(partModel, depth + 1)) {
                            return true;
                        }
                    }
                    return false;
                }
            }
        } catch (Throwable t) {
            return true;
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> weightedVariants(IBakedModel model) {
        if (!(model instanceof WeightedBakedModel)) {
            return null;
        }
        try {
            if (weightedModelsField == null) {
                for (Field field : WeightedBakedModel.class.getDeclaredFields()) {
                    if (field.getType() == List.class) {
                        weightedModelsField = field;
                        weightedModelsField.setAccessible(true);
                        break;
                    }
                }
                if (weightedModelsField == null) {
                    return null;
                }
            }
            return (List<Object>) (List<?>) weightedModelsField.get(model);
        } catch (Throwable t) {
            return null;
        }
    }

    private static int weightedWeight(Object entry) {
        try {
            if (itemWeightField == null) {
                for (Field field : net.minecraft.util.WeightedRandom.Item.class.getDeclaredFields()) {
                    if (field.getType() == int.class) {
                        itemWeightField = field;
                        itemWeightField.setAccessible(true);
                        break;
                    }
                }
                if (itemWeightField == null) {
                    return 1;
                }
            }
            return itemWeightField.getInt(entry);
        } catch (Throwable t) {
            return 1;
        }
    }

    private static IBakedModel weightedModel(Object entry) {
        try {
            if (weightedModelField == null) {
                for (Field field : entry.getClass().getDeclaredFields()) {
                    if (IBakedModel.class.isAssignableFrom(field.getType())) {
                        weightedModelField = field;
                        weightedModelField.setAccessible(true);
                        break;
                    }
                }
                if (weightedModelField == null) {
                    return null;
                }
            }
            return (IBakedModel) weightedModelField.get(entry);
        } catch (Throwable t) {
            return null;
        }
    }
}
