package org.soutalab.facet.forge.mixin.mcpatcher;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.util.ResourceLocation;
import org.soutalab.facet.forge.mcpatcher.CemRenderRuntime;
import org.soutalab.facet.forge.mcpatcher.McPatcherRuntime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Random Entities seat (issue #429 §7 / D3(d)): intercepts the entity
 * texture lookup inside {@code Render.bindEntityTexture} so living entities
 * receive their deterministic MCPatcher variant texture before binding.
 * A loaded CEM program's root {@code texture} sheet for the kind wins over
 * the Random Entities variant (the sheet the custom model was authored
 * against); with no CEM sheet the variant applies as before.
 * Non-living entities, absent packs, and unmatched textures pass through
 * untouched.
 */
@Mixin(Render.class)
public abstract class RenderRandomEntitiesMixin {

    @WrapOperation(
            method = "bindEntityTexture(Lnet/minecraft/entity/Entity;)Z",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/renderer/entity/Render;getEntityTexture(Lnet/minecraft/entity/Entity;)Lnet/minecraft/util/ResourceLocation;"),
            require = 1)
    private ResourceLocation facet$randomEntityTexture(
            Render<?> instance, Entity entity, Operation<ResourceLocation> original) {
        ResourceLocation base = original.call(instance, entity);
        if (base == null || !(entity instanceof EntityLivingBase living)) {
            return base;
        }
        ResourceLocation cemSheet = CemRenderRuntime.entityTexture(living, base);
        if (cemSheet != base) {
            return cemSheet;
        }
        if (!McPatcherRuntime.hasRandomEntities()) {
            return base;
        }
        return McPatcherRuntime.randomEntityTexture(living, base);
    }
}
