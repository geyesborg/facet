/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.javagpu;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import net.minecraft.client.renderer.chunk.JavaMesher;
import net.minecraft.util.math.MathHelper;
import net.minecraft.world.ColorizerFoliage;
import net.minecraft.world.ColorizerGrass;
import net.minecraft.world.biome.Biome;

/**
 * Host-side lookup tables consumed by mesh_replay_gpu.wgsl. Several tables
 * exist specifically to preserve Java/vanilla rounding: fluid division,
 * atan2's approximations, the float-double-float block-offset chain, and
 * signed/unsigned normal decode division. They are raw bit words even though
 * the shader declares the buffer as f32; colour entries are bitcast there.
 */
public final class GpuMeshLuts {
    public static final int LUT_SIN_BASE = 4096;
    public static final int SLOPE_HALF = 60;
    public static final int SLOPE_SPAN = (2 * SLOPE_HALF + 1) * (2 * SLOPE_HALF + 1);
    public static final int LUT_SLOPE_BASE = LUT_SIN_BASE + 65536;
    public static final int LUT_SPRITE_BASE = LUT_SLOPE_BASE + 2 * SLOPE_SPAN;
    public static final int FLUID_HEIGHT_CATEGORIES = 18;
    public static final int FLUID_HEIGHT_ENTRIES = FLUID_HEIGHT_CATEGORIES * FLUID_HEIGHT_CATEGORIES
            * FLUID_HEIGHT_CATEGORIES * FLUID_HEIGHT_CATEGORIES;
    public static final int LUT_FLUID_HEIGHT_BASE = LUT_SPRITE_BASE + 20;
    public static final int LUT_OFFSET_BASE = LUT_FLUID_HEIGHT_BASE + FLUID_HEIGHT_ENTRIES;
    public static final int LUT_BIOME_BASE = LUT_OFFSET_BASE + 32;
    public static final int LUT_GRASS_BASE = LUT_BIOME_BASE + 256 * 4;
    public static final int LUT_FOLIAGE_BASE = LUT_GRASS_BASE + 65536;
    public static final int LUT_NORM_UBYTE_BASE = LUT_FOLIAGE_BASE + 65536;
    public static final int LUT_NORM_SBYTE_BASE = LUT_NORM_UBYTE_BASE + 256;
    public static final int LUT_NORM_USHORT_BASE = LUT_NORM_SBYTE_BASE + 256;
    public static final int LUT_NORM_SSHORT_BASE = LUT_NORM_USHORT_BASE + 65536;
    public static final int LUT_WORDS = LUT_NORM_SSHORT_BASE + 65536;

    private GpuMeshLuts() {
    }

    public static final class Packed {
        public final int[] lw = new int[LUT_WORDS];
        public final int[] lwao = new int[125 * 8];

        private Packed() {
            float[] weights = JavaMesher.latticeWeights();
            for (int i = 0; i < weights.length; i++) {
                lw[i] = Float.floatToRawIntBits(weights[i]);
            }
            byte[] ao = JavaMesher.latticeAoIndices();
            for (int i = 0; i < ao.length; i++) {
                lwao[i] = ao[i] & 0xff;
            }
        }
    }

    public static Packed build() {
        Packed out = new Packed();
        int[] lw = out.lw;

        for (int i = 0; i < 65536; i++) {
            lw[LUT_SIN_BASE + i] = Float.floatToRawIntBits(
                    (float) Math.sin((double) i * (Math.PI * 2.0) / 65536.0));
        }
        int slope = LUT_SLOPE_BASE;
        for (int downward = 0; downward < 2; downward++) {
            for (int dx = -SLOPE_HALF; dx <= SLOPE_HALF; dx++) {
                for (int dz = -SLOPE_HALF; dz <= SLOPE_HALF; dz++) {
                    lw[slope++] = Float.floatToRawIntBits(slopeEntry(dx, dz, downward != 0));
                }
            }
        }

        float[][] sprites = JavaMesher.fluidSpriteUvs();
        int at = LUT_SPRITE_BASE;
        for (float[] sprite : sprites) {
            for (float v : sprite) {
                lw[at++] = Float.floatToRawIntBits(v);
            }
        }

        buildFluidHeightClosure(lw);
        buildOffsetTables(lw);
        buildBiomeTable(lw);
        copyColormap(colorBuffer(ColorizerGrass.class, "grass"), lw, LUT_GRASS_BASE);
        copyColormap(colorBuffer(ColorizerFoliage.class, "foliage"), lw, LUT_FOLIAGE_BASE);

        for (int n = 0; n < 256; n++) {
            lw[LUT_NORM_UBYTE_BASE + n] = Float.floatToRawIntBits((float) n / 255.0f);
            lw[LUT_NORM_SBYTE_BASE + n] = Float.floatToRawIntBits((float) (byte) n / 127.0f);
        }
        for (int n = 0; n < 65536; n++) {
            lw[LUT_NORM_USHORT_BASE + n] = Float.floatToRawIntBits((float) n / 65535.0f);
            lw[LUT_NORM_SSHORT_BASE + n] = Float.floatToRawIntBits((float) (short) n / 32767.0f);
        }
        return out;
    }

