package com.rustvulkan.mixin;

import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.entity.RenderPlayer;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(RenderPlayer.class)
public interface RenderPlayerAccessor {
    @Invoker("setModelVisibilities")
    void rvSetModelVisibilities(AbstractClientPlayer player);
}
