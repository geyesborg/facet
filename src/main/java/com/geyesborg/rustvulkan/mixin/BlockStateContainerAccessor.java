/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import net.minecraft.util.BitArray;
import net.minecraft.world.chunk.BlockStateContainer;
import net.minecraft.world.chunk.IBlockStatePalette;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Raw section storage, so sections ship to Rust as palette + packed longs without touching every block. */
@Mixin(BlockStateContainer.class)
public interface BlockStateContainerAccessor {

    @Accessor("storage")
    BitArray getRvStorage();

    @Accessor("palette")
    IBlockStatePalette getRvPalette();

    @Accessor("bits")
    int getRvBits();

}
