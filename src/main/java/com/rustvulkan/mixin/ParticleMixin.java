/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.GuiCapture;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Semantic particle feed: each base {@code Particle.renderParticle} call
 * claims its four vertices in the shared Tessellator batch. When the batch's
 * draw emits and every vertex is claimed, the semantic record replaces the
 * captured mesh; partially-claimed batches (custom renderers, extra quads)
 * stay on the captured path untouched. */
@Mixin(Particle.class)
public abstract class ParticleMixin {

    /** Base brightness for {@link #rv$brightAge}/{@link #rv$brightCell}: it reads the
     * tick position only, so it is fixed between ticks while the frame rate is not
     * (and the semantic feed plus vanilla's renderParticle both ask every frame). */
    @Unique
    private int rv$bright;
    @Unique
    private int rv$brightAge = -1;
    @Unique
    private long rv$brightCell;

    /** Claims the base quad for the semantic record; vanilla's vertex build is
     * skipped when the claim needs no captured vertices. */
    @Inject(method = "renderParticle", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$particle(BufferBuilder buffer, Entity entity, float partialTicks,
            float rotationX, float rotationZ, float rotationYZ, float rotationXY, float rotationXZ,
            CallbackInfo ci) {
        if (GuiCapture.particle((Particle) (Object) this, buffer, partialTicks,
                rotationX, rotationZ, rotationYZ, rotationXY, rotationXZ)) {
            ci.cancel();
        }
    }

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$cachedBrightness(float partialTicks, CallbackInfoReturnable<Integer> cir) {
        if (rv$brightAge == ((ParticleAccessor) this).rvParticleAge() && rv$brightCell == rv$cell()) {
            // The boxed value from the call that computed it: boxing the int
            // again here allocated on every particle, every frame.
            cir.setReturnValue(rv$brightBoxed);
        }
    }

    @Unique
    private Integer rv$brightBoxed;

    @Inject(method = "getBrightnessForRender", at = @At("RETURN"))
    private void rustvulkan$storeBrightness(float partialTicks, CallbackInfoReturnable<Integer> cir) {
        rv$brightBoxed = cir.getReturnValue();
        rv$bright = rv$brightBoxed;
        rv$brightAge = ((ParticleAccessor) this).rvParticleAge();
        rv$brightCell = rv$cell();
    }

    /** The block cell the base implementation samples ({@code new BlockPos(posX, posY, posZ)}). */
    @Unique
    private long rv$cell() {
        ParticleAccessor self = (ParticleAccessor) this;
        long x = (long) Math.floor(self.rvPosX()), y = (long) Math.floor(self.rvPosY()), z = (long) Math.floor(self.rvPosZ());
        return (x & 0x3FFFFFFL) << 38 | (y & 0xFFFL) << 26 | (z & 0x3FFFFFFL);
    }
}
