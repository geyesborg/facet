/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.ParticlePipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.util.ResourceLocation;

/**
 * Java-renderer precipitation: a direct port of the Rust renderer's
 * weather.rs quad generation, which itself reproduces vanilla's
 * EntityRenderer.renderRainSnow bit-for-bit — the per-column
 * java.util.Random drift, the radial quad extents (NaN at the grid centre,
 * skipped in both), inverted V scrolling and snow's combined-light
 * brightening. Java stays authoritative for the world queries: the column
 * grid arrives already resolved from EntityCapture.weather, the same data
 * the wire feed ships. Positions bake worldPos - eye like the other Java
 * paths; the pipeline's camera matrix applies the view rotation.
 */
public final class JavaWeather {
    private static final ResourceLocation RAIN =
            new ResourceLocation("textures/environment/rain.png");
    private static final ResourceLocation SNOW =
            new ResourceLocation("textures/environment/snow.png");

    private static ParticlePipeline pipeline;
    private static double viewX, viewY, viewZ;
    private static int rainTexture, snowTexture;
    private static int columns;

    private JavaWeather() {
    }

    public static void attach(ParticlePipeline target) {
        pipeline = target;
    }

    public static boolean active() {
        return pipeline != null && JavaTerrain.enabled();
    }

    public static int columns() {
        return columns;
    }

    public static void beginFrame(float[] proj, float[] mv, float[] fog, double x, double y, double z) {
        viewX = x;
        viewY = y;
        viewZ = z;
        columns = 0;
        ParticlePipeline target = pipeline;
        if (target != null) {
            target.beginFrame(mv, proj, fog);
        }
    }

    /** JavaTerrain.draw: precipitation composites after particles, where
     * vanilla's pass sits — depth-tested, not written, alpha-blended. */
    public static void draw(java.lang.foreign.MemorySegment pass, java.lang.foreign.MemorySegment lightView) {
        ParticlePipeline target = pipeline;
        if (target != null) {
            target.draw(pass, lightView);
        }
    }

    /** rain.png/snow.png resolve lazily exactly like the shadow texture: the
     * vanilla bind inside the cancelled pass never happens in GL-less mode. */
    private static int texture(ResourceLocation location, int previous) {
        if (previous != 0) {
            return previous;
        }
        Minecraft.getMinecraft().getTextureManager().bindTexture(location);
        int id = com.rustvulkan.gl.GlState.boundTexture(0);
        com.rustvulkan.javagpu.JavaTextures.captureRebinding(id, 0);
        return id;
    }

    /** EntityCapture.weather: one frame of precipitation. The column packing
     * is the wire layout — class | topY<<2 | sky<<12 | block<<20, sky/block
     * already scaled lightmap coords (0..240 step 16). */
    public static void capture(float strength, float partialTicks, int ticks, int radius,
            int camX, int camY, int camZ, double curX, double curZ, int[] grid) {
        ParticlePipeline target = pipeline;
        if (target == null || !JavaTerrain.enabled()) {
            return;
        }
        rainTexture = texture(RAIN, rainTexture);
        snowTexture = texture(SNOW, snowTexture);
        int span = radius * 2 + 1;
        for (int index = 0; index < grid.length; index++) {
            int column = grid[index];
            int cls = column & 3;
            if (cls == 0) {
                continue;
            }
            int k1 = camZ - radius + index / span;
            int l1 = camX - radius + index % span;
            int j2 = (column >> 2) & 0x3FF;
            int k2 = Math.max(camY - radius, j2);
            int l2 = Math.max(camY + radius, j2);
            if (k2 == l2) {
                continue;
            }
            // Vanilla's radial table degenerates to NaN at dx = dz = 0; those
            // quads draw nothing there, so they are skipped here.
            float f = l1 - camX, f1 = k1 - camZ;
            float f2 = (float) Math.sqrt(f * f + f1 * f1);
            if (f2 == 0.0) {
                continue;
            }
            double d3 = (-f1 / f2) * 0.5;
            double d4 = (f / f2) * 0.5;
            JavaRandom random = new JavaRandom(columnSeed(l1, k1));
            int sky = (column >> 12) & 0xFF, block = (column >> 20) & 0xFF;
            double x0 = l1 + 0.5 - d3, x1 = l1 + 0.5 + d3;
            double z0 = k1 + 0.5 - d4, z1 = k1 + 0.5 + d4;
            double y0 = k2, y1 = l2;
            columns++;
            if (cls == 2) {
                emitSnow(target, random, strength, partialTicks, ticks, curX, curZ, radius,
                        l1, k1, x0, x1, y0, y1, z0, z1, sky, block);
            } else {
                emitRain(target, random, strength, partialTicks, ticks, curX, curZ, radius,
                        l1, k1, x0, x1, y0, y1, z0, z1, sky, block);
            }
        }
    }

