/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.BlockFluidRenderer;
import net.minecraft.client.renderer.BlockRendererDispatcher;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The dispatcher's {@code fluidRenderer} has no public getter but must be the
 * sprite-initialised instance vanilla uses. */
@Mixin(BlockRendererDispatcher.class)
public interface BlockRendererDispatcherAccessor {
    @Accessor("fluidRenderer") BlockFluidRenderer rvFluidRenderer();
}
