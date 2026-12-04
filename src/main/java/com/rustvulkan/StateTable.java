/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBreakable;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.model.MultipartBakedModel;
import net.minecraft.client.renderer.block.model.SimpleBakedModel;
import net.minecraft.client.renderer.block.model.WeightedBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.client.renderer.vertex.VertexFormatElement;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraftforge.client.ForgeHooksClient;
import net.minecraftforge.client.MinecraftForgeClient;
import net.minecraftforge.common.property.IExtendedBlockState;
import net.minecraftforge.fluids.IFluidBlock;

/**
 * Per-world numbering of block states for the Rust mirror. Ids are dense (1, 2, 3, ... in order
 * of first use; 0 means nothing) and each id is defined once, with a state definition record
 * written just before the first record that uses it. Definitions carry only what Java alone
 * knows: the model location from the block's state mapper (Rust reads the blockstate and model
 * files itself), a few flags that are code on the Java side, the default tint and map colour.
 *
 * <p>Our own numbering rather than {@code Block.BLOCK_STATE_IDS}: it's dense on every Cleanroom
 * build, covers states that aren't in the registry map, and Rust only learns states that
 * actually appear. Client thread only.
 */
final class StateTable {

    /** {@code flags} bits; must match {@code native/src/world.rs}. */
    static final int INVISIBLE = 1;
    static final int LIQUID = 1 << 1;
    static final int OPAQUE = 1 << 2;
    static final int FULL_CUBE = 1 << 3;
    static final int COLLIDES = 1 << 4;
    /** Hides faces against the same state (glass, ice: {@code BlockBreakable}). */
    static final int SELF_CULL = 1 << 5;
    /** {@code Block.EnumOffsetType}: random per-position offset (flowers, grass). */
    static final int OFFSET_XZ = 1 << 6;
    static final int OFFSET_XYZ = 1 << 7;
    static final int LAYER_SHIFT = 8;
    /** Which biome colour tinted quads use (see {@link TintProbe}): grass, foliage, water. */
    static final int TINT_GRASS = 1 << 10;
    static final int TINT_FOLIAGE = 1 << 11;
    static final int TINT_WATER = 1 << 12;
    /** Tint depends on position in a way Rust can't model: Java sends per-block colours. */
    static final int TINT_CUSTOM = 1 << 13;
    /** {@code isBlockNormalCube}: ambient occlusion value 0.2. */
    static final int NORMAL_CUBE = 1 << 14;
    /** {@code getLightOpacity() < 15}: light passes (Forge light matrix). */
    static final int LIGHT_PASSES = 1 << 15;
    /** Bits 16..19: the state's own light emission. */
    static final int LIGHT_SHIFT = 16;
    /** Bits 20..23: {@code BlockLiquid.LEVEL} for vanilla liquids (fluid heights and flow). */
    static final int LEVEL_SHIFT = 20;
    /** {@code getMaterial().blocksMovement()} (liquid flow). */
    static final int BLOCKS_MOVEMENT = 1 << 24;
    /** {@code getBlockFaceShape(..., side) == SOLID} on its sides (water overlay texture). */
    static final int FACE_SOLID = 1 << 25;
    /** {@code getMaterial().isSolid()} (fluid heights). */
    static final int MATERIAL_SOLID = 1 << 26;
    static final int TILE_ENTITY = 1 << 27;
    /** {@code IBakedModel.isAmbientOcclusion(state)} — Forge smooth lighting applies. */
    static final int AMBIENT_OCCLUSION = 1 << 28;
    /** The block declares unlisted properties ({@code IExtendedBlockState}): its
     * baked model's quads may vary per position, so Java sends per-cell quads
     * (tag 70) like vanilla's renderBlock does through {@code getExtendedState}. */
    static final int QUADS_CUSTOM = 1 << 29;
    /** {@code getPackedLightmapCoords}/{@code getLightValue(world,pos)} overridden:
     * the cell's packed light varies per position; Java sends tag-71 records. */
    static final int LIGHT_CUSTOM = 1 << 30;
    private static final int NO_TINT = -1;
    /** {@code getActualState}/{@code getExtendedState}: dev name and runtime (SRG) name —
     * a block can carry unlisted properties through {@code getExtendedState} without
     * overriding {@code getActualState}, so both mark the drawn form position-dependent. */
    private static final String[] ACTUAL_STATE_NAMES = {"getActualState", "func_176221_a", "getExtendedState"};
    /** {@code getPackedLightmapCoords(IBlockState,IBlockAccess,BlockPos)}: a vanilla
     * method Forge patched to feed its light pipeline — dev name and SRG name — plus
     * the Forge position-aware {@code getLightValue} overload the default impl calls. */
    private static final String[] PACKED_LIGHT_NAMES = {"getPackedLightmapCoords", "func_185484_c"};

    private final Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
    private final Map<Class<?>, Boolean> actualState = new IdentityHashMap<>();
    /** 1 = overrides getActualState, 2 = doesn't, 0 (default) = not probed yet. */
    private final it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap<Block> actualStateByBlock =
            new it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap<>();
    private final it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap<Block> customLightByBlock =
            new it.unimi.dsi.fastutil.objects.Reference2ByteOpenHashMap<>();
    /** States with a position-dependent tint: bitmask of the tint indexes that
     * need per-cell evaluation (0 = not custom). */
    private final Reference2IntOpenHashMap<IBlockState> customTintIndex = new Reference2IntOpenHashMap<>();
    private final Set<IBlockState> customQuads = Collections.newSetFromMap(new IdentityHashMap<>());
    private int next = 1;

    StateTable() {
        ids.defaultReturnValue(-1);
    }

    /**
     * Whether the block's look depends on its neighbours ({@code getActualState} overridden:
     * tall flowers, doors, fences, snowy grass, ...). Only those cells cost per-block work.
     */
    boolean hasActualState(Block block) {
        // Per block instance, identity-hashed: this runs per palette entry and per
        // neighbour on every block change, so no class lookups or lambdas.
        byte known = actualStateByBlock.getByte(block);
        if (known == 0) {
            known = actualState.computeIfAbsent(block.getClass(), StateTable::overridesActualState) ? (byte) 1 : (byte) 2;
            actualStateByBlock.put(block, known);
        }
        return known == 1;
    }

    private static boolean overridesActualState(Class<?> type) {
        for (Class<?> c = type; c != null && c != Block.class; c = c.getSuperclass()) {
            for (String name : ACTUAL_STATE_NAMES) {
                try {
                    c.getDeclaredMethod(name, IBlockState.class, IBlockAccess.class, BlockPos.class);
                    return true;
                } catch (NoSuchMethodException ignored) {
                    // keep looking up the hierarchy
                }
            }
        }
        return false;
    }

    /** The state as it is drawn at {@code pos}; the stored state when that fails or isn't needed. */
    IBlockState actual(IBlockState state, IBlockAccess world, BlockPos pos) {
        if (!hasActualState(state.getBlock())) {
            return state;
        }
        try {
            return state.getActualState(world, pos);
        } catch (RuntimeException e) {
            return state;
        }
    }

    /** Whether the block's packed light depends on position ({@code getPackedLightmapCoords}
     * or the Forge {@code getLightValue(world,pos)} overload overridden). Only those cells
     * cost per-block light evaluation — the same probe shape as {@link #hasActualState}. */
    boolean customLight(Block block) {
        byte known = customLightByBlock.getByte(block);
        if (known == 0) {
            known = overridesPackedLight(block.getClass()) ? (byte) 1 : (byte) 2;
            customLightByBlock.put(block, known);
        }
        return known == 1;
    }

