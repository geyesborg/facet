/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.entity.Entity;
import net.minecraft.network.datasync.EntityDataManager;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The manager's owner entity, for {@link EntityDataManagerMixin}'s dirty hooks. */
@Mixin(EntityDataManager.class)
public interface EntityDataManagerAccessor {

    @Accessor("entity")
    Entity rvEntity();
}
