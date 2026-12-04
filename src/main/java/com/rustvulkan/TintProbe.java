/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.IBlockAccess;
import net.minecraft.world.biome.BiomeColorHelper;
import net.minecraftforge.event.terraingen.BiomeEvent;
import net.minecraftforge.fml.common.eventhandler.EventPriority;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;

/**
 * Finds out which biome colour a block's colour handler follows, once per state, using only the
 * real world and Forge's public events. Rust then blends that colour from its own per-column
 * biome data, so tinting costs Java nothing per block.
 *
 * <p>The real handler is called once at a real position (the same call the vanilla renderer
 * makes), and the answer is read in this order:
 * <ol>
 *   <li>Forge's {@code BiomeEvent.GetGrassColor/GetFoliageColor/GetWaterColor}: biomes fire them
 *       whenever their colour is computed, so whichever fired during the call names the colour.
 *       Only observed; the colour is never changed.</li>
 *   <li>Value match, for biomes that skip the events: the handler's result compared with
 *       {@code BiomeColorHelper}'s grass/foliage/water colour at the same position.</li>
 *   <li>Otherwise: a colour that is the same as the handler's world-less answer is a fixed tint;
 *       one that differs depends on position in a way we can't model, so it is
 *       {@link #CUSTOM}: Java evaluates the real handler for each such block (only those).</li>
 * </ol>
 */
final class TintProbe {

    static final int NONE = 0;
    static final int GRASS = 1;
    static final int FOLIAGE = 2;
    static final int WATER = 3;
    static final int CUSTOM = 4;

    private static final int NO_COLOR = -1;
    private static final TintProbe LISTENER = new TintProbe();

    private boolean listening;
    private boolean grass;
    private boolean foliage;
    private boolean water;

    private TintProbe() { }

    /** The event listener; registered once on the Forge bus. */
    static Object listener() {
        return LISTENER;
    }

    /**
     * Which biome colour {@code state}'s tint {@code index} follows at {@code pos} in the real
     * world. {@code fixedTint} is the handler's world-less answer for that index
     * ({@code -1} if none).
     */
    static int classify(IBlockState state, IBlockAccess world, BlockPos pos, int fixedTint, int index) {
        TintProbe p = LISTENER;
        int color;
        p.grass = p.foliage = p.water = false;
        p.listening = true;
        try {
            color = Minecraft.getMinecraft().getBlockColors().colorMultiplier(state, world, pos, index);
        } catch (RuntimeException e) {
            return NONE;
        } finally {
            p.listening = false;
        }
        if (color == NO_COLOR) {
            return NONE;
        }
        // 1. Events (a handler reading several colours is rare; grass wins, then foliage, then water).
        if (p.grass) {
            return GRASS;
        }
        if (p.foliage) {
            return FOLIAGE;
        }
        if (p.water) {
            return WATER;
        }
        // 2. Value match for biomes that compute colours without firing the events.
        int rgb = color & 0xFFFFFF;
        try {
            if (rgb == (BiomeColorHelper.getGrassColorAtPos(world, pos) & 0xFFFFFF)) {
                return GRASS;
            }
            if (rgb == (BiomeColorHelper.getFoliageColorAtPos(world, pos) & 0xFFFFFF)) {
                return FOLIAGE;
            }
            if (rgb == (BiomeColorHelper.getWaterColorAtPos(world, pos) & 0xFFFFFF)) {
                return WATER;
            }
        } catch (RuntimeException ignored) {
            // fall through to the fixed/custom decision
        }
        // 3. Fixed (same as without a world) or position-dependent in its own way.
        return fixedTint != NO_COLOR && rgb == (fixedTint & 0xFFFFFF) ? NONE : CUSTOM;
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onGrass(BiomeEvent.GetGrassColor event) {
        if (listening) {
            grass = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onFoliage(BiomeEvent.GetFoliageColor event) {
        if (listening) {
            foliage = true;
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST, receiveCanceled = true)
    public void onWater(BiomeEvent.GetWaterColor event) {
        if (listening) {
            water = true;
        }
    }

}
