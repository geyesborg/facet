package com.rustvulkan.mixin;

import com.rustvulkan.NativeLeash;

import net.minecraft.client.renderer.entity.RenderLiving;
import net.minecraft.entity.EntityLiving;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** {@code renderLeash} is a fixed catenary between two resolved attach points
 * — Java emits the endpoints (tag 62) and Rust tessellates the ribbons. */
@Mixin(RenderLiving.class)
public abstract class RenderLivingMixin {
    @Inject(method = "renderLeash", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$leash(EntityLiving entity, double x, double y, double z,
            float entityYaw, float partialTicks, CallbackInfo ci) {
        if (NativeLeash.emit(entity, partialTicks)) {
            ci.cancel();
        }
    }
}