    private static boolean overridesPackedLight(Class<?> type) {
        for (Class<?> c = type; c != null && c != Block.class; c = c.getSuperclass()) {
            // Vanilla BlockLiquid's override (per component, the max of the cell
            // and the one above) is ported natively: Rust's light matrix and
            // fluid mesher apply it to every LIQUID cell. As a per-cell record it
            // cost seven packed-light world queries per lava cell — most of the
            // client thread during a Nether join. A subclass overriding it again
            // is still caught on its own class above this one.
            if (c == BlockLiquid.class) {
                continue;
            }
            for (String name : PACKED_LIGHT_NAMES) {
                try {
                    c.getDeclaredMethod(name, IBlockState.class, IBlockAccess.class, BlockPos.class);
                    return true;
                } catch (NoSuchMethodException ignored) {
                }
            }
            try {
                c.getDeclaredMethod("getLightValue", IBlockState.class, IBlockAccess.class, BlockPos.class);
                return true;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return false;
    }

    /** Forgets every id (the Rust side forgets them on the same reset record). */
    void clear() {
        ids.clear();
        actualState.clear();
        actualStateByBlock.clear();
        customLightByBlock.clear();
        customTintIndex.clear();
        customQuads.clear();
        next = 1;
    }

    /**
     * The state's id, writing its definition into {@code feed} first if it is new. {@code pos}
     * is a real position in a loaded chunk near where the state is used; the tint probe calls the
     * block's colour handler there.
     */
    int id(IBlockState state, FeedBuffer feed, IBlockAccess world, BlockPos pos) {
        int id = ids.getInt(state);
        if (id >= 0) {
            return id;
        }
        id = next++;
        ids.put(state, id);
        byte[] model = modelLocation(state).getBytes(StandardCharsets.UTF_8);
        IBakedModel bakedModel = modelFor(state);
        int sprites = model.length > FLUID_PREFIX ? 3 : 0;
        List<Part> parts = bakedModel == null ? null : fileParts(state, bakedModel);
        List<int[]> quads = (parts == null && bakedModel != null) ? bakeQuads(bakedModel, state) : List.of();
        // Every tint index the quads use is classified separately: a biome colour
        // (Rust blends it), a fixed colour (folded into the quad now), or a
        // position-dependent answer Java keeps evaluating per cell. Index 0 is
        // always probed — it feeds `tint` and the TINT_* compat flags.
        int usedMask = 1 | usedTintIndexes(quads);
        long tintKinds = 0;
        int customMask = 0;
        int[] foldRgb = new int[16];
        int fixed0 = tint(state, 0);
        for (int k = 0; k < 16 && (usedMask >>> k) != 0; k++) {
            if ((usedMask >>> k & 1) == 0) {
                continue;
            }
            int fixed = k == 0 ? fixed0 : tint(state, k);
            int kind = TintProbe.classify(state, world, pos, fixed, k);
            tintKinds |= (long) kind << (k * 4);
            if (kind == TintProbe.CUSTOM) {
                customMask |= 1 << k;
            }
            foldRgb[k] = kind == TintProbe.NONE ? fixed : NO_TINT;
        }
        applyTintKinds(quads, tintKinds, foldRgb);
        int flags = flags(state, world)
                | tintFlags((int) (tintKinds & 15))
                | (customMask != 0 ? TINT_CUSTOM : 0)
                | (customLight(state.getBlock()) ? LIGHT_CUSTOM : 0);
        if (bakedModel != null && ambientOcclusion(bakedModel, state)) {
            flags |= AMBIENT_OCCLUSION;
        }
        if (customMask != 0) {
            customTintIndex.put(state, customMask);
        }
        if (parts == null && bakedModel != null && state instanceof IExtendedBlockState) {
            // The shared def quads are baked from the unlisted-property-free
            // state; the real geometry arrives per cell through tag 70.
            flags |= QUADS_CUSTOM;
            customQuads.add(state);
        }
        if (parts != null) {
            // Rust bakes the geometry from the blockstate/model JSONs — same
            // header as TAG_STATE_DEF, a part list where the quads were. Ship
            // each part's model file (+ parents/textures) before the record.
            for (Part part : parts) {
                RustVulkanMod.ensureAssetFile(new String(part.path, StandardCharsets.UTF_8));
            }
            long size = 40L + model.length + 16L * sprites;
            for (Part part : parts) {
                size += 20L + part.path.length;
                for (Map.Entry<String, byte[]> e : part.tex.entrySet()) {
                    size += 8L + e.getKey().getBytes(StandardCharsets.UTF_8).length + e.getValue().length;
                }
            }
            feed.begin(FeedBuffer.TAG_STATE_FILE, size)
                    .putInt(id)
                    .putInt(flags)
                    .putInt(mapColor(state, world))
                    .putInt(fixed0)
                    .putLong(tintKinds)
                    .putString(model)
                    .putInt(parts.size());
            for (Part part : parts) {
                feed.putInt(part.x).putInt(part.y).putInt(part.uvlock).putString(part.path);
                feed.putInt(part.tex.size());
                for (Map.Entry<String, byte[]> e : part.tex.entrySet()) {
                    feed.putString(e.getKey().getBytes(StandardCharsets.UTF_8)).putString(e.getValue());
                }
            }
        } else {
            feed.begin(FeedBuffer.TAG_STATE_DEF, 40L + model.length + 100L * quads.size() + 16L * sprites)
                    .putInt(id)
                    .putInt(flags)
                    .putInt(mapColor(state, world))
                    .putInt(fixed0)
                    .putLong(tintKinds)
                    .putString(model)
                    .putInt(quads.size());
            for (int[] quad : quads) {
                feed.putInts(quad, quad.length);
            }
        }
        feed.putInt(sprites);
        if (sprites != 0) {
            String still = new String(model, FLUID_PREFIX, model.length - FLUID_PREFIX, StandardCharsets.UTF_8);
            spriteRect(feed, still);
            spriteRect(feed, still.replace("_still", "_flow"));
            spriteRect(feed, "minecraft:blocks/water_overlay");
        }
        return id;
    }

    private static final int FLUID_PREFIX = "fluid:".length();
    /** Quad lookup order: general quads first, then one getQuads call per face. */
    private static final EnumFacing[] QUAD_SIDES = {
            null, EnumFacing.DOWN, EnumFacing.UP, EnumFacing.NORTH,
            EnumFacing.SOUTH, EnumFacing.WEST, EnumFacing.EAST };
    /** Pathological models can't grow the record without bound. */
    private static final int MAX_QUADS = 1024;
    /** Quad header flags (byte 2 of the per-quad header int). */
    private static final int Q_SHADE = 1;
    private static final int Q_OPAQUE = 2;
    private static final int Q_TINTED = 4;

    /** The {@code IBakedModel} vanilla's {@code renderBlock} would draw, or null
     * for non-MODEL render types and resolution failures. */
    private static IBakedModel modelFor(IBlockState state) {
        if (state.getRenderType() != EnumBlockRenderType.MODEL) {
            return null;
        }
        try {
            return Minecraft.getMinecraft().getBlockRendererDispatcher()
                    .getBlockModelShapes().getModelForState(state);
        } catch (RuntimeException e) {
            return null;
        }
    }

    /** {@code IBakedModel.isAmbientOcclusion(state)} — Forge smooth lighting applies. */
    private static boolean ambientOcclusion(IBakedModel model, IBlockState state) {
        try {
            return model.isAmbientOcclusion(state);
        } catch (Throwable ignored) {
            return true;
        }
    }

    /**
     * The model's quads as vanilla's {@code renderBlock} would draw them: for each
     * layer the block renders in ({@code canRenderInLayer}), the
     * {@code getQuads(state, null)} set, then one sided {@code getQuads} call per face
     * (the side is the quad's cull face). Models branch on
     * {@code MinecraftForgeClient.getRenderLayer()} (BC's pipe caches key by layer:
     * the frame is CUTOUT, the glass centre TRANSLUCENT), so each quad records the
     * layer it was baked under for the mesher to route. Forge's fluid blocks and
     * custom {@code IBakedModel}s resolve here — the fallback for models with no
     * JSON we can bake.
     */
    private static List<int[]> bakeQuads(IBakedModel model, IBlockState state) {
        net.minecraft.util.BlockRenderLayer previous = MinecraftForgeClient.getRenderLayer();
        List<int[]> quads = new ArrayList<>();
        try {
            for (net.minecraft.util.BlockRenderLayer layer : net.minecraft.util.BlockRenderLayer.values()) {
                boolean renderable;
                try {
                    renderable = state.getBlock().canRenderInLayer(state, layer);
                } catch (RuntimeException e) {
                    continue;
                }
                if (!renderable) {
                    continue;
                }
                ForgeHooksClient.setRenderLayer(layer);
                for (EnumFacing side : QUAD_SIDES) {
                    List<BakedQuad> part;
                    try {
                        part = model.getQuads(state, side, 0L);
                    } catch (RuntimeException e) {
                        continue;
                    }
                    for (BakedQuad quad : part) {
                        int[] rec = encodeQuad(quad, side, layer);
                        if (rec != null) {
                            quads.add(rec);
                        }
                    }
                    if (quads.size() >= MAX_QUADS) {
                        break;
                    }
                }
            }
        } finally {
            ForgeHooksClient.setRenderLayer(previous);
        }
        return quads;
    }

    /** One `(model, x, y, uvlock)` part of a blockstate selection; `weight` is
     * only used to replicate vanilla's pick from a multi-variant list. */
    record Part(byte[] path, int x, int y, int uvlock, int weight,
            java.util.Map<String, byte[]> tex) {}

    /**
     * The model file an item MRL resolves to through the blockstate file —
     * {@code mymod:block_foo#facing=east} → {@code blockstates/foo.json}'s
     * {@code "facing=east"} entry. Only unrotated single variants qualify: the
     * item bake has no variant rotation.
     */
    static String blockstateItemFile(ModelResourceLocation mrl) {
        JsonObject bs = ItemModels.modelJson(mrl.getNamespace(), "blockstates/" + mrl.getPath() + ".json");
        if (bs == null || bs.has("forge_marker") || !bs.has("variants") || !bs.get("variants").isJsonObject()) {
            return null;
        }
        List<Part> parts = variantParts(bs.getAsJsonObject("variants").get(mrl.getVariant()), VARIANT_KEYS);
        if (parts == null || parts.size() != 1) {
            return null;
        }
        Part part = parts.get(0);
        // The item bake honours neither variant rotations nor texture overlays.
        if (part.x != 0 || part.y != 0 || !part.tex.isEmpty()) {
            return null;
        }
        return new String(part.path, StandardCharsets.UTF_8);
    }

    /** Variant object fields vanilla reads — anything else is Forge loader
     * syntax ({@code loader}/{@code custom}/{@code submodel}/{@code transform}/
     * {@code textures}) we cannot reproduce. */
    private static final Set<String> VARIANT_KEYS = Set.of("model", "x", "y", "uvlock", "weight");
    /** Forge-V1 ({@code forge_marker: 1}) variant fields that leave the baked
     * geometry reproducible: {@code custom}/{@code transform} change geometry
     * or resolve through loader code -> reject. {@code submodel} expands into
     * extra baked parts (Forge's MultiModel); {@code textures} ships as a
     * per-part override map Rust resolves over the model's own map
     * ({@code IModel.retexture}); {@code smooth_lighting}/{@code gui3d} are
     * bake/display hints Java owns anyway. */
    private static final Set<String> FORGE_VARIANT_KEYS = Set.of(
            "model", "x", "y", "uvlock", "weight", "textures", "smooth_lighting", "gui3d", "submodel");
    /** Submodel variants can't nest submodels of their own (Forge V1 throws). */
    private static final Set<String> SUBMODEL_KEYS = Set.of(
            "model", "x", "y", "uvlock", "weight", "textures", "smooth_lighting", "gui3d");
    /** Bound matching the decoder's per-part texture-map cap. */
    private static final int MAX_PART_TEXTURES = 64;
    /** Wire bound in {@code native/src/protocol.rs}. */
    private static final int MAX_PARTS = 64;

    /**
     * The `(model, x, y, uvlock, textures)` entries this state's blockstate JSON
     * selects — the models the real baked model resolves to, letting Rust bake
     * the geometry from the files instead of Java shipping quads. Null for
     * anything not provably JSON-derived: missing/cyclic/malformed files,
     * variant fields beyond the supported set (loader/custom/transform),
     * custom baked-model classes, unresolvable states. Forge {@code
     * forge_marker: 1} files go through {@link #forgeMarkerParts} — condensed
     * buckets, spec'd keys, defaults, and {@code submodel} expansion into
     * extra parts matching {@code MultiModel.Baked}'s base+parts concat.
     */
    private static List<Part> fileParts(IBlockState state, IBakedModel model) {
        Block block = state.getBlock();
        net.minecraft.util.ResourceLocation reg = block.getRegistryName();
        if (reg == null) {
            return null;
        }
        JsonObject bs = ItemModels.modelJson(reg.getNamespace(), "blockstates/" + reg.getPath() + ".json");
        if (bs == null) {
            return null;
        }
        // forge_marker: 1 selects Forge's own variant syntax — handled below;
        // any other marker value is a format we don't reproduce.
        if (bs.has("forge_marker")) {
            try {
                if (bs.get("forge_marker").getAsInt() != 1) {
                    return null;
                }
            } catch (RuntimeException e) {
                return null;
            }
        }
        IBakedModel top = ItemModels.unwrapModel(model);
        try {
            if (bs.has("forge_marker")) {
                return forgeMarkerParts(state, block, bs, top);
            }
            if (bs.has("multipart")) {
                List<Part> parts = multipartParts(state, bs.get("multipart"));
                if (parts == null || parts.size() > MAX_PARTS
                        || !isJsonModel(top, MultipartBakedModel.class, state, expectedFaces(parts))) {
                    return null;
                }
                return parts;
            }
            if (!bs.has("variants") || !bs.get("variants").isJsonObject()) {
                return null;
            }
            String key = variantKey(state, block);
            JsonElement variants = key == null ? null : bs.getAsJsonObject("variants").get(key);
            List<Part> parts = variantParts(variants, VARIANT_KEYS);
            if (parts == null || parts.isEmpty()) {
                return null;
            }
            // The baked class proves the JSON drove the bake: a single variant is a
            // wrapped SimpleBakedModel, a list is a WeightedBakedModel — anything else
            // (missing model's BakedItemModel, custom loader output) stays on quads.
            boolean list = variants.isJsonArray() && variants.getAsJsonArray().size() > 1;
            if (!isJsonModel(top, list ? WeightedBakedModel.class : SimpleBakedModel.class,
                    state, expectedFaces(parts))) {
                return null;
            }
            return parts;
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Whether the resolved baked model is provably the JSON's product: the exact
     * class, or a subclass that doesn't override {@code getQuads} AND whose total
     * quad count equals the JSON's face count (catches constructor-injected
     * quads). Anything else can carry geometry the JSON doesn't describe.
     */
    private static boolean isJsonModel(IBakedModel top, Class<?> base, IBlockState state, int expectedFaces) {
        if (top.getClass() == base) {
            return true;
        }
        if (!base.isInstance(top) || ItemModels.overridesGetQuads(top.getClass(), base)) {
            return false;
        }
        return expectedFaces >= 0 && ItemModels.totalQuads(top, state) == expectedFaces;
    }

    /** Faces the part list should produce — verified against the real model
     * for non-exact baked classes; -1 when any chain can't be counted. */
    private static int expectedFaces(List<Part> parts) {
        int faces = 0;
        for (Part part : parts) {
            String path = new String(part.path, StandardCharsets.UTF_8);
            String rel = path.substring("assets/".length());
            int colon = rel.indexOf('/');
            String ns = rel.substring(0, colon);
            String modelRel = rel.substring(colon + 1, rel.length() - ".json".length());
            // modelRel = models/<path> -> strip the models/ prefix for chainFaceCount
            int n = ItemModels.chainFaceCount(ns, modelRel.substring("models/".length()));
            if (n < 0) {
                return -1;
            }
            faces += n;
        }
        return faces;
    }

    /** Copies {@code src}'s fields into {@code dst} only where {@code dst} doesn't
     * already set them — {@code Variant.sync}: earlier variants win for set
     * fields. {@code textures} maps merge per key — Forge's sync merges the
     * maps rather than replacing them wholesale. */
    private static void fillGaps(JsonObject dst, JsonObject src) {
        for (Map.Entry<String, JsonElement> e : src.entrySet()) {
            if (!dst.has(e.getKey())) {
                dst.add(e.getKey(), e.getValue());
            } else if (e.getKey().equals("textures") && dst.get("textures").isJsonObject()
                    && e.getValue().isJsonObject()) {
                JsonObject dstTex = dst.getAsJsonObject("textures");
                for (Map.Entry<String, JsonElement> t : e.getValue().getAsJsonObject().entrySet()) {
                    if (!dstTex.has(t.getKey())) {
                        dstTex.add(t.getKey(), t.getValue());
                    }
                }
            }
        }
    }

    /**
     * Forge's {@code forge_marker: 1} format ({@code ForgeBlockStateV1}): condensed
     * {@code "property": {"value": {variant}}} buckets are merged alphabetically
     * (earlier properties win for set fields), fully-specified {@code "a=b,c=d"}
     * keys override the permutation while inheriting its gaps, and {@code defaults}
     * fills what remains. {@code submodel(s)}/{@code textures}/{@code custom}/
     * {@code transform} carry loader semantics we can't bake -> reject.
     */
    private static List<Part> forgeMarkerParts(IBlockState state, Block block, JsonObject bs, IBakedModel top) {
        if (bs.has("altPaths") || bs.has("dependencies")) {
            return null;
        }
        JsonObject defaults = null;
        if (bs.has("defaults")) {
            if (!bs.get("defaults").isJsonObject()
                    || !FORGE_VARIANT_KEYS.containsAll(bs.getAsJsonObject("defaults").keySet())) {
                return null;
            }
            // "defaults variant cannot contain a simple submodel declaration".
            if (defaults.getAsJsonObject().has("submodel")
                    && defaults.getAsJsonObject().get("submodel").isJsonPrimitive()) {
                return null;
            }
            defaults = bs.getAsJsonObject("defaults");
        }
        if (!bs.has("variants") || !bs.get("variants").isJsonObject()) {
            return null;
        }
        JsonObject variants = bs.getAsJsonObject("variants");
        // Condensed buckets: value objects whose entries are variants —
        // objects or weighted arrays (property -> {value -> variant}).
        // Anything else is a spec'd variant object or a full key's entry.
        List<String> props = new ArrayList<>();
        Map<String, JsonObject> buckets = new java.util.HashMap<>();
        for (Map.Entry<String, JsonElement> e : variants.entrySet()) {
            JsonElement val = e.getValue();
            if (val.isJsonObject()) {
                JsonObject obj = val.getAsJsonObject();
                if (!obj.entrySet().isEmpty()
                        && (obj.entrySet().iterator().next().getValue().isJsonObject()
                            || obj.entrySet().iterator().next().getValue().isJsonArray())) {
                    props.add(e.getKey());
                    buckets.put(e.getKey(), obj);
                }
            }
        }
        java.util.Collections.sort(props);
        // Permutation for this state — earlier (alphabetical) buckets keep
        // their set fields, later ones fill the gaps. `simpleKeys` tracks
        // which submodel names arrived through primitive "submodel"
        // declarations — explicit object-form entries override them.
        Set<String> simpleKeys = new java.util.HashSet<>();
        JsonObject perm = new JsonObject();
        for (String prop : props) {
            @SuppressWarnings({"rawtypes", "unchecked"})
            net.minecraft.block.properties.IProperty p = block.getBlockState().getProperty(prop);
            if (p == null) {
                continue;
            }
            String value = p.getName(state.getValue(p));
            JsonElement matched = buckets.get(prop).get(value);
            if (matched == null) {
                continue;
            }
            // A weighted variant list per property value can't merge
            // field-wise with the other buckets — leave it to quads.
            if (!matched.isJsonObject()) {
                return null;
            }
            JsonObject mo = matched.getAsJsonObject();
            if (!FORGE_VARIANT_KEYS.containsAll(mo.keySet())) {
                return null;
            }
            mergeVariant(perm, mo, prop, simpleKeys);
        }
        // Fully-specified key for this state overrides the permutation,
        // inheriting its values; `defaults` fills last.
        String key = variantKey(state, block);
        JsonElement spec = key == null ? null : variants.get(key);
        if (spec != null && spec.isJsonObject()
                && !spec.getAsJsonObject().entrySet().isEmpty()
                && (spec.getAsJsonObject().entrySet().iterator().next().getValue().isJsonObject()
                    || spec.getAsJsonObject().entrySet().iterator().next().getValue().isJsonArray())) {
            // A condensed bucket whose name collides with the state's key —
            // it's a property map, not a fully-specified variant.
            spec = null;
        }
        List<JsonObject> candidates = new ArrayList<>();
        if (spec == null) {
            JsonObject merged = new JsonObject();
            fillGaps(merged, perm);
            if (defaults != null) {
                mergeVariant(merged, defaults, key, simpleKeys);
            }
            if (!merged.entrySet().isEmpty()) {
                candidates.add(merged);
            }
        } else if (spec.isJsonArray()) {
            for (JsonElement element : spec.getAsJsonArray()) {
                if (!element.isJsonObject()) {
                    return null;
                }
                // Spec fields win; the permutation fills gaps, defaults last.
                JsonObject merged = new JsonObject();
                mergeVariant(merged, element.getAsJsonObject(), key, simpleKeys);
                mergeVariant(merged, perm, key, simpleKeys);
                if (defaults != null) {
                    mergeVariant(merged, defaults, key, simpleKeys);
                }
                candidates.add(merged);
            }
        } else if (spec.isJsonObject()) {
            JsonObject merged = new JsonObject();
            mergeVariant(merged, spec.getAsJsonObject(), key, simpleKeys);
            mergeVariant(merged, perm, key, simpleKeys);
            if (defaults != null) {
                mergeVariant(merged, defaults, key, simpleKeys);
            }
            candidates.add(merged);
        } else {
            return null;
        }
        if (candidates.isEmpty() || candidates.size() > MAX_PARTS) {
            return null;
        }
        // Weighted pick mirrors vanilla: first entry whose weight is positive.
        // Each candidate expands to a part list (base model + submodels).
        List<Part> picked = null;
        boolean multiPerm = false, hasSubmodels = false;
        for (JsonObject candidate : candidates) {
            if (!FORGE_VARIANT_KEYS.containsAll(candidate.keySet())) {
                return null;
            }
            Candidate expanded = forgeCandidateParts(candidate);
            if (expanded == null) {
                return null;
            }
            int weight = intField(candidate, "weight", 1);
            if (picked == null && weight > 0) {
                picked = expanded.parts;
                multiPerm = expanded.multiPerm;
                hasSubmodels = expanded.hasSubmodels;
            }
        }
        if (picked == null || picked.isEmpty()) {
            return null;
        }
        if (candidates.size() > 1 || multiPerm) {
            if (!isJsonModel(top, WeightedBakedModel.class, state, expectedFaces(picked))) {
                return null;
            }
        } else if (hasSubmodels) {
            // MultiModel.Baked is private+final — exact-name match only.
            if (!top.getClass().getName().equals("net.minecraftforge.client.model.MultiModel$Baked")) {
                return null;
            }
        } else if (!isJsonModel(top, SimpleBakedModel.class, state, expectedFaces(picked))) {
            return null;
        }
        return picked;
    }

    /** A candidate's baked part list plus the class-gate facts its file
     * structure implies ({@code multiPerm} -> WeightedBakedModel,
     * {@code hasSubmodels} -> MultiModel.Baked). */
    private record Candidate(List<Part> parts, boolean multiPerm, boolean hasSubmodels) {}

    /**
     * One merged candidate -> base part + submodel parts. Forge V1: a
     * primitive {@code "submodel"} turns the whole variant into a named
     * submodel (handled at merge time), object form maps names to variant
     * lists — every non-null named entry bakes, using each list's first
     * variant (permutations share the base weight so the first wins); a
     * {@code null} entry removes the inherited submodel. Submodels inherit
     * unset x/y/uvlock and fill texture-map gaps from the base variant.
     */
    private static Candidate forgeCandidateParts(JsonObject v) {
        List<Part> parts = new ArrayList<>();
        boolean multiPerm = false, hasSubmodels = false;
        JsonElement modelEl = v.get("model");
        if (modelEl != null && modelEl.isJsonNull()) {
            // "model": null explicitly removes the base model — submodels only.
        } else if (modelEl != null) {
            Part base = variant(v, FORGE_VARIANT_KEYS, true);
            if (base == null) {
                return null;
            }
            parts.add(base);
        }
        JsonElement sm = v.get("submodel");
        if (sm != null) {
            if (!sm.isJsonObject()) {
                return null;
            }
            java.util.Map<String, byte[]> baseTex = textureMap(v.get("textures"));
            List<String> names = new ArrayList<>(sm.getAsJsonObject().keySet());
            java.util.Collections.sort(names);
            for (String name : names) {
                JsonElement entry = sm.getAsJsonObject().get(name);
                if (entry == null || entry.isJsonNull()) {
                    continue;
                }
                JsonArray list = entry.isJsonArray() ? entry.getAsJsonArray() : null;
                if (list != null && list.isEmpty()) {
                    return null;
                }
                if (list != null && list.size() > 1) {
                    multiPerm = true;
                }
                JsonElement first = list != null ? list.get(0) : entry;
                if (first == null || !first.isJsonObject()) {
                    return null;
                }
                JsonObject sv = first.getAsJsonObject();
                if (sv.has("submodel") || !SUBMODEL_KEYS.containsAll(sv.keySet()) || !sv.has("model")) {
                    return null;
                }
                JsonObject eff = sv.deepCopy();
                for (String field : new String[]{"x", "y", "uvlock", "smooth_lighting", "gui3d"}) {
                    if (!eff.has(field) && v.has(field)) {
                        eff.add(field, v.get(field));
                    }
                }
                Part sub = variant(eff, SUBMODEL_KEYS, true);
                if (sub == null) {
                    return null;
                }
                // Base textures fill the submodel's map gaps; its own win.
                java.util.Map<String, byte[]> tex = new java.util.LinkedHashMap<>(baseTex);
                tex.putAll(sub.tex);
                parts.add(new Part(sub.path, sub.x, sub.y, sub.uvlock, sub.weight, tex));
                hasSubmodels = true;
            }
        }
        if (parts.isEmpty() || parts.size() > MAX_PARTS) {
            return null;
        }
        return new Candidate(List.copyOf(parts), multiPerm, hasSubmodels);
    }

    /** Extracts a {@code "textures"} object as key→UTF-8, empty when absent. */
    private static java.util.Map<String, byte[]> textureMap(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return java.util.Map.of();
        }
        java.util.Map<String, byte[]> out = new java.util.LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> e : el.getAsJsonObject().entrySet()) {
            if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isString()) {
                return java.util.Map.of();
            }
            out.put(e.getKey(), e.getValue().getAsString().getBytes(StandardCharsets.UTF_8));
        }
        return out;
    }

