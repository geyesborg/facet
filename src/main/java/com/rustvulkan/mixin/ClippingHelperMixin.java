/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.culling.ClippingHelper;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(ClippingHelper.class)
public abstract class ClippingHelperMixin {

    /** Per plane only the corner furthest along the normal can be on the
     * positive side, so one p-vertex dot product per plane decides the same
     * result as vanilla's eight corner tests. */
    @Inject(method = "isBoxInFrustum", at = @At("HEAD"), cancellable = true)
    private void rustvulkan$pVertex(double x1, double y1, double z1, double x2, double y2, double z2,
            CallbackInfoReturnable<Boolean> cir) {
        if (x2 < x1) { double t = x1; x1 = x2; x2 = t; }
        if (y2 < y1) { double t = y1; y1 = y2; y2 = t; }
        if (z2 < z1) { double t = z1; z1 = z2; z2 = t; }
        float[][] frustum = ((ClippingHelperAccessor) this).getRvFrustum();
        for (int i = 0; i < 6; i++) {
            float[] p = frustum[i];
            double x = p[0] >= 0 ? x2 : x1;
            double y = p[1] >= 0 ? y2 : y1;
            double z = p[2] >= 0 ? z2 : z1;
            if (!(p[0] * x + p[1] * y + p[2] * z + p[3] > 0.0)) {
                cir.setReturnValue(false);
                return;
            }
        }
        cir.setReturnValue(true);
    }
}
