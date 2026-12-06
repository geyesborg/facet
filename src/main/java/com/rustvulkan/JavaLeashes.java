/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.ParticlePipeline;

/**
 * Java-renderer leashes: a port of the Rust renderer's entity_leash.rs
 * catenary tessellation, which reproduces vanilla's RenderLiving.renderLeash
 * exactly — two 24-segment ribbons interpolated linearly in x/z and on
 * (t²+t)/2 in y with the (24-j)/18 + 0.125 neck-to-hand ramp, alternating
 * bright/dark brown segments, corner offsets per ribbon. Java keeps the
 * endpoint resolution (NativeLeash's verbatim vanilla math) and the entity's
 * brightness; the strips expand into the particle pipeline against a
 * synthetic 1x1 white, vertex colours carrying the stripes exactly like the
 * untextured fixed-function original.
 */
public final class JavaLeashes {
    /** Synthetic 1x1 white in JavaTextures — the untextured binding. */
    public static final int WHITE_KEY = Integer.MIN_VALUE + 2;

    private static final int MAX = 64;
    private static final double[][] holder = new double[MAX][3];
    private static final double[][] neck = new double[MAX][3];
    private static final float[][] light = new float[MAX][2];
    private static int count;
    private static ParticlePipeline pipeline;
    private static double viewX, viewY, viewZ;

    private JavaLeashes() {
    }

    public static void attach(ParticlePipeline target) {
        pipeline = target;
    }

    public static boolean active() {
        return pipeline != null && JavaTerrain.enabled();
    }

    public static void beginFrame(double x, double y, double z) {
        viewX = x;
        viewY = y;
        viewZ = z;
        count = 0;
        uploadWhite();
    }

    private static boolean whiteUploaded;

    private static void uploadWhite() {
        if (!whiteUploaded) {
            whiteUploaded = true;
            java.nio.ByteBuffer pixel = java.nio.ByteBuffer.allocateDirect(4);
            pixel.put(new byte[] {(byte) 255, (byte) 255, (byte) 255, (byte) 255}).flip();
            com.rustvulkan.javagpu.JavaTextures.putPixels(WHITE_KEY, 1, 1, pixel);
        }
    }

    /** NativeLeash.emit: one leash for this frame, endpoints world space.
     * Expansion is deferred to {@link #flush}: the particle pipeline's
     * beginFrame resets its vertex buffer at draw time, after the entity
     * pass, so vertices written during entity rendering would be wiped. */
    public static void capture(double hx, double hy, double hz,
            double nx, double ny, double nz, int lightmap) {
        if (pipeline == null || count >= MAX) {
            return;
        }
        holder[count][0] = hx;
        holder[count][1] = hy;
        holder[count][2] = hz;
        neck[count][0] = nx;
        neck[count][1] = ny;
        neck[count][2] = nz;
        light[count][0] = lightmap & 65535;
        light[count][1] = lightmap >>> 16;
        count++;
    }

    /** JavaParticles.draw, after the pipeline's beginFrame: expands all
     * captured leashes — same vertex layout, blend and depth state as
     * vanilla's untextured strips (no depth write, no cull, fogged). */
    public static void flush() {
        ParticlePipeline target = pipeline;
        if (target == null) {
            count = 0;
            return;
        }
        for (int i = 0; i < count; i++) {
            expand(target, holder[i], neck[i], light[i][0], light[i][1]);
        }
        count = 0;
    }

    private static void expand(ParticlePipeline target, double[] hold, double[] nk, float lu, float lv) {
        float dx = (float) (hold[0] - nk[0]);
        float dy = (float) (hold[1] - nk[1]);
        float dz = (float) (hold[2] - nk[2]);
        float bx = (float) (nk[0] - viewX);
        float by = (float) (nk[1] - viewY);
        float bz = (float) (nk[2] - viewZ);
        for (int top = 0; top < 2; top++) {
            for (int j = 0; j < 24; j++) {
                // BufferBuilder's float-to-byte colour truncation, both tones.
                boolean bright = (j & 1) != 0;
                float r = (bright ? 0.5f : 0.35f) * 255;
                float g = (bright ? 0.4f : 0.28f) * 255;
                float b = (bright ? 0.3f : 0.21f) * 255;
                float cr = (int) r / 255.0f, cg = (int) g / 255.0f, cb = (int) b / 255.0f;
                float[] v0 = at(top == 1, j, false, dx, dy, dz);
                float[] v1 = at(top == 1, j, true, dx, dy, dz);
                float[] v2 = at(top == 1, j + 1, true, dx, dy, dz);
                float[] v3 = at(top == 1, j + 1, false, dx, dy, dz);
                vertex(target, bx, by, bz, v0, cr, cg, cb, lu, lv);
                vertex(target, bx, by, bz, v1, cr, cg, cb, lu, lv);
                vertex(target, bx, by, bz, v2, cr, cg, cb, lu, lv);
                vertex(target, bx, by, bz, v0, cr, cg, cb, lu, lv);
                vertex(target, bx, by, bz, v2, cr, cg, cb, lu, lv);
                vertex(target, bx, by, bz, v3, cr, cg, cb, lu, lv);
            }
        }
    }

    /** One strip corner, neck-relative: vanilla's interpolation exactly. */
    private static float[] at(boolean top, int j, boolean corner, float dx, float dy, float dz) {
        float t = j / 24.0f;
        float y = dy * (t * t + t) * 0.5f + (24.0f - j) / 18.0f + 0.125f;
        float x = dx * t, z = dz * t;
        if (!top && corner) {
            x += 0.025f;
            y += 0.025f;
        } else if (top && !corner) {
            y += 0.025f;
        } else if (top && corner) {
            x += 0.025f;
            z += 0.025f;
        }
        return new float[] {x, y, z};
    }

    private static void vertex(ParticlePipeline target, float bx, float by, float bz, float[] v,
            float r, float g, float b, float lu, float lv) {
        target.vertex(WHITE_KEY, bx + v[0], by + v[1], bz + v[2], 0, 0, r, g, b, 1.0f, lu, lv);
    }
}
