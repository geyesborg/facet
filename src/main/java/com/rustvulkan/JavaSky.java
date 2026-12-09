/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.Random;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Vanilla's surface sky ({@code RenderGlobal.renderSky}) for the Java renderer,
 * computed from the same world values in the same order. Geometry that never
 * changes (the two sky planes and the star field) is built once; everything
 * that moves goes into the per-frame {@link Frame} as draw records the sky
 * pipeline replays: each record is a vertex range, a model matrix (applied
 * after the frame's sky view-projection), a colour, a texture kind and a blend
 * mode, mirroring the GL state of the matching vanilla draw.
 */
public final class JavaSky {
    /** Vertex layout: x y z u v r g b a (9 floats). */
    public static final int FLOATS = 9;

    public static final int TEX_NONE = 0;
    public static final int TEX_SUN = 1;
    public static final int TEX_MOON = 2;

    /** Fog on, depth write off, alpha blend off (the sky planes). */
    public static final int MODE_FOG = 0;
    /** SRC_ALPHA / ONE_MINUS_SRC_ALPHA, no fog (sunrise fan). */
    public static final int MODE_ALPHA = 1;
    /** SRC_ALPHA / ONE additive, no fog (sun, moon, stars). */
    public static final int MODE_ADD = 2;
    /** Opaque, no fog (the below-horizon void box). */
    public static final int MODE_OPAQUE = 3;

    private static final float[] STATIC;
    private static final int UPPER_FIRST;
    private static final int UPPER_COUNT;
    private static final int LOWER_FIRST;
    private static final int LOWER_COUNT;
    private static final int STARS_FIRST;
    private static final int STARS_COUNT;
    private static final int SUN_FIRST;
    private static final int MOON_FIRST;

    static {
        java.util.ArrayList<float[]> v = new java.util.ArrayList<>();
        UPPER_FIRST = v.size();
        plane(v, 16.0F, false);
        UPPER_COUNT = v.size() - UPPER_FIRST;
        LOWER_FIRST = v.size();
        plane(v, -16.0F, true);
        LOWER_COUNT = v.size() - LOWER_FIRST;
        STARS_FIRST = v.size();
        stars(v);
        STARS_COUNT = v.size() - STARS_FIRST;
        SUN_FIRST = v.size();
        float s = 30.0F;
        v.add(new float[] {-s, 100, -s, 0, 0});
        v.add(new float[] {s, 100, -s, 1, 0});
        v.add(new float[] {s, 100, s, 1, 1});
        v.add(new float[] {-s, 100, s, 0, 1});
        MOON_FIRST = v.size();
        float m = 20.0F;
        // UVs are 0..1 corners; the moon phase offsets/scales them per frame.
        v.add(new float[] {-m, -100, m, 1, 1});
        v.add(new float[] {m, -100, m, 0, 1});
        v.add(new float[] {m, -100, -m, 0, 0});
        v.add(new float[] {-m, -100, -m, 1, 0});
        STATIC = new float[v.size() * FLOATS];
        for (int i = 0; i < v.size(); i++) {
            float[] p = v.get(i);
            int o = i * FLOATS;
            STATIC[o] = p[0];
            STATIC[o + 1] = p[1];
            STATIC[o + 2] = p[2];
            STATIC[o + 3] = p.length > 3 ? p[3] : 0;
            STATIC[o + 4] = p.length > 4 ? p[4] : 0;
            STATIC[o + 5] = 1;
            STATIC[o + 6] = 1;
            STATIC[o + 7] = 1;
            STATIC[o + 8] = 1;
        }
    }

    private JavaSky() {
    }

    /** {@code RenderGlobal.renderSky(BufferBuilder, posY, reverseX)}. */
    private static void plane(java.util.List<float[]> out, float y, boolean reverseX) {
        for (int k = -384; k <= 384; k += 64) {
            for (int l = -384; l <= 384; l += 64) {
                float f = k;
                float f1 = k + 64;
                if (reverseX) {
                    f1 = k;
                    f = k + 64;
                }
                out.add(new float[] {f, y, l});
                out.add(new float[] {f1, y, l});
                out.add(new float[] {f1, y, l + 64});
                out.add(new float[] {f, y, l + 64});
            }
        }
    }

    /** {@code RenderGlobal.renderStars}: same seed, same double math. */
    private static void stars(java.util.List<float[]> out) {
        Random random = new Random(10842L);
        for (int i = 0; i < 1500; i++) {
            double d0 = random.nextFloat() * 2.0F - 1.0F;
            double d1 = random.nextFloat() * 2.0F - 1.0F;
            double d2 = random.nextFloat() * 2.0F - 1.0F;
            double d3 = 0.15F + random.nextFloat() * 0.1F;
            double d4 = d0 * d0 + d1 * d1 + d2 * d2;
            if (d4 < 1.0 && d4 > 0.01) {
                d4 = 1.0 / Math.sqrt(d4);
                d0 *= d4;
                d1 *= d4;
                d2 *= d4;
                double d5 = d0 * 100.0;
                double d6 = d1 * 100.0;
                double d7 = d2 * 100.0;
                double d8 = Math.atan2(d0, d2);
                double d9 = Math.sin(d8);
                double d10 = Math.cos(d8);
                double d11 = Math.atan2(Math.sqrt(d0 * d0 + d2 * d2), d1);
                double d12 = Math.sin(d11);
                double d13 = Math.cos(d11);
                double d14 = random.nextDouble() * Math.PI * 2.0;
                double d15 = Math.sin(d14);
                double d16 = Math.cos(d14);
                for (int j = 0; j < 4; j++) {
                    double d18 = ((j & 2) - 1) * d3;
                    double d19 = ((j + 1 & 2) - 1) * d3;
                    double d21 = d18 * d16 - d19 * d15;
                    double d22 = d19 * d16 + d18 * d15;
                    double d23 = d22;
                    double d24 = d21 * d12;
                    double d25 = -d21 * d13;
                    double d26 = d25 * d9 - d23 * d10;
                    double d28 = d23 * d9 + d25 * d10;
                    out.add(new float[] {(float) (d5 + d26), (float) (d6 + d24), (float) (d7 + d28)});
                }
            }
        }
    }

    /** Static vertices (planes, stars, sun, moon), uploaded once. */
    public static float[] staticVertices() {
        return STATIC;
    }

    /** One sky draw: quads unless {@code fan}; vertices from the static buffer or
     * the frame's dynamic buffer; model is column-major. */
    public static final class Draw {
        public boolean dynamic;
        public boolean fan;
        public int first;
        public int count;
        public final float[] model = new float[16];
        public final float[] color = new float[4];
        public final float[] uv = new float[4]; // u offset, v offset, u scale, v scale
        public int texture;
        public int mode;
    }

    /** Everything the sky pipeline draws this frame, in vanilla's order. */
    public static final class Frame {
        public final Draw[] draws = new Draw[8];
        public int drawCount;
        public final float[] dynamic = new float[64 * FLOATS];
        public int dynamicVertices;
        public boolean valid;

        Frame() {
            for (int i = 0; i < draws.length; i++) {
                draws[i] = new Draw();
            }
        }

        Draw next() {
            Draw d = draws[drawCount++];
            d.dynamic = false;
            d.fan = false;
            identity(d.model);
            d.color[0] = d.color[1] = d.color[2] = d.color[3] = 1;
            d.uv[0] = d.uv[1] = 0;
            d.uv[2] = d.uv[3] = 1;
            d.texture = TEX_NONE;
            d.mode = MODE_FOG;
            return d;
        }

        int vertex(float x, float y, float z, float r, float g, float b, float a) {
            int o = dynamicVertices * FLOATS;
            dynamic[o] = x;
            dynamic[o + 1] = y;
            dynamic[o + 2] = z;
            dynamic[o + 3] = 0;
            dynamic[o + 4] = 0;
            dynamic[o + 5] = r;
            dynamic[o + 6] = g;
            dynamic[o + 7] = b;
            dynamic[o + 8] = a;
            return dynamicVertices++;
        }
    }

    private static final Frame FRAME = new Frame();
    /** Sky camera and fog captured at renderSky HEAD (projection x modelview). */
    public static final float[] MVP = new float[16];
    public static final float[] MV = new float[16];
    public static final float[] FOG = new float[8];
    public static int sunTexture;
    private static boolean logged;
    public static int moonTexture;
    private static final net.minecraft.util.ResourceLocation SUN =
            new net.minecraft.util.ResourceLocation("textures/environment/sun.png");
    private static final net.minecraft.util.ResourceLocation MOON =
            new net.minecraft.util.ResourceLocation("textures/environment/moon_phases.png");

    /** renderSky HEAD with the Java renderer presenting: record the sky in place
     * of vanilla's draws. Returns false (vanilla draws) when nothing was recorded. */
    public static boolean replace(float partialTicks, int pass) {
        float[] pj = com.rustvulkan.gl.GlState.projection();
        float[] mv = com.rustvulkan.gl.GlState.modelview();
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                MVP[c * 4 + r] = pj[r] * mv[c * 4] + pj[4 + r] * mv[c * 4 + 1]
                        + pj[8 + r] * mv[c * 4 + 2] + pj[12 + r] * mv[c * 4 + 3];
            }
        }
        System.arraycopy(mv, 0, MV, 0, 16);
        FogCapture.snapshot(FOG);
        Minecraft mc = Minecraft.getMinecraft();
        mc.getTextureManager().bindTexture(SUN);
        sunTexture = com.rustvulkan.gl.GlState.boundTexture(0);
        com.rustvulkan.javagpu.JavaTextures.captureAtEmission(sunTexture);
        mc.getTextureManager().bindTexture(MOON);
        moonTexture = com.rustvulkan.gl.GlState.boundTexture(0);
        com.rustvulkan.javagpu.JavaTextures.captureAtEmission(moonTexture);
        capture(partialTicks, pass);
        if (!logged) {
            logged = true;
            RustVulkanMod.LOGGER.info("java sky: replacing vanilla sky ({} draws, sun={} moon={})",
                    FRAME.drawCount, sunTexture, moonTexture);
        }
        return FRAME.valid;
    }

    /** Frame end: a sky is drawn only in a frame that recorded one. Without
     * this the overworld's last sky (dome, sun, the dark void box) kept
     * drawing in dimensions with no surface sky, such as the End. */
    public static void endFrame() {
        FRAME.valid = false;
    }

    public static Frame frame() {
        return FRAME;
    }

    /** {@code renderSky(partialTicks, pass)} for a surface world without a custom
     * sky renderer, recorded instead of drawn. Client thread. */
    public static void capture(float partialTicks, int pass) {
        Frame f = FRAME;
        f.drawCount = 0;
        f.dynamicVertices = 0;
        f.valid = false;
        Minecraft mc = Minecraft.getMinecraft();
        WorldClient world = mc.world;
        if (world == null || mc.getRenderViewEntity() == null) {
            return;
        }
        Vec3d sky = world.getSkyColor(mc.getRenderViewEntity(), partialTicks);
        float r = (float) sky.x;
        float g = (float) sky.y;
        float b = (float) sky.z;
        if (pass != 2) {
            float r3 = (r * 30.0F + g * 59.0F + b * 11.0F) / 100.0F;
            float g3 = (r * 30.0F + g * 70.0F) / 100.0F;
            float b3 = (r * 30.0F + b * 70.0F) / 100.0F;
            r = r3;
            g = g3;
            b = b3;
        }
        Draw upper = f.next();
        upper.first = UPPER_FIRST;
        upper.count = UPPER_COUNT;
        rgb(upper.color, r, g, b, 1);
        upper.mode = MODE_FOG;

        float angle = world.getCelestialAngle(partialTicks);
        float[] sunrise = world.provider.calcSunriseSunsetColors(angle, partialTicks);
        if (sunrise != null) {
            float[] m = upper.model.clone();
            identity(m);
            rotate(m, 90.0F, 1, 0, 0);
            rotate(m, MathHelper.sin(world.getCelestialAngleRadians(partialTicks)) < 0.0F ? 180.0F : 0.0F, 0, 0, 1);
            rotate(m, 90.0F, 0, 0, 1);
            float f6 = sunrise[0];
            float f7 = sunrise[1];
            float f8 = sunrise[2];
            if (pass != 2) {
                float f9 = (f6 * 30.0F + f7 * 59.0F + f8 * 11.0F) / 100.0F;
                float f10 = (f6 * 30.0F + f7 * 70.0F) / 100.0F;
                float f11 = (f6 * 30.0F + f8 * 70.0F) / 100.0F;
                f6 = f9;
                f7 = f10;
                f8 = f11;
            }
            Draw fan = f.next();
            fan.dynamic = true;
            fan.fan = true;
            fan.mode = MODE_ALPHA;
            System.arraycopy(m, 0, fan.model, 0, 16);
            fan.first = f.vertex(0, 100, 0, f6, f7, f8, sunrise[3]);
            for (int l = 0; l <= 16; l++) {
                float a = l * (float) (Math.PI * 2) / 16.0F;
                float s = MathHelper.sin(a);
                float c = MathHelper.cos(a);
                f.vertex(s * 120.0F, c * 120.0F, -c * 40.0F * sunrise[3], sunrise[0], sunrise[1], sunrise[2], 0.0F);
            }
            fan.count = 18;
        }

        float rain = 1.0F - world.getRainStrength(partialTicks);
        float[] celestial = new float[16];
        identity(celestial);
        rotate(celestial, -90.0F, 0, 1, 0);
        rotate(celestial, angle * 360.0F, 1, 0, 0);
        Draw sun = f.next();
        sun.first = SUN_FIRST;
        sun.count = 4;
        sun.texture = TEX_SUN;
        sun.mode = MODE_ADD;
        rgb(sun.color, 1, 1, 1, rain);
        System.arraycopy(celestial, 0, sun.model, 0, 16);

        int phase = world.getMoonPhase();
        int k = phase % 4;
        int i1 = phase / 4 % 2;
        Draw moon = f.next();
        moon.first = MOON_FIRST;
        moon.count = 4;
        moon.texture = TEX_MOON;
        moon.mode = MODE_ADD;
        rgb(moon.color, 1, 1, 1, rain);
        System.arraycopy(celestial, 0, moon.model, 0, 16);
        moon.uv[0] = (k + 0) / 4.0F;
        moon.uv[1] = (i1 + 0) / 2.0F;
        moon.uv[2] = 0.25F;
        moon.uv[3] = 0.5F;

        float starBrightness = world.getStarBrightness(partialTicks) * rain;
        if (starBrightness > 0.0F) {
            Draw stars = f.next();
            stars.first = STARS_FIRST;
            stars.count = STARS_COUNT;
            stars.mode = MODE_ADD;
            rgb(stars.color, starBrightness, starBrightness, starBrightness, starBrightness);
            System.arraycopy(celestial, 0, stars.model, 0, 16);
        }

        double below = mc.player.getPositionEyes(partialTicks).y - world.getHorizon();
        if (below < 0.0) {
            Draw lowerBox = f.next();
            lowerBox.first = LOWER_FIRST;
            lowerBox.count = LOWER_COUNT;
            lowerBox.mode = MODE_FOG;
            rgb(lowerBox.color, 0, 0, 0, 1);
            translate(lowerBox.model, 0, 12.0F, 0);
            Draw box = f.next();
            box.dynamic = true;
            box.mode = MODE_FOG;
            rgb(box.color, 0, 0, 0, 1);
            float top = -((float) (below + 65.0));
            float[][] q = {
                {-1, top, 1}, {1, top, 1}, {1, -1, 1}, {-1, -1, 1},
                {-1, -1, -1}, {1, -1, -1}, {1, top, -1}, {-1, top, -1},
                {1, -1, -1}, {1, -1, 1}, {1, top, 1}, {1, top, -1},
                {-1, top, -1}, {-1, top, 1}, {-1, -1, 1}, {-1, -1, -1},
                {-1, -1, -1}, {-1, -1, 1}, {1, -1, 1}, {1, -1, -1},
            };
            box.first = f.dynamicVertices;
            for (float[] p : q) {
                f.vertex(p[0], p[1], p[2], 1, 1, 1, 1);
            }
            box.count = q.length;
        }
        Draw lower = f.next();
        lower.first = LOWER_FIRST;
        lower.count = LOWER_COUNT;
        lower.mode = MODE_FOG;
        if (world.provider.isSkyColored()) {
            rgb(lower.color, r * 0.2F + 0.04F, g * 0.2F + 0.04F, b * 0.6F + 0.1F, 1);
        } else {
            rgb(lower.color, r, g, b, 1);
        }
        translate(lower.model, 0, -((float) (below - 16.0)), 0);
        f.valid = true;
    }

    private static void rgb(float[] out, float r, float g, float b, float a) {
        out[0] = r;
        out[1] = g;
        out[2] = b;
        out[3] = a;
    }

    private static void identity(float[] m) {
        java.util.Arrays.fill(m, 0);
        m[0] = m[5] = m[10] = m[15] = 1;
    }

    private static void translate(float[] m, float x, float y, float z) {
        for (int r = 0; r < 4; r++) {
            m[12 + r] += m[r] * x + m[4 + r] * y + m[8 + r] * z;
        }
    }

    /** {@code GlStateManager.rotate}: m = m * R(angle, axis), column-major. */
    private static void rotate(float[] m, float degrees, float x, float y, float z) {
        if (degrees == 0) {
            return;
        }
        double rad = Math.toRadians(degrees);
        float c = (float) Math.cos(rad);
        float s = (float) Math.sin(rad);
        float t = 1 - c;
        float[] r = {
            t * x * x + c, t * x * y + s * z, t * x * z - s * y, 0,
            t * x * y - s * z, t * y * y + c, t * y * z + s * x, 0,
            t * x * z + s * y, t * y * z - s * x, t * z * z + c, 0,
            0, 0, 0, 1,
        };
        float[] out = new float[16];
        for (int col = 0; col < 4; col++) {
            for (int row = 0; row < 4; row++) {
                out[col * 4 + row] = m[row] * r[col * 4] + m[4 + row] * r[col * 4 + 1]
                        + m[8 + row] * r[col * 4 + 2] + m[12 + row] * r[col * 4 + 3];
            }
        }
        System.arraycopy(out, 0, m, 0, 16);
    }
}
