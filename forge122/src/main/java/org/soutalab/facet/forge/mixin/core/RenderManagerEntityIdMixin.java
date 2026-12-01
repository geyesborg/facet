package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.renderer.entity.RenderManager;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The entity-id bracket for entity draws (hunt L-E D-5): while one entity's
 * render call runs, the Lane 2 capture stamps its draws with the id the
 * active pack's entity.properties assigns to that entity, so a pack program
 * reading {@code mc_Entity} sees the entity it is actually drawing. The
 * pre-fix capture hardcoded 0 - a real id, belonging to whichever entity the
 * pack registered first.
 * <p>
 * {@code RenderManager.renderEntity} is the single seat every entity draw
 * passes through: {@code renderEntityStatic} delegates to it
 * ({@code RenderManager.java:376} in the decompiled sources, SRG
 * {@code func_188391_a}) and the world pass calls it directly. The key is
 * {@code EntityList.getKey(Entity)} (SRG {@code func_191301_a}), resolved
 * through the same settings seat the face table reads
 * ({@code FacetTerrainDriver.packBlockSettings()}); no pack, no key or an
 * unmapped entity resolves to -1, the repack's "no entity" value, which the
 * ENTITY_INFO seat maps to the Iris none slot. Brackets nest - a TESR inside
 * the entity pass pushes its own id over the entity's - so the bracket is a
 * stack on the backend, opened at HEAD and closed at RETURN.
 * <p>
 * {@code require = 0} and a swallowed failure, like every other capture in
 * this package: a build without the method must degrade to "no id captured",
 * never to a client that will not start.
 * <p>
 * The same seat opens the player bracket: when the rendered entity is the
 * local player, the capture stamps its draws as the player's, the fact the
 * shadow window's {@code shadowPlayer} gate reads (the id maps carry no
 * entry for the player, so the id alone cannot name it).
 */
@Mixin(RenderManager.class)
public class RenderManagerEntityIdMixin {

    @Inject(method = {"renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V",
            "func_188391_a(Lnet/minecraft/entity/Entity;DDDFFZ)V"}, at = @At("HEAD"), require = 0)
    private void facet$pushEntityId(Entity entity, double x, double y, double z,
            float yaw, float partialTicks, boolean debug, CallbackInfo info) {
        try {
            FacetBackend backend = FacetBackends.current();
            if (backend != null) {
                backend.pushCurrentEntityId(facet$resolveEntityId(entity));
                if (facet$isLocalPlayer(entity)) {
                    backend.pushCurrentEntityPlayer();
                }
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }

    @Inject(method = {"renderEntity(Lnet/minecraft/entity/Entity;DDDFFZ)V",
            "func_188391_a(Lnet/minecraft/entity/Entity;DDDFFZ)V"}, at = @At("RETURN"), require = 0)
    private void facet$popEntityId(Entity entity, double x, double y, double z,
            float yaw, float partialTicks, boolean debug, CallbackInfo info) {
        try {
            FacetBackend backend = FacetBackends.current();
            if (backend != null) {
                if (facet$isLocalPlayer(entity)) {
                    backend.popCurrentEntityPlayer();
                }
                backend.popCurrentEntityId();
            }
        } catch (RuntimeException | LinkageError ignored) {
            // A capture must never break the frame the game is drawing.
        }
    }

    /**
     * Whether the entity being rendered is the local player: the identity the
     * shadow window's {@code shadowPlayer} gate needs. The pack-space entity id
     * cannot name the player (the id maps carry no entry for it), so the fact
     * rides its own bracket beside the id bracket.
     */
    @Unique
    private static boolean facet$isLocalPlayer(Entity entity) {
        try {
            return entity != null
                    && entity == net.minecraft.client.Minecraft.getMinecraft().player;
        } catch (RuntimeException | LinkageError ignored) {
            return false;
        }
    }

    @Unique
    private static int facet$resolveEntityId(Entity entity) {
        try {
            org.soutalab.facet.shader.block_rendering.BlockRenderingSettings settings =
                    org.soutalab.facet.forge.terrain.FacetTerrainDriver.packBlockSettings();
            if (settings == null || entity == null) {
                return -1;
            }
            ResourceLocation key = EntityList.getKey(entity);
            if (key == null) {
                return -1;
            }
            return settings.resolveEntityId(
                    new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                            key.getNamespace(), key.getPath()));
        } catch (RuntimeException | LinkageError ignored) {
            return -1;
        }
    }
}