    private static void emitRain(ParticlePipeline target, JavaRandom random, float strength,
            float partialTicks, int ticks, double curX, double curZ, int radius, int l1, int k1,
            double x0, double x1, double y0, double y1, double z0, double z1, int sky, int block) {
        int hash = ticks + l1 * l1 * 3121 + l1 * 45238971 + k1 * k1 * 418711 + k1 * 13761 & 31;
        double d5 = -((double) hash + partialTicks) / 32.0 * (3.0 + random.nextDouble());
        double d6 = l1 + 0.5 - curX, d7 = k1 + 0.5 - curZ;
        double f3 = Math.sqrt(d6 * d6 + d7 * d7) / radius;
        float a = alpha((1.0 - f3 * f3) * 0.5 + 0.5, strength);
        // Vanilla's inverted V: verts at y=l2 sample k2*0.25+d5.
        double vTop = y0 * 0.25 + d5, vBot = y1 * 0.25 + d5;
        quad(target, rainTexture, x0, x1, y0, y1, z0, z1, 0.0, 1.0, vTop, vBot, a, block, sky);
    }

    private static void emitSnow(ParticlePipeline target, JavaRandom random, float strength,
            float partialTicks, int ticks, double curX, double curZ, int radius, int l1, int k1,
            double x0, double x1, double y0, double y1, double z0, double z1, int sky, int block) {
        float f1 = ticks + partialTicks;
        double d8 = -(((ticks & 511) + partialTicks) / 512.0);
        double d9 = random.nextDouble() + (double) f1 * 0.01 * (float) random.nextGaussian();
        double d10 = random.nextDouble() + (double) (f1 * (float) random.nextGaussian()) * 0.001;
        double d11 = l1 + 0.5 - curX, d12 = k1 + 0.5 - curZ;
        double f6 = Math.sqrt(d11 * d11 + d12 * d12) / radius;
        float a = alpha((1.0 - f6 * f6) * 0.3 + 0.5, strength);
        // Snow brightening: (combined*3 + 0xF000F0)/4, packed-int wraparound.
        int combined = (sky << 16) | block;
        int i4 = (combined * 3 + 0xF000F0) / 4;
        float lu = i4 & 0xFFFF, lv = i4 >> 16;
        double vTop = y0 * 0.25 + d8 + d10, vBot = y1 * 0.25 + d8 + d10;
        quad(target, snowTexture, x0, x1, y0, y1, z0, z1, d9, 1.0 + d9, vTop, vBot, a, lu, lv);
    }

    /** Vertex alpha quantized to a byte like BufferBuilder.color. */
    private static float alpha(double base, float strength) {
        return (int) (base * strength * 255.0) / 255.0f;
    }

    private static void quad(ParticlePipeline target, int texture,
            double x0, double x1, double y0, double y1, double z0, double z1,
            double u0, double u1, double vTop, double vBot, float a, float lu, float lv) {
        vertex(target, texture, x0, y1, z0, u0, vTop, a, lu, lv);
        vertex(target, texture, x1, y1, z1, u1, vTop, a, lu, lv);
        vertex(target, texture, x1, y0, z1, u1, vBot, a, lu, lv);
        vertex(target, texture, x0, y1, z0, u0, vTop, a, lu, lv);
        vertex(target, texture, x1, y0, z1, u1, vBot, a, lu, lv);
        vertex(target, texture, x0, y0, z1, u0, vBot, a, lu, lv);
    }

    private static void vertex(ParticlePipeline target, int texture, double x, double y, double z,
            double u, double v, float a, float lu, float lv) {
        target.vertex(texture, (float) (x - viewX), (float) (y - viewY), (float) (z - viewZ),
                (float) u, (float) v, 1.0f, 1.0f, 1.0f, a, lu, lv);
    }

    /** The column's seed, with Java's + binding tighter than ^. */
    private static int columnSeed(int l1, int k1) {
        return l1 * l1 * 3121 + l1 * 45238971 ^ k1 * k1 * 418711 + k1 * 13761;
    }

    /** java.util.Random, seeded per column. nextGaussian keeps its cached
     * second value so the two calls per snow column consume the same uniforms. */
    private static final class JavaRandom {
        private long seed;
        private boolean haveNextGaussian;
        private double nextGaussian;

        JavaRandom(int seed) {
            this.seed = (seed ^ 0x5DEECE66DL) & 0xFFFFFFFFFFFFL;
        }

        int next(int bits) {
            seed = (seed * 0x5DEECE66DL + 0xBL) & 0xFFFFFFFFFFFFL;
            return (int) (seed >>> (48 - bits));
        }

        double nextDouble() {
            return (((long) next(26) << 27) + next(27)) * (1.0 / 9007199254740992.0);
        }

        double nextGaussian() {
            if (haveNextGaussian) {
                haveNextGaussian = false;
                return nextGaussian;
            }
            while (true) {
                double v1 = 2.0 * nextDouble() - 1.0;
                double v2 = 2.0 * nextDouble() - 1.0;
                double s = v1 * v1 + v2 * v2;
                if (s < 1.0 && s != 0.0) {
                    double mult = Math.sqrt(-2.0 * Math.log(s) / s);
                    nextGaussian = v2 * mult;
                    haveNextGaussian = true;
                    return v1 * mult;
                }
            }
        }
    }
}