    /**
     * Merges {@code src}'s fields into {@code dst} (fill-gaps like {@code
     * Variant.sync}), with one special case: a primitive {@code "submodel"}
     * converts the whole variant into a named submodel under {@code ctxKey}
     * — the property bucket's name for condensed entries, the full state key
     * for spec'd ones. {@code simpleKeys} tracks which submodel names came
     * from primitive declarations so explicit object-form entries can
     * override them (Forge's simpleSubmodels bookkeeping).
     */
    private static void mergeVariant(JsonObject dst, JsonObject src, String ctxKey, Set<String> simpleKeys) {
        JsonElement sm = src.get("submodel");
        if (sm != null && sm.isJsonPrimitive()) {
            if (!sm.getAsJsonPrimitive().isString()) {
                return;
            }
            JsonObject sub = src.deepCopy();
            sub.remove("submodel");
            sub.addProperty("model", sm.getAsString());
            addSubmodel(dst, ctxKey, sub, simpleKeys, true);
            return;
        }
        if (sm != null && sm.isJsonObject()) {
            JsonObject copy = src.deepCopy();
            copy.remove("submodel");
            fillGaps(dst, copy);
            for (Map.Entry<String, JsonElement> e : sm.getAsJsonObject().entrySet()) {
                addSubmodel(dst, e.getKey(), e.getValue(), simpleKeys, false);
            }
            return;
        }
        fillGaps(dst, src);
    }

