/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The base {@code Entity.getBrightnessForRender} samples world light at the entity's
 * tick position — fixed between ticks while frames run far faster, and asked by both
 * {@code RenderManager} and the model capture each frame. Cached per (world tick, block cell) —
 * the world's clock, not the entity's, so an entity that stops ticking still refreshes
 * when light changes (light only changes during world ticks);
 * subclasses that override it are untouched. Same pattern as {@code ParticleMixin}. */
@Mixin(Entity.class)
public abstract class EntityBrightnessMixin {

    @Unique
    private long rv$brightTick = Long.MIN_VALUE;
    @Unique
    private long rv$brightCell;
    @Unique
    private int rv$bright;

    @Inject(method = "getBrightnessForRender", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$cachedBrightness(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        if (self.world != null && rv$brightTick == self.world.getTotalWorldTime() && rv$brightCell == rv$cell(self)) {
            cir.setReturnValue(rv$bright);
        }
    }

    @Inject(method = "getBrightnessForRender", at = @At("RETURN"))
    private void rustvulkan$storeBrightness(CallbackInfoReturnable<Integer> cir) {
        Entity self = (Entity) (Object) this;
        rv$bright = cir.getReturnValueI();
        rv$brightTick = self.world != null ? self.world.getTotalWorldTime() : Long.MIN_VALUE;
        rv$brightCell = rv$cell(self);
    }

    /** The cell the base implementation samples: (floor x, floor(y + eye), floor z). */
    @Unique
    private static long rv$cell(Entity self) {
        long x = (long) Math.floor(self.posX);
        long y = (long) Math.floor(self.posY + self.getEyeHeight());
        long z = (long) Math.floor(self.posZ);
        return (x & 0x3FFFFFFL) << 38 | (y & 0xFFFL) << 26 | (z & 0x3FFFFFFL);
    }
}
