/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.util.math.MathHelper;
import net.minecraft.util.math.Vec3d;

/**
 * Vanilla's clouds ({@code RenderGlobal.renderClouds} / {@code renderCloudsFancy})
 * for the Java renderer: the same quads, UVs and colours from the same world
 * values, recorded instead of drawn. Fancy clouds keep vanilla's two passes
 * (depth-only, then colour where depth is equal); the {@code scale(12, 1, 12)}
 * is baked into the positions. Vertex layout: x y z u v r g b a.
 */
public final class JavaClouds {
    public static final int FLOATS = 9;
    /** Fancy: 64 cells x (top, bottom, 32 sides) quads. */
    public static final int MAX_VERTICES = 64 * 34 * 4;

    public static final float[] VERTICES = new float[MAX_VERTICES * FLOATS];
    public static int vertexCount;
    public static boolean fancy;
    public static boolean valid;
    /** Recorded before the solid layer (camera below the clouds). */
    public static boolean beforeTerrain;
    public static final float[] MVP = new float[16];
    public static final float[] MV = new float[16];
    public static final float[] FOG = new float[8];
    public static int texture;
    private static boolean logged;
    private static final net.minecraft.util.ResourceLocation CLOUDS =
            new net.minecraft.util.ResourceLocation("textures/environment/clouds.png");

    private JavaClouds() {
    }

    /** Frame start: nothing to draw until renderClouds records this frame. */
    public static void beginFrame() {
        valid = false;
    }

    /** renderClouds HEAD (after Forge's custom cloud renderer declined), surface
     * world, Java renderer presenting. Returns true when vanilla's draw may be
     * cancelled. */
    public static boolean replace(float partialTicks, int pass, double x, double y, double z, int cloudTicks,
            boolean beforeTerrainLayers) {
        beforeTerrain = beforeTerrainLayers;
        Minecraft mc = Minecraft.getMinecraft();
        WorldClient world = mc.world;
        if (world == null) {
            return false;
        }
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
        mc.getTextureManager().bindTexture(CLOUDS);
        texture = com.rustvulkan.gl.GlState.boundTexture(0);
        com.rustvulkan.javagpu.JavaTextures.captureAtEmission(texture);
        vertexCount = 0;
        Vec3d colour = world.getCloudColour(partialTicks);
        float r = (float) colour.x;
        float g = (float) colour.y;
        float b = (float) colour.z;
        if (pass != 2) {
            float r3 = (r * 30.0F + g * 59.0F + b * 11.0F) / 100.0F;
            float g3 = (r * 30.0F + g * 70.0F) / 100.0F;
            float b3 = (r * 30.0F + b * 70.0F) / 100.0F;
            r = r3;
            g = g3;
            b = b3;
        }
        fancy = mc.gameSettings.shouldRenderClouds() == 2;
        if (fancy) {
            fancy(partialTicks, x, y, z, cloudTicks, world, r, g, b);
        } else {
            fast(partialTicks, x, y, z, cloudTicks, world, r, g, b);
        }
        valid = true;
        if (!logged) {
            logged = true;
            RustVulkanMod.LOGGER.info("java clouds: replacing vanilla clouds (fancy={}, {} vertices)", fancy, vertexCount);
        }
        return true;
    }

    private static void v(float x, float y, float z, float u, float vv, float r, float g, float b, float a) {
        int o = vertexCount * FLOATS;
        VERTICES[o] = x;
        VERTICES[o + 1] = y;
        VERTICES[o + 2] = z;
        VERTICES[o + 3] = u;
        VERTICES[o + 4] = vv;
        VERTICES[o + 5] = r;
        VERTICES[o + 6] = g;
        VERTICES[o + 7] = b;
        VERTICES[o + 8] = a;
        vertexCount++;
    }

    private static void fast(float partialTicks, double x, double y, double z, int cloudTicks, WorldClient world,
            float r, float g, float b) {
        double d2 = cloudTicks + partialTicks;
        double d0 = x + d2 * 0.03F;
        double d1 = z;
        int k = MathHelper.floor(d0 / 2048.0);
        int l = MathHelper.floor(d1 / 2048.0);
        d0 -= k * 2048;
        d1 -= l * 2048;
        float f6 = world.provider.getCloudHeight() - (float) y + 0.33F;
        float f7 = (float) (d0 * 4.8828125E-4);
        float f8 = (float) (d1 * 4.8828125E-4);
        float s = 4.8828125E-4F;
        for (int i1 = -256; i1 < 256; i1 += 32) {
            for (int j1 = -256; j1 < 256; j1 += 32) {
                v(i1, f6, j1 + 32, i1 * s + f7, (j1 + 32) * s + f8, r, g, b, 0.8F);
                v(i1 + 32, f6, j1 + 32, (i1 + 32) * s + f7, (j1 + 32) * s + f8, r, g, b, 0.8F);
                v(i1 + 32, f6, j1, (i1 + 32) * s + f7, j1 * s + f8, r, g, b, 0.8F);
                v(i1, f6, j1, i1 * s + f7, j1 * s + f8, r, g, b, 0.8F);
            }
        }
    }

