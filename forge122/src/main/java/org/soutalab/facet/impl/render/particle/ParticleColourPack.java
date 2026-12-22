package org.soutalab.facet.impl.render.particle;

/**
 * Packs a particle colour into the ABGR int the particle vertex layout
 * carries, clamping each channel to 0..255 exactly as
 * {@code BufferBuilder.color} does. The bulk quad write in the particle
 * fast path used to mask with {@code & 0xFF} instead, wrapping
 * out-of-range channels: red 1.5 packed 126 where the slow path packs
 * 255, and -0.5 packed 129 where it packs 0, so the same particle
 * changed colour with the vertex format. Kept out of the mixin because
 * {@code @Unique} members must be private, which a testable helper
 * cannot be.
 */
public final class ParticleColourPack {

    private ParticleColourPack() {
    }

    public static int pack(float red, float green, float blue, float alpha) {
        return channel(red) | (channel(green) << 8)
                | (channel(blue) << 16) | (channel(alpha) << 24);
    }

    private static int channel(float value) {
        int channel = (int) (value * 255.0F);
        if (channel > 255) {
            return 255;
        }
        if (channel < 0) {
            return 0;
        }
        return channel;
    }
}
