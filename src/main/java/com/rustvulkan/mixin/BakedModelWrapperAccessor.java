/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraftforge.client.model.BakedModelWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(BakedModelWrapper.class)
public interface BakedModelWrapperAccessor {
    @Accessor("originalModel")
    IBakedModel rvOriginalModel();
}
