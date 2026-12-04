/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiMainMenu.class)
public interface GuiMainMenuAccessor {

    @Accessor("panoramaTimer")
    float rvPanoramaTimer();

    @Accessor("TITLE_PANORAMA_PATHS")
    static ResourceLocation[] rvPanoramaPaths() {
        throw new AssertionError();
    }
}
