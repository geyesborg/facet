package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.renderer.ItemRenderer;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The rendered-item bracket for hand draws: while one first-person item
 * render call runs, the Lane 2 capture stamps its draws with the id the
 * active pack's item.properties assigns to the stack being rendered, so a
 * pack program reading {@code currentRenderedItemId} (the hand program's
 * held-item tests) sees the item it is actually drawing. The pre-fix supply
 * packed the frame state's constant -1 into every window: the uniform
 * existed and no seat ever wrote it.
 * <p>
 * {@code ItemRenderer.renderItemInFirstPerson} (the seven-argument overload,
 * SRG {@code func_187457_a}) is the single seat every first-person item draw
 * passes through: the one-argument overload of the same name (SRG
 * {@code func_78440_a}, the hand pass EntityRenderer.renderHand calls) calls
 * it once per hand with the stack for that hand, and the item's own draws
 * are submitted inside the call. The id resolves through
 * the feeder's held-item seat - the same item.properties conversion
 * {@code heldItemId} carries - against the settings the terrain driver
 * publishes; an empty stack or an unmapped item resolves to -1. Brackets
 * nest like the entity-id ones (an item rendering another item's model
 * inside its own call), so the bracket is a stack on the backend, opened at
 * HEAD and closed at RETURN; outside the call no bracket is open and the
 * capture reads -1 again.
 * <p>
 * {@code require = 0} and a swallowed failure, like every other capture in
 * this package: a build without the method must degrade to "no id captured",
 * never to a client that will not start.
 */
@Mixin(ItemRenderer.class)
public class ItemRendererRenderedItemIdMixin {

    @Inject(method = {"renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V",
            "func_187457_a(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V"},
            at = @At("HEAD"), require = 0)
    private void facet$pushRenderedItemId(AbstractClientPlayer player, float partialTicks,
            float pitch, EnumHand hand, float swingProgress, ItemStack stack,
            float equipProgress, CallbackInfo info) {
        try {
            FacetBackend backend = FacetBackends.current();
            if (backend != null) {
                backend.pushCurrentRenderedItemId(
                        org.soutalab.facet.forge.ShaderFrameStateFeeder.heldItemId(stack,
                                org.soutalab.facet.forge.terrain.FacetTerrainDriver.packBlockSettings()));
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }

    @Inject(method = {"renderItemInFirstPerson(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V",
            "func_187457_a(Lnet/minecraft/client/entity/AbstractClientPlayer;FFLnet/minecraft/util/EnumHand;FLnet/minecraft/item/ItemStack;F)V"},
            at = @At("RETURN"), require = 0)
    private void facet$popRenderedItemId(AbstractClientPlayer player, float partialTicks,
            float pitch, EnumHand hand, float swingProgress, ItemStack stack,
            float equipProgress, CallbackInfo info) {
        try {
            FacetBackend backend = FacetBackends.current();
            if (backend != null) {
                backend.popCurrentRenderedItemId();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }
}