    private static void fancy(float partialTicks, double x, double y, double z, int cloudTicks, WorldClient world,
            float f3, float f4, float f5) {
        double d0 = cloudTicks + partialTicks;
        double d1 = (x + d0 * 0.03F) / 12.0;
        double d2 = z / 12.0 + 0.33F;
        float f2 = world.provider.getCloudHeight() - (float) y + 0.33F;
        int i = MathHelper.floor(d1 / 2048.0);
        int j = MathHelper.floor(d2 / 2048.0);
        d1 -= i * 2048;
        d2 -= j * 2048;
        float f25 = f3 * 0.9F;
        float f26 = f4 * 0.9F;
        float f27 = f5 * 0.9F;
        float f9 = f3 * 0.7F;
        float f10 = f4 * 0.7F;
        float f11 = f5 * 0.7F;
        float f12 = f3 * 0.8F;
        float f13 = f4 * 0.8F;
        float f14 = f5 * 0.8F;
        float t = 0.00390625F;
        float f16 = MathHelper.floor(d1) * t;
        float f17 = MathHelper.floor(d2) * t;
        float f18 = (float) (d1 - MathHelper.floor(d1));
        float f19 = (float) (d2 - MathHelper.floor(d2));
        float e = 9.765625E-4F;
        for (int j1 = -3; j1 <= 4; j1++) {
            for (int k1 = -3; k1 <= 4; k1++) {
                float f21 = j1 * 8;
                float f22 = k1 * 8;
                float f23 = f21 - f18;
                float f24 = f22 - f19;
                if (f2 > -5.0F) {
                    q(f23, f2, f24 + 8, f21 * t + f16, (f22 + 8) * t + f17, f9, f10, f11);
                    q(f23 + 8, f2, f24 + 8, (f21 + 8) * t + f16, (f22 + 8) * t + f17, f9, f10, f11);
                    q(f23 + 8, f2, f24, (f21 + 8) * t + f16, f22 * t + f17, f9, f10, f11);
                    q(f23, f2, f24, f21 * t + f16, f22 * t + f17, f9, f10, f11);
                }
                if (f2 <= 5.0F) {
                    float top = f2 + 4.0F - e;
                    q(f23, top, f24 + 8, f21 * t + f16, (f22 + 8) * t + f17, f3, f4, f5);
                    q(f23 + 8, top, f24 + 8, (f21 + 8) * t + f16, (f22 + 8) * t + f17, f3, f4, f5);
                    q(f23 + 8, top, f24, (f21 + 8) * t + f16, f22 * t + f17, f3, f4, f5);
                    q(f23, top, f24, f21 * t + f16, f22 * t + f17, f3, f4, f5);
                }
                if (j1 > -1) {
                    for (int l1 = 0; l1 < 8; l1++) {
                        float px = f23 + l1;
                        float u = (f21 + l1 + 0.5F) * t + f16;
                        q(px, f2, f24 + 8, u, (f22 + 8) * t + f17, f25, f26, f27);
                        q(px, f2 + 4, f24 + 8, u, (f22 + 8) * t + f17, f25, f26, f27);
                        q(px, f2 + 4, f24, u, f22 * t + f17, f25, f26, f27);
                        q(px, f2, f24, u, f22 * t + f17, f25, f26, f27);
                    }
                }
                if (j1 <= 1) {
                    for (int i2 = 0; i2 < 8; i2++) {
                        float px = f23 + i2 + 1.0F - e;
                        float u = (f21 + i2 + 0.5F) * t + f16;
                        q(px, f2, f24 + 8, u, (f22 + 8) * t + f17, f25, f26, f27);
                        q(px, f2 + 4, f24 + 8, u, (f22 + 8) * t + f17, f25, f26, f27);
                        q(px, f2 + 4, f24, u, f22 * t + f17, f25, f26, f27);
                        q(px, f2, f24, u, f22 * t + f17, f25, f26, f27);
                    }
                }
                if (k1 > -1) {
                    for (int j2 = 0; j2 < 8; j2++) {
                        float pz = f24 + j2;
                        float vv = (f22 + j2 + 0.5F) * t + f17;
                        q(f23, f2 + 4, pz, f21 * t + f16, vv, f12, f13, f14);
                        q(f23 + 8, f2 + 4, pz, (f21 + 8) * t + f16, vv, f12, f13, f14);
                        q(f23 + 8, f2, pz, (f21 + 8) * t + f16, vv, f12, f13, f14);
                        q(f23, f2, pz, f21 * t + f16, vv, f12, f13, f14);
                    }
                }
                if (k1 <= 1) {
                    for (int k2 = 0; k2 < 8; k2++) {
                        float pz = f24 + k2 + 1.0F - e;
                        float vv = (f22 + k2 + 0.5F) * t + f17;
                        q(f23, f2 + 4, pz, f21 * t + f16, vv, f12, f13, f14);
                        q(f23 + 8, f2 + 4, pz, (f21 + 8) * t + f16, vv, f12, f13, f14);
                        q(f23 + 8, f2, pz, (f21 + 8) * t + f16, vv, f12, f13, f14);
                        q(f23, f2, pz, f21 * t + f16, vv, f12, f13, f14);
                    }
                }
            }
        }
    }

    /** One fancy vertex: vanilla's scale(12, 1, 12) applied to x and z. */
    private static void q(float x, float y, float z, float u, float vv, float r, float g, float b) {
        v(x * 12.0F, y, z * 12.0F, u, vv, r, g, b, 0.8F);
    }
}
