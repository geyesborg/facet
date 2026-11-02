/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.init.Blocks;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.WorldType;
import net.minecraft.world.biome.Biome;

/**
 * Finds out which biome colour a block's colour handler uses, once per state, without knowing
 * the handler: it runs the handler against a fake world whose only biome answers with marker
 * colours, then checks which marker came back. Rust then blends that colour from its own
 * per-column biome data, so tinting costs Java nothing per block.
 */
final class TintProbe {

    static final int NONE = 0;
    static final int GRASS = 1;
    static final int FOLIAGE = 2;
    static final int WATER = 3;

    private static final int GRASS_MARK = 0x010203;
    private static final int FOLIAGE_MARK = 0x040506;
    private static final int WATER_MARK = 0x070809;

    private static Biome probeBiome;
    private static IBlockAccess probeWorld;

    private TintProbe() { }

    /** Which biome colour {@code state}'s tint index 0 follows, or {@link #NONE}. */
    static int classify(IBlockState state) {
        try {
            int color = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world(), BlockPos.ORIGIN, 0) & 0xFFFFFF;
            return switch (color) {
                case GRASS_MARK -> GRASS;
                case FOLIAGE_MARK -> FOLIAGE;
                case WATER_MARK -> WATER;
                default -> NONE;
            };
        } catch (RuntimeException e) {
            // Handlers that need a real world (tile entities, specific blocks) don't follow a biome colour we can model.
            return NONE;
        }
    }

    private static synchronized IBlockAccess world() {
        if (probeWorld == null) {
            probeBiome = new Biome(new Biome.BiomeProperties("rustvulkan tint probe")) {
                @Override
                public int getGrassColorAtPos(BlockPos pos) {
                    return GRASS_MARK;
                }

                @Override
                public int getFoliageColorAtPos(BlockPos pos) {
                    return FOLIAGE_MARK;
                }

                @Override
                public int getWaterColorMultiplier() {
                    return WATER_MARK;
                }
            };
            probeWorld = new IBlockAccess() {
                @Override
                public TileEntity getTileEntity(BlockPos pos) {
                    return null;
                }

                @Override
                public int getCombinedLight(BlockPos pos, int lightValue) {
                    return 15 << 20 | 15 << 4;
                }

                @Override
                public IBlockState getBlockState(BlockPos pos) {
                    return Blocks.AIR.getDefaultState();
                }

                @Override
                public boolean isAirBlock(BlockPos pos) {
                    return true;
                }

                @Override
                public Biome getBiome(BlockPos pos) {
                    return probeBiome;
                }

                @Override
                public int getStrongPower(BlockPos pos, EnumFacing direction) {
                    return 0;
                }

                @Override
                public WorldType getWorldType() {
                    return WorldType.DEFAULT;
                }

                @Override
                public boolean isSideSolid(BlockPos pos, EnumFacing side, boolean def) {
                    return false;
                }
            };
        }
        return probeWorld;
    }

}
