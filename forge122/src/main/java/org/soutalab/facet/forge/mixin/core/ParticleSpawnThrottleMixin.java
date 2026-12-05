package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.soutalab.facet.impl.render.particle.FacetParticleSpawnBudget;

/**
 * Per-type particle spawn throttling (issue #429 section 12) at the vanilla spawn seat.
 * <p>
 * {@code ParticleManager#spawnEffectParticle} ({@code func_178927_a}) is where every scripted particle - the
 * one a block, a mob or a mod asks for by id - enters the game. The injection asks the budget whether this
 * request is admitted and cancels the call (returning {@code null}, the method's "nothing was spawned" value)
 * when it is not. Nothing else changes: an admitted spawn runs the vanilla body unchanged, and a dropped one
 * is a spawn the game never made.
 * <p>
 * Two honest limits, stated here rather than discovered later:
 * <ul>
 *   <li>Mods that construct a {@link Particle} themselves and hand it to
 *   {@code ParticleManager#addEffect} ({@code func_78873_a}) bypass this seat. Throttling that path would need
 *   a per-instance type classification after the particle already exists, which is a different (and
 *   allocation-paying) answer; it is not claimed here.</li>
 *   <li>The throttle is off by default (rate 1.0 admits everything), so an empty config changes nothing.</li>
 * </ul>
 * {@code require = 0}: a tree without the method loses the throttle, never the game.
 */
@Mixin(ParticleManager.class)
public abstract class ParticleSpawnThrottleMixin {

    @Inject(method = "func_178927_a", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$throttleSpawn(int particleId, double x, double y, double z, double xSpeed, double ySpeed,
            double zSpeed, int[] parameters, CallbackInfoReturnable<Particle> info) {
        FacetParticleSpawnBudget budget = FacetRenderSettings.particleBudget();
        if (!budget.isThrottlingAnything()) {
            return;
        }
        if (!budget.allow(particleId)) {
            info.setReturnValue(null);
        }
    }
}
