/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan.mixin;

import com.geyesborg.rustvulkan.EntityCapture;

import net.minecraft.client.renderer.RenderGlobal;
import net.minecraft.client.renderer.culling.ICamera;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Brackets the entity + tile-entity pass so the capture knows which draws belong to it. */
@Mixin(RenderGlobal.class)
public abstract class RenderGlobalMixin {

    @Inject(method = "renderEntities", at = @At("HEAD"))
    private void rustvulkan$beginEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntityCapture.beginEntityPass();
    }

    @Inject(method = "renderEntities", at = @At("RETURN"))
    private void rustvulkan$endEntities(Entity renderViewEntity, ICamera camera, float partialTicks, CallbackInfo ci) {
        EntityCapture.endEntityPass();
    }

}
