/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.ParticlePipeline;

/**
 * Java-renderer particles. {@code GuiCapture.particle} taps every base
 * {@code Particle.renderParticle} call with the particle's authoritative
 * state; this class expands the four billboard corners with vanilla's exact
 * math (ported from {@code native/src/gui_particles.rs}) and streams the
 * triangles through {@link ParticlePipeline}. Positions are camera-relative
 * world space, matching how vanilla renders the batch — the shader's
 * rotation-only modelview is the same one the entity path uses.
 */
public final class JavaParticles {
    private static ParticlePipeline pipeline;

    /** Per-particle frame storage: pos3, scale, angle, prevAngle, uv4,
     * rgba4, lightmap block/sky, texture. */
    private static final int FLOATS = 16;
    private static float[] values = new float[FLOATS * 512];
    private static int[] textures = new int[512];
    private static int count;
    /** Frame constants from the first capture: the five billboard rotation
     * args, the cameraViewDir rotation axis, partial ticks. */
    private static float rotX, rotZ, rotYZ, rotXY, rotXZ, axisX, axisY, axisZ, partial;
    private static boolean frameOpen;
    private static final float[] MV = new float[16];
    private static final float[] PROJ = new float[16];
    private static final float[] FOG = new float[8];

    private JavaParticles() {
    }

    public static void attach(ParticlePipeline target) {
        pipeline = target;
    }

    public static ParticlePipeline pipeline() {
        return pipeline;
    }

    public static boolean active() {
        return pipeline != null && JavaTerrain.enabled();
    }

    /** {@code JavaTerrain.beginLayer}: a new frame's run, with the same
     * rotation-only modelview the entity path composes — particle positions
     * are already camera-relative. */
    private static double viewX, viewY, viewZ;

    public static void beginFrame(float[] proj, float[] mv, float[] fog, double x, double y, double z) {
        System.arraycopy(proj, 0, PROJ, 0, 16);
        System.arraycopy(mv, 0, MV, 0, 16);
        System.arraycopy(fog, 0, FOG, 0, 8);
        viewX = x;
        viewY = y;
        viewZ = z;
        count = 0;
        frameOpen = true;
        JavaShadows.beginFrame();
    }

    /** {@code JavaTerrain.draw}: expands the frame's particles into the
     * pipeline and draws them after the opaque world. */
    public static void draw(java.lang.foreign.MemorySegment pass, java.lang.foreign.MemorySegment lightView) {
        ParticlePipeline target = pipeline;
        if (target == null) {
            return;
        }
        target.beginFrame(MV, PROJ, FOG);
        JavaShadows.flush(viewX, viewY, viewZ, JavaShadows.texture());
        flush();
        target.draw(pass, lightView);
    }

    public static String digest() {
        ParticlePipeline target = pipeline;
        return "part=" + count + "/" + JavaShadows.entities() + "sh" + (target == null ? "" : " gpu" + target.totalDrawn() + " ovf" + target.overflowed());
    }

    /** {@code GuiCapture.particle}: one base-implementation particle. The
     * texture is whatever the layer bind left on unit 0 — captured at
     * emission like every other Java path. */
    public static void capture(double px, double py, double pz, float scale, float angle, float prevAngle,
            float u0, float v0, float u1, float v1, float r, float g, float b, float a, int lightmap,
            int texture, float rx, float rz, float ryz, float rxy, float rxz,
            float ax, float ay, float az, float partialTicks) {
        ParticlePipeline target = pipeline;
        if (target == null || !frameOpen) {
            return;
        }
        if (count == 0) {
            rotX = rx;
            rotZ = rz;
            rotYZ = ryz;
            rotXY = rxy;
            rotXZ = rxz;
            axisX = ax;
            axisY = ay;
            axisZ = az;
            partial = partialTicks;
        }
        if (count == textures.length) {
            textures = java.util.Arrays.copyOf(textures, count * 2);
            values = java.util.Arrays.copyOf(values, count * 2 * FLOATS);
        }
        int at = count * FLOATS;
        values[at] = (float) px;
        values[at + 1] = (float) py;
        values[at + 2] = (float) pz;
        values[at + 3] = scale;
        values[at + 4] = angle;
        values[at + 5] = prevAngle;
        values[at + 6] = u0;
        values[at + 7] = v0;
        values[at + 8] = u1;
        values[at + 9] = v1;
        values[at + 10] = r;
        values[at + 11] = g;
        values[at + 12] = b;
        values[at + 13] = a;
        // Vanilla's lightmap packing: low half block, high half sky.
        values[at + 14] = lightmap & 0xffff;
        values[at + 15] = (lightmap >>> 16) & 0xffff;
        textures[count] = texture;
        count++;
    }