    private static void addSubmodel(JsonObject dst, String name, JsonElement entry,
            Set<String> simpleKeys, boolean simple) {
        if (!dst.has("submodel") || !dst.get("submodel").isJsonObject()) {
            dst.add("submodel", new JsonObject());
        }
        JsonObject map = dst.getAsJsonObject("submodel");
        if (map.has(name) && !(simpleKeys.contains(name) && !simple)) {
            return;
        }
        map.add(name, entry);
        if (simple) {
            simpleKeys.add(name);
        } else {
            simpleKeys.remove(name);
        }
    }

    /**
     * The variant key this state maps to, from the same state mapper
     * {@code getModelForState} uses — {@code normal}, {@code facing=north,...}, ...
     * Null when the mapper can't map the (actual) state.
     */
    private static String variantKey(IBlockState state, Block block) {
        try {
            Map<IBlockState, ModelResourceLocation> map = Minecraft.getMinecraft()
                    .getBlockRendererDispatcher().getBlockModelShapes()
                    .getBlockStateMapper().getVariants(block);
            ModelResourceLocation mrl = map == null ? null : map.get(state);
            return mrl == null ? null : mrl.getVariant();
        } catch (RuntimeException e) {
            return null;
        }
    }

    /**
     * Vanilla's {@code VariantList} semantics: an object is one variant; an array is
     * weighted — and with the seed the quad path passes ({@code 0L}), the pick is
     * {@code getRandomItem(list, 0)}: the FIRST entry whose weight is positive.
     */
    private static List<Part> variantParts(JsonElement variants, Set<String> keys) {
        return variantParts(variants, keys, false);
    }

