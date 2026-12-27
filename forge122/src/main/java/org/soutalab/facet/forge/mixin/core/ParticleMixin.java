package org.soutalab.facet.forge.mixin.core;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.entity.Entity;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.World;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Two per-particle-per-frame costs removed, after Flerovium's fast-math/light-cache items:
 *
 * <ol>
 * <li><b>Camera basis reuse.</b> Vanilla allocates four {@code Vec3d} per particle per frame and
 * recomputes the same camera-basis terms for every particle; the rotation arguments are constant for
 * a whole frame of particles, and {@code particleScale} factors out linearly, so the twelve basis
 * coefficients are computed once per distinct argument set (once per frame in practice) and the
 * angle==0 case emits vertices with no Vec3d allocation and no basis math at all. Rotating particles
 * fall through to the original method unchanged.</li>
 * <li><b>Light lookup caching.</b> {@code getBrightnessForRender} is deliberately not intercepted
 * (item 378, addon surface R2): no mixin injection sits on {@code getBrightnessForRender} or
 * {@code World#getCombinedLight} here. Inside the {@code renderParticle} fast path below, particles that
 * inherit vanilla {@code Particle#getBrightnessForRender} without overriding it consult the per-tick
 * thread-safe {@link org.soutalab.facet.impl.render.particle.FacetParticleLightCache} (issue #429 section 12,
 * advanced at each {@code ParticleManager#updateEffects} tick boundary) keyed by block cell, calling through
 * to {@code self.getBrightnessForRender(partialTicks)} on misses (or when disabled) so the funnel cache and
 * any addon injections still run; subclasses that override {@code getBrightnessForRender} bypass the cache
 * and call their own implementation directly.</li>
 * </ol>
 *
 * Injected on {@link Particle} itself: subclasses that override these methods keep their own paths,
 * so the fast path applies exactly where vanilla's own math would have run. Kill switch
 * {@code -Dfacet.particleCache=false} (the render fast path); the light cache is governed at the
 * funnel by {@code -Dfacet.entityLightCache=false}. The former
 * {@code -Dfacet.particleLightCache} switch is retired with the injection it stood down.
 */
@Mixin(Particle.class)
public abstract class ParticleMixin {

    @Shadow public float particleScale;
    @Shadow protected float particleAngle;
    @Shadow protected float prevParticleAngle;
    @Shadow public double prevPosX, prevPosY, prevPosZ;
    @Shadow public double posX, posY, posZ;
    @Shadow protected int particleTextureIndexX;
    @Shadow protected int particleTextureIndexY;
    @Shadow protected net.minecraft.client.renderer.texture.TextureAtlasSprite particleTexture;
    @Shadow protected float particleRed, particleGreen, particleBlue, particleAlpha;
    @Shadow public static double interpPosX, interpPosY, interpPosZ;
    @Shadow protected World world;

    private static final boolean FACET_PARTICLE = facet$particleCacheEnabled(
            System.getProperty("facet.particleCache"),
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.particleCache"));

    /**
     * Pure parse for {@link #FACET_PARTICLE}: the direct {@code -Dfacet.particleCache}
     * property wins over the {@code -Dfacet.debug.probes} token. This key was previously
     * read only through {@code FacetDebugFlags.probeString}, which searches the probes
     * token list and never the direct property, so the documented
     * {@code -Dfacet.particleCache=false} kill switch was silently ignored and the
     * particle render fast path could not be turned off. The key is now registered in
     * {@code FacetDebugFlags.REGISTERED_PROPERTIES} and read directly here, following
     * the droppedItemRange precedent; the probes-token spelling stays as a fallback so
     * existing leg args keep working. The value resolves through the shared
     * {@code DebugProps} grammar with an on default: {@code false} (any case,
     * ASCII-padded) and {@code 0} disable, while absent, {@code true}/{@code 1} and
     * unrecognised values leave the fast path on exactly as before. Pure;
     * {@code @Unique} and private per the mixin visibility contract, so the contract
     * test drives it by reflection.
     */
    @Unique
    private static boolean facet$particleCacheEnabled(String directValue, String probeValue) {
        return org.soutalab.facet.core.DebugProps.parse(directValue != null ? directValue : probeValue, true);
    }

    /** The twelve basis coefficients, without the per-particle scale: offsets = coeff * (0.1 * particleScale). */
    private static final float[] facet$basis = new float[12];
    /** The arguments the cached basis was computed for; a changed value means a new frame/pass. */
    private static float facet$basisX = Float.NaN, facet$basisZ, facet$basisYZ, facet$basisXY, facet$basisXZ;

    @Inject(method = "func_180434_a", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$renderParticleFast(BufferBuilder buffer, Entity entityIn, float partialTicks,
            float rotationX, float rotationZ, float rotationYZ, float rotationXY, float rotationXZ,
            CallbackInfo info) {
        if (!FACET_PARTICLE || this.particleAngle != 0.0F) {
            return; // Rotating particles take the original Vec3d path.
        }
        if (rotationX != facet$basisX || rotationZ != facet$basisZ || rotationYZ != facet$basisYZ
                || rotationXY != facet$basisXY || rotationXZ != facet$basisXZ) {
            facet$basisX = rotationX;
            facet$basisZ = rotationZ;
            facet$basisYZ = rotationYZ;
            facet$basisXY = rotationXY;
            facet$basisXZ = rotationXZ;
            float[] b = facet$basis;
            b[0] = -rotationX - rotationXY; b[1] = -rotationZ; b[2] = -rotationYZ - rotationXZ;
            b[3] = -rotationX + rotationXY; b[4] = rotationZ;  b[5] = -rotationYZ + rotationXZ;
            b[6] = rotationX + rotationXY;  b[7] = rotationZ;  b[8] = rotationYZ + rotationXZ;
            b[9] = rotationX - rotationXY;  b[10] = -rotationZ; b[11] = rotationYZ - rotationXZ;
        }
        // --- the vanilla method body, minus the Vec3d array and the angle!=0 branch ---
        float f = this.particleTextureIndexX / 16.0F;
        float f1 = f + 0.0624375F;
        float f2 = this.particleTextureIndexY / 16.0F;
        float f3 = f2 + 0.0624375F;
        float f4 = 0.1F * this.particleScale;
        if (this.particleTexture != null) {
            f = this.particleTexture.getMinU();
            f1 = this.particleTexture.getMaxU();
            f2 = this.particleTexture.getMinV();
            f3 = this.particleTexture.getMaxV();
        }
        float f5 = (float) (this.prevPosX + (this.posX - this.prevPosX) * partialTicks - interpPosX);
        float f6 = (float) (this.prevPosY + (this.posY - this.prevPosY) * partialTicks - interpPosY);
        float f7 = (float) (this.prevPosZ + (this.posZ - this.prevPosZ) * partialTicks - interpPosZ);
        int i = facet$brightness((Particle) (Object) this, this.world, partialTicks,
                this.posX, this.posY, this.posZ);
        int j = i >> 16 & 65535;
        int k = i & 65535;
        float[] b = facet$basis;
        if (((org.soutalab.facet.forge.mixin.core.BufferBuilderAccessor) buffer).facet$vertexFormat()
                == net.minecraft.client.renderer.vertex.DefaultVertexFormats.PARTICLE_POSITION_TEX_COLOR_LMAP) {
            // The four vertices as one bulk write in the particle layout (position 3F, uv 2F, colour 4UB, light 2S -
            // seven ints a vertex), the same bytes the twenty per-element calls below write one switch at a time.
            org.soutalab.facet.forge.mixin.core.BufferBuilderAccessor access =
                    (org.soutalab.facet.forge.mixin.core.BufferBuilderAccessor) buffer;
            double ox = access.facet$xOffset(), oy = access.facet$yOffset(), oz = access.facet$zOffset();
            int colour = org.soutalab.facet.impl.render.particle.ParticleColourPack.pack(
                    this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha);
            int light = (k & 0xFFFF) | (j << 16);
            int[] v = facet$quad;
            // Rounded as BufferBuilder.pos rounds: the float sum first, then (float) (sum + offset) in double.
            facet$vertex(v, 0, (float) (f5 + b[0] * f4 + ox), (float) (f6 + b[1] * f4 + oy),
                    (float) (f7 + b[2] * f4 + oz), f1, f3, colour, light);
            facet$vertex(v, 7, (float) (f5 + b[3] * f4 + ox), (float) (f6 + b[4] * f4 + oy),
                    (float) (f7 + b[5] * f4 + oz), f1, f2, colour, light);
            facet$vertex(v, 14, (float) (f5 + b[6] * f4 + ox), (float) (f6 + b[7] * f4 + oy),
                    (float) (f7 + b[8] * f4 + oz), f, f2, colour, light);
            facet$vertex(v, 21, (float) (f5 + b[9] * f4 + ox), (float) (f6 + b[10] * f4 + oy),
                    (float) (f7 + b[11] * f4 + oz), f, f3, colour, light);
            buffer.addVertexData(v);
            info.cancel();
            return;
        }
        buffer.pos(f5 + b[0] * f4, f6 + b[1] * f4, f7 + b[2] * f4).tex(f1, f3)
                .color(this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha)
                .lightmap(j, k).endVertex();
        buffer.pos(f5 + b[3] * f4, f6 + b[4] * f4, f7 + b[5] * f4).tex(f1, f2)
                .color(this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha)
                .lightmap(j, k).endVertex();
        buffer.pos(f5 + b[6] * f4, f6 + b[7] * f4, f7 + b[8] * f4).tex(f, f2)
                .color(this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha)
                .lightmap(j, k).endVertex();
        buffer.pos(f5 + b[9] * f4, f6 + b[10] * f4, f7 + b[11] * f4).tex(f, f3)
                .color(this.particleRed, this.particleGreen, this.particleBlue, this.particleAlpha)
                .lightmap(j, k).endVertex();
        info.cancel();
    }

    /** One quad in the particle layout, reused: addVertexData copies it into the buffer. */
    @org.spongepowered.asm.mixin.Unique
    private static final int[] facet$quad = new int[28];

    @org.spongepowered.asm.mixin.Unique
    private static void facet$vertex(int[] v, int at, float x, float y, float z, float u, float w, int colour,
            int light) {
        v[at] = Float.floatToRawIntBits(x);
        v[at + 1] = Float.floatToRawIntBits(y);
        v[at + 2] = Float.floatToRawIntBits(z);
        v[at + 3] = Float.floatToRawIntBits(u);
        v[at + 4] = Float.floatToRawIntBits(w);
        v[at + 5] = colour;
        v[at + 6] = light;
    }

    /**
     * Caches per particle class whether it inherits {@code Particle#getBrightnessForRender} unchanged.
     * Subclasses that override it (e.g. fullbright flame/portal or custom mod particles) bypass the
     * block-cell light cache so their custom brightness logic is never conflated with world light.
     */
    @org.spongepowered.asm.mixin.Unique
    private static final ClassValue<Boolean> FACET_DEFAULT_BRIGHTNESS = new ClassValue<>() {
        @Override
        protected Boolean computeValue(Class<?> type) {
            try {
                return type.getMethod("getBrightnessForRender", float.class).getDeclaringClass() == Particle.class;
            } catch (NoSuchMethodException e) {
                try {
                    return type.getMethod("func_189214_a", float.class).getDeclaringClass() == Particle.class;
                } catch (NoSuchMethodException ignored) {
                    return Boolean.FALSE;
                }
            }
        }
    };

    /**
     * Routes default-{@code getBrightnessForRender} particles through the per-tick thread-safe
     * {@link org.soutalab.facet.impl.render.particle.FacetParticleLightCache} (issue #429 section 12),
     * falling back to {@code self.getBrightnessForRender(partialTicks)} on cache misses, when disabled, or
     * when a subclass overrides brightness.
     */
    @org.spongepowered.asm.mixin.Unique
    private static int facet$brightness(Particle self, World world, float partialTicks,
            double posX, double posY, double posZ) {
        if (!FACET_DEFAULT_BRIGHTNESS.get(self.getClass())) {
            return self.getBrightnessForRender(partialTicks);
        }
        // Lookup/store split, not getOrCompute with a capturing supplier: the supplier would
        // allocate per particle per render pass, on cache hits too. The world and dimension
        // ride along so a mid-tick world/dimension switch cannot serve the old world's light.
        org.soutalab.facet.impl.render.particle.FacetParticleLightCache cache =
                FacetRenderSettings.particleLightCache();
        int bx = MathHelper.floor(posX);
        int by = MathHelper.floor(posY);
        int bz = MathHelper.floor(posZ);
        int cached = cache.lookup(world, bx, by, bz);
        if (cached != org.soutalab.facet.impl.render.particle.FacetParticleLightCache.MISS) {
            return cached;
        }
        int brightness = self.getBrightnessForRender(partialTicks);
        cache.store(world, bx, by, bz, brightness);
        return brightness;
    }
}
