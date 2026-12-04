/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import net.minecraft.util.ResourceLocation;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** The renderer's shadow radius, for {@code NativeShadow}. */
@Mixin(Render.class)
public interface RenderAccessor {

    @Accessor("shadowSize")
    float rvShadowSize();

    @Invoker("getEntityTexture")
    ResourceLocation rvGetEntityTexture(Entity entity);
}
