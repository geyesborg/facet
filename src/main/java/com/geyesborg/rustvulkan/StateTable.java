/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.nio.charset.StandardCharsets;
import java.util.IdentityHashMap;
import java.util.Map;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.BlockLiquid;
import net.minecraft.block.material.MapColor;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.ModelResourceLocation;
import net.minecraft.client.renderer.block.statemap.BlockStateMapper;
import net.minecraft.util.EnumBlockRenderType;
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
    static final int LAYER_SHIFT = 8;
    private static final int NO_TINT = -1;

    private final Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
    private final Map<Block, Map<IBlockState, ModelResourceLocation>> models = new IdentityHashMap<>();
    private int next = 1;

    StateTable() {
        ids.defaultReturnValue(-1);
    }

    /** Forgets every id (the Rust side forgets them on the same reset record). */
    void clear() {
        ids.clear();
        models.clear();
        next = 1;
    }

    /** The state's id, writing its definition into {@code feed} first if it is new. */
    int id(IBlockState state, FeedBuffer feed, IBlockAccess world) {
        int id = ids.getInt(state);
        if (id >= 0) {
            return id;
        }
        id = next++;
        ids.put(state, id);
        byte[] model = modelLocation(state).getBytes(StandardCharsets.UTF_8);
        feed.begin(FeedBuffer.TAG_STATE_DEF, 24L + model.length)
                .putInt(id)
                .putInt(flags(state, world))
                .putInt(mapColor(state, world))
                .putInt(tint(state))
                .putString(model);
        return id;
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
