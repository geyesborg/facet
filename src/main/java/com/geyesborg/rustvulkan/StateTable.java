/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.BlockBreakable;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.BlockFaceShape;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.util.EnumBlockRenderType;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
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
    private static final int NO_TINT = -1;
    /** {@code getActualState}: dev name and runtime (SRG) name. */
    private static final String[] ACTUAL_STATE_NAMES = {"getActualState", "func_176221_a"};

    private final Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
    private final Map<Block, Map<IBlockState, ModelResourceLocation>> models = new IdentityHashMap<>();
    private final Map<Class<?>, Boolean> actualState = new IdentityHashMap<>();
    private final Set<IBlockState> custom = Collections.newSetFromMap(new IdentityHashMap<>());
    private int next = 1;

    StateTable() {
        ids.defaultReturnValue(-1);
    }

    /**
     * Whether the block's look depends on its neighbours ({@code getActualState} overridden:
     * tall flowers, doors, fences, snowy grass, ...). Only those cells cost per-block work.
     */
    boolean hasActualState(Block block) {
        return actualState.computeIfAbsent(block.getClass(), StateTable::overridesActualState);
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

    /** Forgets every id (the Rust side forgets them on the same reset record). */
    void clear() {
        ids.clear();
        models.clear();
        actualState.clear();
        custom.clear();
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
        int tint = tint(state);
        int flags = flags(state, world) | tintFlags(TintProbe.classify(state, world, pos, tint));
        if ((flags & TINT_CUSTOM) != 0) {
            custom.add(state);
        }
        feed.begin(FeedBuffer.TAG_STATE_DEF, 24L + model.length)
                .putInt(id)
                .putInt(flags)
                .putInt(mapColor(state, world))
                .putInt(tint)
                .putString(model);
        return id;
    }

    /** Whether the state's tint is evaluated per block by Java ({@link TintProbe#CUSTOM}). */
    boolean customTint(IBlockState state) {
        return custom.contains(state);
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
        if (type == EnumBlockRenderType.INVISIBLE) {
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
    private static int tint(IBlockState state) {
        try {
            int tint = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, null, null, 0);
            return tint == NO_TINT ? NO_TINT : tint & 0xFFFFFF;
        } catch (RuntimeException e) {
            // Mod colour handlers may assume a world.
            return NO_TINT;
        }
    }

    /**
     * {@code namespace:path#variant}; {@code fluid:<still texture>} for fluids, which have no
     * model; empty for other blocks drawn by builtin renderers (chests, signs, ...).
     */
    private String modelLocation(IBlockState state) {
        Block block = state.getBlock();
        if (block instanceof IFluidBlock fluidBlock && fluidBlock.getFluid() != null) {
            return "fluid:" + fluidBlock.getFluid().getStill();
        }
        if (block instanceof BlockLiquid) {
            return state.getMaterial() == Material.LAVA ? "fluid:minecraft:blocks/lava_still" : "fluid:minecraft:blocks/water_still";
        }
        Map<IBlockState, ModelResourceLocation> variants = models.computeIfAbsent(block, b -> {
            BlockStateMapper mapper = Minecraft.getMinecraft().getBlockRendererDispatcher()
                    .getBlockModelShapes().getBlockStateMapper();
            return mapper.getVariants(b);
        });
        ModelResourceLocation location = variants.get(state);
        return location == null ? "" : location.toString();
    }

}