    private static List<Part> variantParts(JsonElement variants, Set<String> keys, boolean forge) {
        if (variants == null) {
            return null;
        }
        if (!variants.isJsonArray()) {
            Part part = variant(variants, keys, forge);
            return part == null ? null : List.of(part);
        }
        JsonArray list = variants.getAsJsonArray();
        if (list.size() > MAX_PARTS) {
            return null;
        }
        if (list.isEmpty()) {
            return List.of();
        }
        Part picked = null;
        for (JsonElement element : list) {
            Part part = variant(element, keys, forge);
            if (part == null) {
                return null;
            }
            if (picked == null && part.weight > 0) {
                picked = part;
            }
        }
        return picked == null ? null : List.of(picked);
    }

    /** One variant object → its part, or null when malformed or unbakeable.
     * {@code forge} selects V1 path semantics: model refs resolve through
     * {@code getBlockLocation}, which prefixes {@code block/}. */
    private static Part variant(JsonElement element, Set<String> keys) {
        return variant(element, keys, false);
    }

    private static Part variant(JsonElement element, Set<String> keys, boolean forge) {
        if (element == null || !element.isJsonObject()) {
            return null;
        }
        JsonObject v = element.getAsJsonObject();
        if (!keys.containsAll(v.keySet())) {
            return null;
        }
        JsonElement model = v.get("model");
        if (model == null || !model.isJsonPrimitive() || !model.getAsJsonPrimitive().isString()) {
            return null;
        }
        int x = intField(v, "x", 0), y = intField(v, "y", 0);
        if (x % 90 != 0 || y % 90 != 0 || x < 0 || x >= 360 || y < 0 || y >= 360) {
            return null;
        }
        int uvlock = v.has("uvlock") && v.get("uvlock").getAsBoolean() ? 1 : 0;
        int weight = intField(v, "weight", 1);
        // Forge V1's variant `textures` — a `{key: ref}` overlay on the model
        // chain's texture map (`IModel.retexture`). Values stay raw (`#refs`
        // included); Rust resolves them overlay-first, then the chain.
        java.util.Map<String, byte[]> tex = java.util.Map.of();
        JsonElement texEl = v.get("textures");
        if (texEl != null) {
            if (!texEl.isJsonObject() || texEl.getAsJsonObject().size() > MAX_PART_TEXTURES) {
                return null;
            }
            tex = new java.util.LinkedHashMap<>();
            for (Map.Entry<String, JsonElement> e : texEl.getAsJsonObject().entrySet()) {
                if (!e.getValue().isJsonPrimitive() || !e.getValue().getAsJsonPrimitive().isString()) {
                    return null;
                }
                String val = e.getValue().getAsString();
                if (e.getKey().getBytes(StandardCharsets.UTF_8).length > 256
                        || val.getBytes(StandardCharsets.UTF_8).length > 256) {
                    return null;
                }
                tex.put(e.getKey(), val.getBytes(StandardCharsets.UTF_8));
            }
        }
        net.minecraft.util.ResourceLocation loc;
        try {
            loc = new net.minecraft.util.ResourceLocation(model.getAsString());
        } catch (RuntimeException e) {
            return null;
        }
        // Forge V1's getBlockLocation prefixes `block/` to model paths.
        String path = ItemModels.walkChain(loc.getNamespace(),
                forge ? "block/" + loc.getPath() : loc.getPath());
        if (!ItemModels.validModelPath(path)) {
            return null;
        }
        return new Part(path.getBytes(StandardCharsets.UTF_8), x, y, uvlock, weight, tex);
    }

