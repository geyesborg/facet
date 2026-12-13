package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.particle.ParticleManager;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.soutalab.facet.impl.render.particle.FacetParticleTickPolicy;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Queue;

/**
 * Times particle rendering, measured inside the world pass and reported but never subtracted from the residual.
 * <p>
 * Both of the game's particle loops are bracketed: {@code func_78874_a} ({@code renderParticles}, layers 0-2)
 * under {@code particles} and {@code func_78872_b} ({@code renderLitParticles}, layer 3) under
 * {@code particlesLit}. The lit bracket's injections are {@code require = 1}: they carry the measurement the
 * particle-culling work reads its denominator from, so a silent miss would read as "no lit particles" rather
 * than as a broken instrument. The original pair stays {@code require = 0}, as shipped.
 */
@Mixin(ParticleManager.class)
public abstract class ParticleManagerMixin {

    @Shadow
    private void tickParticle(Particle particle) {
        throw new AssertionError();
    }

    /**
     * Opt-in bounded async particle tick dispatch (issue #429 section 12).
     * <p>
     * Default OFF ({@code asyncParticleTick = false}): {@link FacetParticleTickPolicy#tickQueue} returns
     * {@code false} on its first branch with zero allocations and vanilla's synchronous loop runs unchanged.
     * When enabled and a layer queue contains at least {@link FacetParticleTickPolicy#MIN_ASYNC_BATCH}
     * exact-class allowlisted vanilla particles, sync-required particles run on the client main thread via
     * {@link #tickParticle} and async-eligible particles run in bounded worker chunks before pruning expired
     * entries on the main thread.
     */
    @Inject(method = { "func_187240_a", "tickParticleList" }, at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$tickParticleListAsync(Queue<Particle> queue, CallbackInfo info) {
        FacetParticleTickPolicy policy = FacetRenderSettings.particleTickPolicy();
        if (policy.tickQueue(queue, p -> p.getClass().getName(), this::tickParticle,
                Particle::onUpdate, Particle::isAlive)) {
            info.cancel();
        }
    }

    /**
     * The element toggle for particles (issue #429 section 13): with the setting off both particle passes are
     * skipped. Declared ahead of the bracket pair below so a skipped pass cancels before opening a
     * {@code particles}/{@code particlesLit} bracket it would not close.
     */
    @Inject(method = "func_78874_a", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$particleElementToggle(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        if (!org.soutalab.facet.impl.render.FacetRenderSettings.particlesEnabled()) {
            info.cancel();
        }
    }

    @Inject(method = "func_78872_b", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$litParticleElementToggle(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        if (!org.soutalab.facet.impl.render.FacetRenderSettings.particlesEnabled()) {
            info.cancel();
        }
    }

    @Inject(method = "func_78874_a", at = @At("HEAD"), require = 0)
    private void facet$particlesTimedBegin(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("particles");
    }

    @Inject(method = "func_78874_a", at = @At("RETURN"), require = 0)
    private void facet$particlesTimedEnd(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.end("particles");
    }

    @Inject(method = "func_78872_b", at = @At("HEAD"), require = 1)
    private void facet$particlesLitTimedBegin(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.begin("particlesLit");
    }

    @Inject(method = "func_78872_b", at = @At("RETURN"), require = 1)
    private void facet$particlesLitTimedEnd(net.minecraft.entity.Entity entityIn, float partialTicks,
            org.spongepowered.asm.mixin.injection.callback.CallbackInfo info) {
        org.soutalab.facet.vulkan.FramePassTimings.end("particlesLit");
    }
}
