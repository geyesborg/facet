package com.rustvulkan.mixin;

import com.rustvulkan.FirstPersonCapture;

import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

/** First-person hands: each per-hand call (already past Forge's
 * RenderSpecificHandEvent) goes native when {@link FirstPersonCapture} covers
 * it; otherwise vanilla's per-hand body runs unchanged. */
@Mixin(ItemRenderer.class)
public abstract class ItemRendererMixin {
    @Redirect(method = "renderItemInFirstPerson(F)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/ItemRenderer;renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V"))
    private void rustvulkan$hand(ItemRenderer self, AbstractClientPlayer player, float partialTicks, float pitch,
            EnumHand hand, float swing, ItemStack stack, float equip) {
        if (!FirstPersonCapture.hand(player, partialTicks, hand, swing, stack, equip)) {
            self.renderItemInFirstPerson(player, partialTicks, pitch, hand, swing, stack, equip);
        }
    }
}
