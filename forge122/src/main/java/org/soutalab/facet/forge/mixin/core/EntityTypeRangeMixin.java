package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.Minecraft;
import net.minecraft.entity.Entity;
import net.minecraft.entity.EntityList;
import net.minecraft.util.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.soutalab.facet.impl.render.entity.FacetRenderDistanceTable;

/**
 * The per-type entity draw-distance table (issue #429 section 13) at the one seat every entity's visibility
 * passes through: {@code Entity#isInRangeToRenderDist} ({@code func_70112_a}).
 * <p>
 * The injection is a <em>veto only</em>. When the table has a rule that rejects this entity - beyond its
 * distance, or beyond the vertical limit - the method returns {@code false}; in every other case this
 * injector leaves the return value alone, so the vanilla expression and the dropped-item shrink in
 * {@link EntityItemRangeMixin} keep deciding exactly as they did. That is why the priority sits above the
 * item mixin's: a named rule must win over the generic item range, while an entity with no rule still reaches
 * the vanilla path untouched.
 * <p>
 * The rule key is the entity's registry name ({@code minecraft:zombie}) and falls back to the class's simple
 * name, so both a vanilla family and a mod's own entity are addressable from the settings file. Vertical
 * distance is measured to the viewer, which is the same reference the distance argument uses.
 * <p>
 * {@code require = 0}: a tree without the method loses the table, never the game.
 */
@Mixin(value = Entity.class, priority = 1500)
public abstract class EntityTypeRangeMixin {

    @Inject(method = "func_70112_a", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$typeRangeTable(double distance, CallbackInfoReturnable<Boolean> info) {
        FacetRenderDistanceTable table = FacetRenderSettings.distanceTable();
        if (!table.isCullingAnything()) {
            return;
        }
        Entity self = (Entity) (Object) this;
        Minecraft mc = Minecraft.getMinecraft();
        Entity viewer = mc == null ? null : mc.getRenderViewEntity();
        if (viewer == null) {
            // No viewer means the vanilla test has no meaningful reference either; do not invent one.
            return;
        }
        double dy = self.posY - viewer.posY;
        Boolean decision = table.allows(typeKey(self), distance, Math.abs(dy));
        if (decision != null && !decision) {
            info.setReturnValue(false);
        }
    }

    /** {@return the registry name of {@code entity}, or its class's simple name when the game has no key}. */
    private static String typeKey(Entity entity) {
        ResourceLocation key = EntityList.getKey(entity);
        return key != null ? key.toString() : entity.getClass().getSimpleName();
    }
}
