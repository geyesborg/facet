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
        fireCount = 0;
        fireUvValid = false;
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
        JavaLeashes.flush();
        JavaNameplates.flush();
        JavaShadows.flush(viewX, viewY, viewZ, JavaShadows.texture());
        flush();
        target.draw(pass, lightView);
    }

    public static String digest() {
        ParticlePipeline target = pipeline;
        return "part=" + count + "/" + JavaShadows.entities() + "sh" + fireCount + "fire" + JavaDamage.quads() + "crk" + JavaDamage.totalQuads() + "tq" + JavaDamage.passes() + "ps" + (target == null ? "" : " gpu" + target.totalDrawn() + " ovf" + target.overflowed());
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

    /** Per-fire frame storage: absolute pos3, width, height, bottomOffset,
     * viewYaw, lightU, lightV. Positions are absolute world coordinates
     * (entity pose space); the flush subtracts the view position, matching
     * the Rust path's {@code pos - camera.eye}. */
    private static final int FIRE_FLOATS = 9;
    private static float[] fireValues = new float[FIRE_FLOATS * 16];
    private static int fireCount;
    private static int fireTexture = -1;
    /** Fire sprite uv rects in the blocks atlas, fetched lazily per frame:
     * [0..4) fire_layer_0 u0,v0,u1,v1, [4..8) fire_layer_1. */
    private static final float[] FIRE_UV = new float[8];
    private static boolean fireUvValid;

    /** {@code JavaModelCapture} fire hook: one burning entity. Same inputs
     * the wire record carries; validated upstream by {@code validFireShape}. */
    public static void captureFire(double x, double y, double z, float width, float height,
            float bottomOffset, float viewYaw, int light) {
        if (!active() || !frameOpen) {
            return;
        }
        if (fireCount == fireValues.length / FIRE_FLOATS) {
            fireValues = java.util.Arrays.copyOf(fireValues, fireValues.length * 2);
        }
        int at = fireCount * FIRE_FLOATS;
        fireValues[at] = (float) x;
        fireValues[at + 1] = (float) y;
        fireValues[at + 2] = (float) z;
        fireValues[at + 3] = width;
        fireValues[at + 4] = height;
        fireValues[at + 5] = bottomOffset;
        fireValues[at + 6] = viewYaw;
        fireValues[at + 7] = light & 0xffff;
        fireValues[at + 8] = (light >>> 16) & 0xffff;
        fireCount++;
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
        if (target == null) {
            return;
        }
        flushFire(target);
        if (count == 0) {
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

    /** Expands the frame's entity fires. Port of {@code native/src/entity_fire.rs}:
     * stacked billboards rotated about the entity's vertical axis toward the
     * viewer, shrinking and rising per layer, alternating the two fire
     * sprites (mirrored on odd meshes). Positions bake {@code pos - eye} so
     * they land in the same camera-relative space as particles. */
    private static void flushFire(ParticlePipeline target) {
        if (fireCount == 0) {
            return;
        }
        if (!fireUvValid) {
            fireUvValid = true;
            fireTexture = -1;
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getMinecraft();
            net.minecraft.client.renderer.texture.TextureMap map = mc.getTextureMapBlocks();
            if (map != null) {
                fireTexture = map.getGlTextureId();
                com.rustvulkan.javagpu.JavaTextures.captureAtEmission(fireTexture);
                String[] names = {"minecraft:blocks/fire_layer_0", "minecraft:blocks/fire_layer_1"};
                for (int i = 0; i < 2; i++) {
                    net.minecraft.client.renderer.texture.TextureAtlasSprite sprite = map.getAtlasSprite(names[i]);
                    FIRE_UV[i * 4] = sprite.getMinU();
                    FIRE_UV[i * 4 + 1] = sprite.getMinV();
                    FIRE_UV[i * 4 + 2] = sprite.getMaxU();
                    FIRE_UV[i * 4 + 3] = sprite.getMaxV();
                }
            }
        }
        if (fireTexture <= 0) {
            return;
        }
        for (int f = 0; f < fireCount; f++) {
            int at = f * FIRE_FLOATS;
            float ex = (float) (fireValues[at] - viewX);
            float ey = (float) (fireValues[at + 1] - viewY);
            float ez = (float) (fireValues[at + 2] - viewZ);
            float width = fireValues[at + 3];
            float height = fireValues[at + 4];
            float bottom = fireValues[at + 5];
            double yaw = -Math.toRadians(fireValues[at + 6]);
            float lu = fireValues[at + 7];
            float lv = fireValues[at + 8];
            float scale = width * 1.4f;
            float h = height / scale;
            if (h <= 0.0f) {
                continue;
            }
            int layers = -1;
            for (int cnt = 1; cnt <= 128; cnt++) {
                h -= 0.45f;
                if (h <= 0.0f) {
                    layers = cnt;
                    break;
                }
            }
            if (layers < 0) {
                continue;
            }
            float depth = -0.3f + (float) Math.floor(height / scale) * 0.02f;
            float cos = (float) Math.cos(yaw), sin = (float) Math.sin(yaw);
            float wmul = 1.0f, bottomOff = bottom, zoff = 0.0f;
            for (int layer = 0; layer < layers; layer++) {
                // Mesh choice cycles 1,3,0,2: even meshes use fire_layer_0,
                // odd mesh indices mirror horizontally. Mesh i uses sprite i/2.
                int mesh = (layer % 2) * 2 + ((layer / 2) % 2 == 0 ? 1 : 0);
                int rect = (mesh / 2) * 4;
                boolean mirror = mesh % 2 == 1;
                float u0 = FIRE_UV[rect], v0 = FIRE_UV[rect + 1];
                float u1 = FIRE_UV[rect + 2], v1 = FIRE_UV[rect + 3];
                float right = mirror ? u0 : u1;
                float left = mirror ? u1 : u0;
                // Quad corners in mesh space: (±0.5, 0/1.4, 0), then scaled by
                // the layer width, lifted by -bottomOff/zoff, pushed back by
                // depth, rotated about Y, scaled by the fire scale and moved
                // to the entity's camera-relative position.
                for (int c = 0; c < 4; c++) {
                    float mx = (c == 0 || c == 3 ? 0.5f : -0.5f) * wmul;
                    float my = c < 2 ? 0.0f : 1.4f;
                    float x0 = mx;
                    float y0 = my - bottomOff;
                    float z0 = zoff + depth;
                    float rx = x0 * cos + z0 * sin;
                    float rz = -x0 * sin + z0 * cos;
                    corners[c][0] = rx * scale + ex;
                    corners[c][1] = y0 * scale + ey;
                    corners[c][2] = rz * scale + ez;
                }
                emit(target, fireTexture, corners[0][0], corners[0][1], corners[0][2], right, v1, 1, 1, 1, 1, lu, lv);
                emit(target, fireTexture, corners[1][0], corners[1][1], corners[1][2], left, v1, 1, 1, 1, 1, lu, lv);
                emit(target, fireTexture, corners[2][0], corners[2][1], corners[2][2], left, v0, 1, 1, 1, 1, lu, lv);
                emit(target, fireTexture, corners[0][0], corners[0][1], corners[0][2], right, v1, 1, 1, 1, 1, lu, lv);
                emit(target, fireTexture, corners[2][0], corners[2][1], corners[2][2], left, v0, 1, 1, 1, 1, lu, lv);
                emit(target, fireTexture, corners[3][0], corners[3][1], corners[3][2], right, v0, 1, 1, 1, 1, lu, lv);
                bottomOff -= 0.45f;
                wmul *= 0.9f;
                zoff += 0.03f;
            }
        }
    }

    private static final float[][] corners = new float[4][3];

    private static void emit(ParticlePipeline target, int texture, float x, float y, float z,
            float u, float v, float r, float g, float b, float a, float lu, float lv) {
        target.vertex(texture, x, y, z, u, v, r, g, b, a, lu, lv);
    }
}
