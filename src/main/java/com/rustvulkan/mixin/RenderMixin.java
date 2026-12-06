package com.rustvulkan.mixin;

import com.rustvulkan.JavaModelCapture;
import com.rustvulkan.NativeShadow;
import com.rustvulkan.ShadowCapture;

import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Render.class)
public abstract class RenderMixin {
    /** Private renderShadow: natively while Rust presents entities (NativeShadow —
     * one compact record, vanilla's placement math); otherwise scope the entity and
     * capture the generated quads (never replayed). */
    @Inject(method = "renderShadow", at = @At("HEAD"), cancellable = true)
    private void rv$shadowBegin(Entity entity, double x, double y, double z, float alpha, float partial, CallbackInfo ci) {
        if (com.rustvulkan.JavaShadows.render(entity, alpha, partial, ((RenderAccessor) this).rvShadowSize())
                || NativeShadow.render(entity, alpha, partial, ((RenderAccessor) this).rvShadowSize())) {
            ci.cancel();
            return;
        }
        ShadowCapture.begin(entity.getEntityId(), JavaModelCapture.replacing(entity));
    }

    @Inject(method = "renderShadow", at = @At("RETURN"))
    private void rv$shadowEnd(Entity entity, double x, double y, double z, float alpha, float partial, CallbackInfo ci) {
        ShadowCapture.end();
    }

    @Inject(method = "renderEntityOnFire", at = @At("HEAD"), cancellable = true)
    private void rv$fire(Entity entity, double x, double y, double z, float partial, CallbackInfo ci) {
        if (JavaModelCapture.replacing(entity)) {
            ci.cancel();
        }
    }

    /** {@code renderLivingLabel} keeps running — its distance guard, billboard
     * transform and state ops are Java's — while its glyph stream and plate
     * are collected for the semantic tag-61 records. */
    @Inject(method = "renderLivingLabel", at = @At("HEAD"))
    private void rv$labelBegin(Entity entity, String text, double x, double y, double z,
            int maxDistance, CallbackInfo ci) {
        com.rustvulkan.NameplateCapture.begin(entity, text);
    }

    @Inject(method = "renderLivingLabel", at = @At("RETURN"))
    private void rv$labelEnd(Entity entity, String text, double x, double y, double z,
            int maxDistance, CallbackInfo ci) {
        com.rustvulkan.NameplateCapture.end(entity, x, y, z);
    }
}
