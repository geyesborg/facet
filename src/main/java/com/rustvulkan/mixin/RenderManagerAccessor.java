package com.rustvulkan.mixin;

import net.minecraft.client.renderer.entity.RenderManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(RenderManager.class)
public interface RenderManagerAccessor {
    @Accessor("renderPosX")
    double rvRenderPosX();

    @Accessor("renderPosY")
    double rvRenderPosY();

    @Accessor("renderPosZ")
    double rvRenderPosZ();

    @Accessor("renderOutlines")
    boolean rvRenderOutlines();
}