    public static int count() {
        return count;
    }

    /** Expands every captured particle into the pipeline's vertex stream.
     * Corner math is vanilla's {@code renderParticle}: two billboard axes
     * combined per corner, then the interpolated-angle quaternion rotation
     * about the camera axis. */
    public static void flush() {
        ParticlePipeline target = pipeline;
        if (target == null || count == 0) {
            return;
        }
        float rx = rotX, rz = rotZ, ryz = rotYZ, rxy = rotXY, rxz = rotXZ;
        for (int p = 0; p < count; p++) {
            int at = p * FLOATS;
            float px = values[at], py = values[at + 1], pz = values[at + 2];
            float s = 0.1f * values[at + 3];
            float cx0 = -rx * s - rxy * s, cy0 = -rz * s, cz0 = -ryz * s - rxz * s;
            float cx1 = -rx * s + rxy * s, cy1 = rz * s, cz1 = -ryz * s + rxz * s;
            float cx2 = rx * s + rxy * s, cy2 = rz * s, cz2 = ryz * s + rxz * s;
            float cx3 = rx * s - rxy * s, cy3 = -rz * s, cz3 = ryz * s - rxz * s;
            float angle = values[at + 4];
            if (angle != 0.0f) {
                float th = angle + (angle - values[at + 5]) * partial;
                double half = th * 0.5;
                float w = (float) Math.cos(half);
                float f = (float) Math.sin(half);
                float ux = axisX * f, uy = axisY * f, uz = axisZ * f;
                float uu = ux * ux + uy * uy + uz * uz;
                float s2 = w * w - uu;
                float[][] corners = {
                        {cx0, cy0, cz0}, {cx1, cy1, cz1}, {cx2, cy2, cz2}, {cx3, cy3, cz3}};
                for (float[] v : corners) {
                    float duv = 2.0f * (v[0] * ux + v[1] * uy + v[2] * uz);
                    float crx = 2.0f * w * (uy * v[2] - uz * v[1]);
                    float cry = 2.0f * w * (uz * v[0] - ux * v[2]);
                    float crz = 2.0f * w * (ux * v[1] - uy * v[0]);
                    v[0] = ux * duv + v[0] * s2 + crx;
                    v[1] = uy * duv + v[1] * s2 + cry;
                    v[2] = uz * duv + v[2] * s2 + crz;
                }
                cx0 = corners[0][0]; cy0 = corners[0][1]; cz0 = corners[0][2];
                cx1 = corners[1][0]; cy1 = corners[1][1]; cz1 = corners[1][2];
                cx2 = corners[2][0]; cy2 = corners[2][1]; cz2 = corners[2][2];
                cx3 = corners[3][0]; cy3 = corners[3][1]; cz3 = corners[3][2];
            }
            float u0 = values[at + 6], v0 = values[at + 7], u1 = values[at + 8], v1 = values[at + 9];
            float r = values[at + 10], g = values[at + 11], b = values[at + 12], a = values[at + 13];
            float lu = values[at + 14], lv = values[at + 15];
            int texture = textures[p];
            // Vanilla's vert->uv pairing: corner0 (u1,v1), 1 (u1,v0), 2 (u0,v0), 3 (u0,v1).
            // Perimeter order TL,BL,BR,TR triangulates as (0,1,2) + (0,2,3).
            emit(target, texture, px + cx0, py + cy0, pz + cz0, u1, v1, r, g, b, a, lu, lv);
            emit(target, texture, px + cx1, py + cy1, pz + cz1, u1, v0, r, g, b, a, lu, lv);
            emit(target, texture, px + cx2, py + cy2, pz + cz2, u0, v0, r, g, b, a, lu, lv);
            emit(target, texture, px + cx0, py + cy0, pz + cz0, u1, v1, r, g, b, a, lu, lv);
            emit(target, texture, px + cx2, py + cy2, pz + cz2, u0, v0, r, g, b, a, lu, lv);
            emit(target, texture, px + cx3, py + cy3, pz + cz3, u0, v1, r, g, b, a, lu, lv);
        }
    }

    private static void emit(ParticlePipeline target, int texture, float x, float y, float z,
            float u, float v, float r, float g, float b, float a, float lu, float lv) {
        target.vertex(texture, x, y, z, u, v, r, g, b, a, lu, lv);
    }
}
