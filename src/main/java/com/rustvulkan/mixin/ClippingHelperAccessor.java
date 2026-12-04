/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.culling.ClippingHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ClippingHelper.class)
public interface ClippingHelperAccessor {

    @Accessor("frustum")
    float[][] getRvFrustum();
}