    private static int intField(JsonObject v, String key, int fallback) {
        try {
            return v.has(key) ? v.get(key).getAsInt() : fallback;
        } catch (RuntimeException e) {
            return fallback;
        }
    }

    /**
     * Every matching selector contributes its variant — mirrors
     * {@code MultipartBakedModel}: its predicates AND the entries' weighted pick.
     */
    private static List<Part> multipartParts(IBlockState state, JsonElement multipart) {
        if (!multipart.isJsonArray()) {
            return null;
        }
        JsonArray selectors = multipart.getAsJsonArray();
        List<Part> parts = new ArrayList<>(selectors.size());
        for (JsonElement selector : selectors) {
            if (!selector.isJsonObject()) {
                return null;
            }
            JsonObject obj = selector.getAsJsonObject();
            JsonElement when = obj.get("when");
            if (when != null) {
                // Vanilla's Selector.Deserializer throws on a non-object or
                // EMPTY `when` — the whole blockstate fails to load, so the
                // file can't be JSON-derived at all.
                if (!when.isJsonObject() || when.getAsJsonObject().entrySet().isEmpty()) {
                    return null;
                }
                if (!whenMatches(state, when.getAsJsonObject())) {
                    continue;
                }
            }
            JsonElement applyEl = obj.get("apply");
            if (applyEl == null) {
                return null;
            }
            // `apply: []` is a legal empty VariantList — contributes nothing.
            List<Part> apply = variantParts(applyEl, VARIANT_KEYS);
            if (apply == null) {
                return null;
            }
            parts.addAll(apply);
            if (parts.size() > MAX_PARTS) {
                return null;
            }
        }
        return parts;
    }

    /**
     * {@code Selector.Deserializer.getOrAndCondition}: a lone {@code OR}/{@code AND}
     * key is a combinator (only when it's the sole entry); every other entry is a
     * {@code property: value} predicate, AND'ed together.
     */
    private static boolean whenMatches(IBlockState state, JsonObject when) {
        Set<Map.Entry<String, JsonElement>> entries = when.entrySet();
        if (entries.isEmpty()) {
            return false;
        }
        if (entries.size() == 1) {
            Map.Entry<String, JsonElement> only = entries.iterator().next();
            if (only.getKey().equals("OR") || only.getKey().equals("AND")) {
                // `getJsonArray`/sub-object failures throw at parse — the file
                // fails to load, so poison rather than evaluate false.
                if (!only.getValue().isJsonArray()) {
                    throw new IllegalArgumentException("OR/AND must be an array");
                }
                boolean or = only.getKey().equals("OR");
                for (JsonElement sub : only.getValue().getAsJsonArray()) {
                    if (!sub.isJsonObject()) {
                        throw new IllegalArgumentException("OR/AND element not an object");
                    }
                    boolean match = whenMatches(state, sub.getAsJsonObject());
                    if (or ? match : !match) {
                        return or;
                    }
                }
                return !or;
            }
        }
        for (Map.Entry<String, JsonElement> entry : entries) {
            if (!valueMatches(state, entry.getKey(), entry.getValue())) {
                return false;
            }
        }
        return true;
    }

