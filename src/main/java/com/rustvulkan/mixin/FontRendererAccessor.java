/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.mixin;

import net.minecraft.client.gui.FontRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(FontRenderer.class)
public interface FontRendererAccessor {

    @Accessor("charWidth")
    int[] rvCharWidth();

    @Accessor("glyphWidth")
    byte[] rvGlyphWidth();

    @Accessor("posX")
    float rvPosX();

    @Accessor("posY")
    float rvPosY();

    @Accessor("locationFontTexture")
    net.minecraft.util.ResourceLocation rvLocationFontTexture();

    @Accessor("colorCode")
    int[] rvColorCode();
}
