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
 * shadow window's {@code shadowPlayer} gate reads. The id bracket itself
 * also resolves the player: the EntityList registry has no player entry, so
 * {@code getKey} returns null and the resolution falls back to the fixed
 * {@code minecraft:player} name a pack's entity.properties can claim.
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

    /**
     * Memo of the last settings instance's per-class resolutions. The key an
     * entity resolves through is a pure function of its class
     * ({@code EntityList.getKey} is a class registry lookup and a live
     * entity's type cannot change), and the resolved id is a pure function of
     * that key under one settings instance - so a class hit under the same
     * settings instance is the identical int, including the -1 unmapped path.
     * A different settings instance (pack load/unload) drops the memo.
     */
    @Unique
    private static org.soutalab.facet.shader.block_rendering.BlockRenderingSettings facet$idMemoSettings;

    @Unique
    private static final java.util.Map<Class<?>, Integer> facet$idMemoByClass =
            new java.util.HashMap<>();

    @Unique
    private static net.minecraft.nbt.NBTTagCompound facet$entityNbt(Entity entity) {
        try {
            return entity.writeToNBT(new net.minecraft.nbt.NBTTagCompound());
        } catch (RuntimeException | LinkageError ignored) {
            return null;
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
            // Class-level memoization is only valid while the pack declares no
            // entity.<id>=<name>[nbt.*=...] entries: NBT predicates make the id
            // instance-dependent, so the same class can resolve differently.
            boolean memoizable = !settings.hasEntityNbtEntries();
            if (settings != facet$idMemoSettings) {
                facet$idMemoByClass.clear();
                facet$idMemoSettings = settings;
            } else if (memoizable) {
                Integer memo = facet$idMemoByClass.get(entity.getClass());
                if (memo != null) {
                    return memo;
                }
            }
            ResourceLocation key = EntityList.getKey(entity);
            int resolved;
            if (key != null) {
                if (memoizable) {
                    resolved = settings.resolveEntityId(
                            new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                                    key.getNamespace(), key.getPath()));
                } else {
                    resolved = settings.resolveEntityId(
                            new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                                    key.getNamespace(), key.getPath()),
                            org.soutalab.facet.forge.nbt.NbtPathLookup.of(facet$entityNbt(entity)));
                }
            } else if (entity instanceof net.minecraft.entity.player.EntityPlayer) {
                // Players are not in the EntityList registry, so getKey returns
                // null for them and a pack's entity.<id>=minecraft:player entry
                // could never match. Resolve the player's fixed registry-style
                // name (the same spelling OptiFine entity.properties uses).
                if (memoizable) {
                    resolved = settings.resolveEntityId(
                            new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                                    "minecraft", "player"));
                } else {
                    resolved = settings.resolveEntityId(
                            new org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId(
                                    "minecraft", "player"),
                            org.soutalab.facet.forge.nbt.NbtPathLookup.of(facet$entityNbt(entity)));
                }
            } else {
                resolved = -1;
            }
            if (memoizable) {
                facet$idMemoByClass.put(entity.getClass(), resolved);
            }
            return resolved;
        } catch (RuntimeException | LinkageError ignored) {
            return -1;
        }
    }
}