    /**
     * {@code ConditionPropertyValue}: the spec is {@code |}-separated alternatives
     * each resolved by {@code property.parseValue}; a leading {@code !} negates the
     * whole disjunction.
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    private static boolean valueMatches(IBlockState state, String key, JsonElement spec) {
        net.minecraft.block.properties.IProperty prop =
                state.getBlock().getBlockState().getProperty(key);
        if (prop == null) {
            // ConditionPropertyValue throws on unknown properties — the file
            // fails to load rather than evaluating false.
            throw new IllegalArgumentException("unknown property " + key);
        }
        String value = spec.getAsString();
        boolean negate = !value.isEmpty() && value.charAt(0) == '!';
        if (negate) {
            value = value.substring(1);
        }
        Comparable<?> actual = state.getValue(prop);
        boolean any = false;
        for (String alt : value.split("\\|", -1)) {
            com.google.common.base.Optional<?> parsed = prop.parseValue(alt);
            if (!parsed.isPresent()) {
                // makePredicate throws on unparseable alternatives at parse.
                throw new IllegalArgumentException("unparseable " + key + "=" + alt);
            }
            if (parsed.get().equals(actual)) {
                any = true;
            }
        }
        return any != negate;
    }

    /**
     * A quad record: header ({@code side+1 | face+1 << 8 | flags << 16}) then four
     * vertices of {@code {x, y, z, u, v, rgba}} raw ints — block-local positions and
     * atlas-space UVs exactly as the baked model produced them.
     */
    private static int[] encodeQuad(BakedQuad quad, EnumFacing side, net.minecraft.util.BlockRenderLayer layer) {
        VertexFormat format = quad.getFormat();
        int pos = -1, color = -1, uv = -1, offset = 0;
        for (VertexFormatElement element : format.getElements()) {
            switch (element.getUsage()) {
                case POSITION -> pos = offset;
                case COLOR -> color = offset;
                case UV -> {
                    if (element.getIndex() == 0) {
                        uv = offset;
                    }
                }
                default -> { }
            }
            offset += element.getSize();
        }
        // Offsets are bytes; the int-array reads below need 4-byte alignment.
        if (pos < 0 || uv < 0 || (pos | uv | Math.max(0, color)) % 4 != 0) {
            return null;
        }
        int stride = format.getSize() / 4;
        int[] data = quad.getVertexData();
        if (data.length < 4 * stride) {
            return null;
        }
        EnumFacing face = quad.getFace();
        int qf = (quad.shouldApplyDiffuseLighting() ? Q_SHADE : 0)
                | (quad.getTintIndex() >= 0 ? Q_TINTED | (Math.min(quad.getTintIndex(), 15) << 3) : 0)
                | (spriteOpaque(quad, data, uv / 4, stride) ? Q_OPAQUE : 0);
        int[] rec = new int[25];
        rec[0] = (side == null ? 0 : side.ordinal() + 1)
                | ((face == null ? 0 : face.ordinal() + 1) << 8)
                | (qf << 16)
                // Byte 3: the render layer this quad was baked under, ordinal+1
                // (0 = inherit the state's declared layer — never written since
                // every quad comes from a known canRenderInLayer pass).
                | ((layer.ordinal() + 1) << 24);
        pos /= 4;
        uv /= 4;
        color = color < 0 ? -1 : color / 4;
        for (int v = 0; v < 4; v++) {
            int b = v * stride, o = 1 + v * 6;
            rec[o] = data[b + pos];
            rec[o + 1] = data[b + pos + 1];
            rec[o + 2] = data[b + pos + 2];
            rec[o + 3] = data[b + uv];
            rec[o + 4] = data[b + uv + 1];
            rec[o + 5] = color < 0 ? -1 : data[b + color];
        }
        return rec;
    }

    /**
     * Whether every sprite texel a quad's UVs cover is fully opaque — the occlusion
     * certificate Rust can't compute once the CPU copy of the atlas is gone. {@code uv}
     * is the int offset of texture coordinate 0 inside a vertex.
     */
    private static boolean spriteOpaque(BakedQuad quad, int[] data, int uv, int stride) {
        TextureAtlasSprite sprite;
        int[] pixels;
        try {
            sprite = quad.getSprite();
            int[][] frames = sprite == null ? null : sprite.getFrameTextureData(0);
            pixels = frames == null || frames.length == 0 ? null : frames[0];
        } catch (RuntimeException e) {
            return false;
        }
        int w = sprite.getIconWidth(), h = sprite.getIconHeight();
        if (pixels == null || w <= 0 || h <= 0 || pixels.length < w * h) {
            return false;
        }
        float du = sprite.getMaxU() - sprite.getMinU();
        float dv = sprite.getMaxV() - sprite.getMinV();
        if (du <= 0f || dv <= 0f) {
            return false;
        }
        float x0 = Float.MAX_VALUE, y0 = x0, x1 = -x0, y1 = -x0;
        for (int v = 0; v < 4; v++) {
            int b = v * stride;
            float su = (Float.intBitsToFloat(data[b + uv]) - sprite.getMinU()) / du * w;
            float sv = (Float.intBitsToFloat(data[b + uv + 1]) - sprite.getMinV()) / dv * h;
            x0 = Math.min(x0, su);
            x1 = Math.max(x1, su);
            y0 = Math.min(y0, sv);
            y1 = Math.max(y1, sv);
        }
        int xa = Math.max(0, (int) Math.floor(x0)), xb = Math.min(w - 1, (int) Math.floor(x1));
        int ya = Math.max(0, (int) Math.floor(y0)), yb = Math.min(h - 1, (int) Math.floor(y1));
        for (int y = ya; y <= yb; y++) {
            for (int x = xa; x <= xb; x++) {
                if ((pixels[y * w + x] >>> 24) != 0xFF) {
                    return false;
                }
            }
        }
        return true;
    }

    /** Atlas-space rect of a fluid sprite for the dynamic liquid path. */
    private static void spriteRect(FeedBuffer feed, String name) {
        float u0 = 0, v0 = 0, u1 = 0, v1 = 0;
        try {
            TextureAtlasSprite sprite = Minecraft.getMinecraft().getTextureMapBlocks().getAtlasSprite(name);
            u0 = sprite.getMinU();
            v0 = sprite.getMinV();
            u1 = sprite.getMaxU();
            v1 = sprite.getMaxV();
        } catch (RuntimeException ignored) {
        }
        feed.putInt(Float.floatToRawIntBits(u0))
                .putInt(Float.floatToRawIntBits(v0))
                .putInt(Float.floatToRawIntBits(u1))
                .putInt(Float.floatToRawIntBits(v1));
    }

    /** Whether the state's tint is evaluated per block by Java ({@link TintProbe#CUSTOM}
     * on at least one tint index). */
    boolean customTint(IBlockState state) {
        return customTintIndex.getInt(state) != 0;
    }

    /** Bitmask of the state's custom tint indexes — per-cell evaluation emits one
     * colour per set bit, keyed {@code cell | index << 12} on the wire. */
    int customTintIndex(IBlockState state) {
        return customTintIndex.getInt(state);
    }

    /** Whether the state's quads are baked per block by Java ({@link #QUADS_CUSTOM}). */
    boolean customQuads(IBlockState state) {
        return customQuads.contains(state);
    }