    private static void buildFluidHeightClosure(int[] lw) {
        for (int encoded = 0; encoded < FLUID_HEIGHT_ENTRIES; encoded++) {
            int v = encoded;
            int count = 0;
            float sum = 0.0f;
            for (int j = 0; j < 4; j++) {
                int cat = v % FLUID_HEIGHT_CATEGORIES;
                v /= FLUID_HEIGHT_CATEGORIES;
                if (cat == 1) {
                    sum += 1.0f;
                    count++;
                } else if (cat >= 2) {
                    int k = cat - 2;
                    int m = k >= 8 ? 0 : k;
                    float percent = (float) (m + 1) / 9.0f;
                    if (k >= 8 || k == 0) {
                        sum += percent * 10.0f;
                        count += 10;
                    }
                    sum += percent;
                    count++;
                }
            }
            float height = count == 0 ? 0.0f : 1.0f - sum / (float) count;
            lw[LUT_FLUID_HEIGHT_BASE + encoded] = Float.floatToRawIntBits(height);
        }
    }

    private static void buildOffsetTables(int[] lw) {
        for (int n = 0; n < 16; n++) {
            float d = (float) n / 15.0f;
            lw[LUT_OFFSET_BASE + n] = Float.floatToRawIntBits((float) (((double) d - 0.5d) * 0.5d));
        }
        for (int n = 0; n < 16; n++) {
            float d = (float) n / 15.0f;
            lw[LUT_OFFSET_BASE + 16 + n] = Float.floatToRawIntBits((float) (((double) d - 1.0d) * 0.2d));
        }
    }

    private static void buildBiomeTable(int[] lw) {
        for (int id = 0; id < 256; id++) {
            Biome biome = Biome.getBiomeForId(id);
            float temperature = biome == null ? 0.5f : biome.getDefaultTemperature();
            float rainfall = biome == null ? 0.5f : biome.getRainfall();
            int water = biome == null ? 0xffffff : biome.getWaterColor();
            int base = LUT_BIOME_BASE + id * 4;
            lw[base] = Float.floatToRawIntBits(temperature);
            lw[base + 1] = Float.floatToRawIntBits(rainfall);
            lw[base + 2] = water & 0xffffff;
            lw[base + 3] = 0;
        }
    }

    private static void copyColormap(int[] colors, int[] lw, int base) {
        int count = Math.min(colors.length, 65536);
        for (int i = 0; i < count; i++) {
            lw[base + i] = colors[i] & 0xffffff;
        }
    }

    /** Reads vanilla's live colormap array regardless of its obfuscated field
     * name. Resource packs and mods that replaced the colorizer are therefore
     * represented exactly. */
    private static int[] colorBuffer(Class<?> owner, String name) {
        for (Field field : owner.getDeclaredFields()) {
            if (field.getType() == int[].class && Modifier.isStatic(field.getModifiers())) {
                try {
                    field.setAccessible(true);
                    int[] value = (int[]) field.get(null);
                    if (value != null && value.length >= 65536) {
                        return value;
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        throw new IllegalStateException("unable to read live " + name + " colormap");
    }

    private static float slopeEntry(int dx, int dz, boolean downward) {
        if (dx == 0 && dz == 0) {
            return -1000.0f;
        }
        double x = dx;
        double y = 0.0;
        double z = dz;
        if (downward) {
            double[] n = norm3(x, y, z);
            x = n[0];
            y = n[1] - 6.0;
            z = n[2];
        }
        double[] n = norm3(x, y, z);
        if (n[0] == 0.0 && n[2] == 0.0) {
            return -1000.0f;
        }
        return (float) MathHelper.atan2(n[2], n[0]) - (float) (Math.PI / 2.0);
    }

    /** Vec3d.normalize exactly: the overloaded MathHelper.sqrt(double) returns
     * a widened float, which is one of the rounding boundaries the harness
     * encoded into this host table. */
    private static double[] norm3(double x, double y, double z) {
        double length = MathHelper.sqrt(x * x + y * y + z * z);
        if (length < 1.0e-4) {
            return new double[]{0.0, 0.0, 0.0};
        }
        return new double[]{x / length, y / length, z / length};
    }
}
