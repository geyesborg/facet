/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.TickName;

import net.minecraft.client.renderer.entity.RenderLivingBase;
import net.minecraft.entity.EntityLivingBase;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** {@code applyRotations} asks every living entity's name each frame only for the
 * Dinnerbone/Grumm check — for an unnamed mob that is a translation lookup plus a
 * formatting strip. A name only changes during a tick, so it is cached per world tick. */
@Mixin(RenderLivingBase.class)
public abstract class RenderLivingBaseNameMixin {

    @Redirect(method = "applyRotations", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/entity/EntityLivingBase;getName()Ljava/lang/String;"))
    private String rustvulkan$tickName(EntityLivingBase entity) {
        rv$named = entity;
        return ((TickName) entity).rvTickName();
    }

    // The entity whose name the strip below receives (the call right after getName).
    @org.spongepowered.asm.mixin.Unique
    private static EntityLivingBase rv$named;

    @Redirect(method = "applyRotations", require = 0, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/util/text/TextFormatting;getTextWithoutFormattingCodes(Ljava/lang/String;)Ljava/lang/String;"))
    private String rustvulkan$tickStripped(String name) {
        EntityLivingBase entity = rv$named;
        rv$named = null;
        return entity != null ? ((TickName) entity).rvTickStripped(name)
                : net.minecraft.util.text.TextFormatting.getTextWithoutFormattingCodes(name);
    }
}
