/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import net.minecraft.client.renderer.RenderGlobal;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Read-only view of vanilla's cloud scroll counter, so Rust's clouds sit exactly where the game's do. */
@Mixin(RenderGlobal.class)
public interface RenderGlobalAccessor {

    @Accessor("cloudTickCounter")
    int getRvCloudTickCounter();

}
