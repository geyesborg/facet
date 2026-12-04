/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import com.rustvulkan.TickName;

import net.minecraft.entity.Entity;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

@Mixin(Entity.class)
public abstract class EntityTickNameMixin implements TickName {

    @Unique
    private long rv$nameTick = Long.MIN_VALUE;
    @Unique
    private String rv$name;

    @Unique
    private String rv$stripped;

    @Override
    public String rvTickName() {
        Entity self = (Entity) (Object) this;
        long tick = self.world != null ? self.world.getTotalWorldTime() : Long.MIN_VALUE;
        if (tick == Long.MIN_VALUE || tick != rv$nameTick) {
            rv$name = self.getName();
            rv$stripped = null;
            rv$nameTick = tick;
        }
        return rv$name;
    }

    @Override
    public String rvTickStripped(String name) {
        if (name != rv$name) {
            return net.minecraft.util.text.TextFormatting.getTextWithoutFormattingCodes(name);
        }
        if (rv$stripped == null && name != null) {
            rv$stripped = net.minecraft.util.text.TextFormatting.getTextWithoutFormattingCodes(name);
        }
        return rv$stripped;
    }
}
