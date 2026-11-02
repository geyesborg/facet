/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import net.minecraft.client.renderer.EntityRenderer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/**
 * Read-only view of vanilla's lightmap (the 16x16 sky x block colours it computes every frame,
 * gamma, night vision, flicker and dimension rules included) and its fog/clear colour, so the
 * Rust renderer lights and fogs exactly like the game.
 */
@Mixin(EntityRenderer.class)
public interface EntityRendererAccessor {

    @Accessor("lightmapColors")
    int[] getRvLightmapColors();

    @Accessor("fogColorRed")
    float getRvFogRed();

    @Accessor("fogColorGreen")
    float getRvFogGreen();

    @Accessor("fogColorBlue")
    float getRvFogBlue();

    /** The effective vertical FOV the game renders with (speed, health and in-water modifiers applied). */
    @Invoker("getFOVModifier")
    float rvGetFOVModifier(float partialTicks, boolean useFOVSetting);

}
