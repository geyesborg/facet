/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.EntityRenderCache;
import com.rustvulkan.JavaModelCapture;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(RenderManager.class)
public abstract class RenderManagerMixin {

    @Inject(method = "renderEntity", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$entityEnter(Entity entity, double x, double y, double z, float yaw,
            float partialTicks, boolean hideDebugBox, CallbackInfo ci) {
        if (JavaModelCapture.enterEntity(entity, x, y, z)) {
            ci.cancel();
        }
    }

    @Inject(method = "renderEntity", at = @At("RETURN"))
    private void rustvulkan$entityExit(Entity entity, double x, double y, double z, float yaw,
            float partialTicks, boolean hideDebugBox, CallbackInfo ci) {
        JavaModelCapture.end(entity);
    }

    /** Any multipass-capable renderer gets its own scope — the extra passes run
     * outside {@code renderEntity}. Parts they draw arrive unbracketed and join
     * implicit emissions through {@code EntityModels.partOwner}. */
    @Redirect(method = "renderMultipass", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/Render;renderMultipass(Lnet/minecraft/entity/Entity;DDDFF)V"))
    @SuppressWarnings("unchecked")
    private void rustvulkan$multipass(Render<?> render, Entity entity, double x, double y, double z,
            float yaw, float partialTicks) {
        JavaModelCapture.enter(entity, x, y, z);
        ((Render<Entity>) render).renderMultipass(entity, x, y, z, yaw, partialTicks);
        JavaModelCapture.end(entity);
    }

    @Inject(method = "getEntityRenderObject", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$cachedRender(Entity entity, CallbackInfoReturnable<Render<?>> cir) {
        RenderManager self = (RenderManager) (Object) this;
        Render<?> render = EntityRenderCache.get(self.entityRenderMap, entity);
        if (render != null) {
            cir.setReturnValue(render);
        }
    }

    @Inject(method = "getEntityRenderObject", at = @At("RETURN"))
    private void rustvulkan$cacheRender(Entity entity, CallbackInfoReturnable<Render<?>> cir) {
        RenderManager self = (RenderManager) (Object) this;
        EntityRenderCache.put(self.entityRenderMap, entity, cir.getReturnValue());
    }
}
