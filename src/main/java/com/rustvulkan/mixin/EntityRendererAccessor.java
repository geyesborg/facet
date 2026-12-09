/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.EntityRenderer;
import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Read-only view of vanilla's lightmap scalars (the inputs updateLightmap consumes —
 * flicker, night vision and boss darkening — so Rust regenerates the 16x16 texture
 * itself) and its fog/clear colour, so the Rust renderer lights and fogs exactly
 * like the game.
 */
@Mixin(EntityRenderer.class)
public interface EntityRendererAccessor {

    @Accessor("lightmapColors")
    int[] rvLightmapColors();

    @Accessor("lightmapTexture")
    net.minecraft.client.renderer.texture.DynamicTexture rvLightmapTexture();


    @Accessor("torchFlickerX")
    float getRvTorchFlicker();

    @Accessor("bossColorModifier")
    float getRvBossColor();

    @Accessor("bossColorModifierPrev")
    float getRvBossColorPrev();

    @Invoker("getNightVisionBrightness")
    float rvNightVisionBrightness(EntityLivingBase entity, float partialTicks);

    @Accessor("fogColorRed")
    float getRvFogRed();

    @Accessor("fogColorGreen")
    float getRvFogGreen();

    @Accessor("fogColorBlue")
    float getRvFogBlue();

    /** The effective vertical FOV the game renders with (speed, health and in-water modifiers applied). */
    @Invoker("getFOVModifier")
    float rvGetFOVModifier(float partialTicks, boolean useFOVSetting);

    /** Drives rain/snow texture scrolling in renderRainSnow. */
    @Accessor("rendererUpdateCount")
    int getRvRendererUpdateCount();

    /** Vanilla precipitation, for the captured fallback when Rust can't draw it natively. */
    @Invoker("renderRainSnow")
    void rvRenderRainSnow(float partialTicks);

}
