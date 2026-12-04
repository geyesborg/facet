package com.rustvulkan.mixin;

import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;

import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Particle.class)
public interface ParticleAccessor {

    @Accessor("posX")
    double rvPosX();

    @Accessor("prevPosX")
    double rvPrevPosX();

    @Accessor("posY")
    double rvPosY();

    @Accessor("prevPosY")
    double rvPrevPosY();

    @Accessor("posZ")
    double rvPosZ();

    @Accessor("prevPosZ")
    double rvPrevPosZ();

    @Accessor("particleScale")
    float rvScale();

    @Accessor("particleAngle")
    float rvAngle();

    @Accessor("prevParticleAngle")
    float rvPrevAngle();

    @Accessor("particleRed")
    float rvRed();

    @Accessor("particleGreen")
    float rvGreen();

    @Accessor("particleBlue")
    float rvBlue();

    @Accessor("particleAlpha")
    float rvAlpha();

    @Accessor("particleTexture")
    TextureAtlasSprite rvTexture();

    @Accessor("particleTextureIndexX")
    int rvTexIndexX();

    @Accessor("particleTextureIndexY")
    int rvTexIndexY();

    /** Ticks lived: keys {@code ParticleMixin}'s per-tick brightness cache. */
    @Accessor("particleAge")
    int rvParticleAge();
}