    /**
     * One block's real quads: {@code getExtendedState} resolves the tile-bearing
     * properties (the same thing Forge's {@code renderBlock} does), then the
     * model bakes against them — the per-position answer shared state defs
     * can't express. Null when the model can't be resolved at this position;
     * the caller then leaves the cell on its shared def.
     */
    List<int[]> cellQuads(IBlockState state, IBlockAccess world, BlockPos pos) {
        IBlockState extended;
        IBakedModel model;
        try {
            extended = state.getBlock().getExtendedState(state, world, pos);
            model = modelFor(state);
        } catch (RuntimeException e) {
            return null;
        }
        if (!(extended instanceof IExtendedBlockState) || model == null) {
            return null;
        }
        List<int[]> quads = bakeQuads(model, extended);
        // A per-cell bake already knows its position: each quad's real colour for
        // its own tint index folds into the vertex colours now, so cell quads ship
        // untinted — correct for every index without tint records.
        for (int[] rec : quads) {
            int qf = rec[0] >>> 16;
            if ((qf & Q_TINTED) == 0) {
                continue;
            }
            try {
                int rgb = Minecraft.getMinecraft().getBlockColors()
                        .colorMultiplier(extended, world, pos, (qf >>> 3) & 15);
                if (rgb != NO_TINT) {
                    for (int v = 0; v < 4; v++) {
                        rec[v * 6 + 6] = mulColor(rec[v * 6 + 6], rgb);
                    }
                }
            } catch (RuntimeException ignored) {
            }
            rec[0] &= ~((Q_TINTED | 0x78) << 16);
        }
        return quads.isEmpty() ? null : quads;
    }

    private static int tintFlags(int kind) {
        return switch (kind) {
            case TintProbe.GRASS -> TINT_GRASS;
            case TintProbe.FOLIAGE -> TINT_FOLIAGE;
            case TintProbe.WATER -> TINT_WATER;
            case TintProbe.CUSTOM -> TINT_CUSTOM;
            default -> 0;
        };
    }

    private static int flags(IBlockState state, IBlockAccess world) {
        EnumBlockRenderType type = state.getRenderType();
        int flags = 0;
        if (type == EnumBlockRenderType.INVISIBLE
                || (type == EnumBlockRenderType.ENTITYBLOCK_ANIMATED
                    && !state.getBlock().hasTileEntity(state))) {
            // ENTITYBLOCK_ANIMATED without a tile entity (piston extensions, ...) draws
            // nothing in vanilla either; INVISIBLE keeps it out of the fallback cube too.
            flags |= INVISIBLE;
        }
        if (type == EnumBlockRenderType.LIQUID || state.getMaterial().isLiquid()) {
            flags |= LIQUID;
        }
        if (state.isOpaqueCube()) {
            flags |= OPAQUE;
        }
        if (state.isFullCube()) {
            flags |= FULL_CUBE;
        }
        // Evaluated at the origin: position doesn't change whether a block collides at all.
        if (state.getCollisionBoundingBox(world, BlockPos.ORIGIN) != null) {
            flags |= COLLIDES;
        }
        if (state.getBlock() instanceof BlockBreakable) {
            flags |= SELF_CULL;
        }
        if (state.isBlockNormalCube()) {
            flags |= NORMAL_CUBE;
        }
        if (state.getLightOpacity() < 15) {
            flags |= LIGHT_PASSES;
        }
        flags |= Math.min(15, Math.max(0, state.getLightValue())) << LIGHT_SHIFT;
        if (state.getBlock() instanceof BlockLiquid) {
            flags |= state.getValue(BlockLiquid.LEVEL) << LEVEL_SHIFT;
        }
        if (state.getMaterial().blocksMovement()) {
            flags |= BLOCKS_MOVEMENT;
        }
        if (state.getMaterial().isSolid()) {
            flags |= MATERIAL_SOLID;
        }
        if (state.getBlock().hasTileEntity(state)) {
            flags |= TILE_ENTITY;
        }
        try {
            if (state.getBlockFaceShape(world, BlockPos.ORIGIN, EnumFacing.NORTH) == BlockFaceShape.SOLID) {
                flags |= FACE_SOLID;
            }
        } catch (RuntimeException ignored) {
            // shape depends on a world the state isn't in; treat as not solid
        }
        switch (state.getBlock().getOffsetType()) {
            case XZ -> flags |= OFFSET_XZ;
            case XYZ -> flags |= OFFSET_XYZ;
            default -> { }
        }
        return flags | state.getBlock().getRenderLayer().ordinal() << LAYER_SHIFT;
    }

    private static int mapColor(IBlockState state, IBlockAccess world) {
        MapColor color = state.getMapColor(world, BlockPos.ORIGIN);
        return color == MapColor.AIR ? 0 : color.colorValue & 0xFFFFFF;
    }

    /** {@code BlockColors} without a world gives the default (biome-independent) tint, if any. */
    /** The colour handler's world-less answer for one tint index, or {@link #NO_TINT}. */
    private static int tint(IBlockState state, int index) {
        try {
            int tint = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, null, null, index);
            return tint == NO_TINT ? NO_TINT : tint & 0xFFFFFF;
        } catch (RuntimeException e) {
            // Mod colour handlers may assume a world.
            return NO_TINT;
        }
    }

    /** Bitmask of the tint indexes the encoded quads carry (bits 3..6 of the flag byte). */
    private static int usedTintIndexes(List<int[]> quads) {
        int used = 0;
        for (int[] rec : quads) {
            int qf = rec[0] >>> 16;
            if ((qf & Q_TINTED) != 0) {
                used |= 1 << ((qf >>> 3) & 15);
            }
        }
        return used;
    }

    /**
     * Resolves each encoded quad's tint outcome: {@link TintProbe#NONE} folds the
     * fixed colour into the vertex colours and ships the quad untinted; biome and
     * custom kinds keep the {@link #Q_TINTED} flag and the index bits so Rust can
     * pick the right answer per quad.
     */
    private static void applyTintKinds(List<int[]> quads, long tintKinds, int[] foldRgb) {
        for (int[] rec : quads) {
            int qf = rec[0] >>> 16;
            if ((qf & Q_TINTED) == 0) {
                continue;
            }
            int k = (qf >>> 3) & 15;
            int kind = (int) (tintKinds >>> (k * 4)) & 15;
            if (kind != TintProbe.NONE) {
                continue;
            }
            if (foldRgb[k] != NO_TINT) {
                for (int v = 0; v < 4; v++) {
                    rec[v * 6 + 6] = mulColor(rec[v * 6 + 6], foldRgb[k]);
                }
            }
            rec[0] &= ~((Q_TINTED | 0x78) << 16);
        }
    }

    /** Multiplies a packed 0xAABBGGRR vertex colour by an 0xRRGGBB tint, keeping alpha. */
    private static int mulColor(int abgr, int rgb) {
        int r = (abgr & 0xFF) * (rgb >> 16 & 0xFF) / 255;
        int g = (abgr >> 8 & 0xFF) * (rgb >> 8 & 0xFF) / 255;
        int b = (abgr >> 16 & 0xFF) * (rgb & 0xFF) / 255;
        return abgr & 0xFF000000 | b << 16 | g << 8 | r;
    }

    /**
     * {@code fluid:<still texture>} for liquids, which Rust renders dynamically per
     * position; empty otherwise — the quad list carries all static geometry, and
     * tile-rendered blocks (chests, engines, signs) draw nothing through the mesh.
     */
    private String modelLocation(IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof IFluidBlock fluidBlock && fluidBlock.getFluid() != null) {
            return "fluid:" + fluidBlock.getFluid().getStill();
        }
        if (block instanceof BlockLiquid) {
            return state.getMaterial() == Material.LAVA ? "fluid:minecraft:blocks/lava_still" : "fluid:minecraft:blocks/water_still";
        }
        return "";
    }

}
