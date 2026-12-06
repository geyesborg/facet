/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.ParticlePipeline;

/**
 * Java-renderer world-space nameplates: a port of the Rust renderer's
 * entity_text.rs expansion. {@link NameplateCapture} stays authoritative for
 * the distance guard, billboard transform, format codes and pass structure —
 * each same-material glyph run arrives here with the label's root matrix
 * (billboard rotation plus the -0.025 unit scale), its world origin and the
 * entity's brightness. The pen-space quad expansion is vanilla's exact
 * corner math, shared with gui_text: ASCII cells off charWidth, unicode off
 * glyphWidth, the italic shear, and the 25%-black background plate
 * (-w-1,-1) -> (w+1,8). Quads are transformed CPU-side into camera-relative
 * space (T(origin - eye) * root) and stream into the particle pipeline —
 * textured, vertex-coloured, lightmapped, depth-tested without depth writes,
 * matching the label's draw state closely enough for the plate pass.
 */
public final class JavaNameplates {
    private static final int GLYPH_ASCII = 1;
    private static final int GLYPH_ITALIC = 2;

    private static final int MAX_PLATES = 64;
    private static final int MAX_GLYPHS = 4096;
    private static final double[][] origin = new double[MAX_PLATES][3];
    private static final float[][] root = new float[MAX_PLATES][16];
    private static final float[][] light = new float[MAX_PLATES][2];
    private static final float[] plateWidth = new float[MAX_PLATES];
    private static final int[] plateTexture = new int[MAX_PLATES];
    private static final int[] plateGlyphBase = new int[MAX_PLATES];
    private static final int[] plateGlyphCount = new int[MAX_PLATES];
    private static final float[] glyphX = new float[MAX_GLYPHS];
    private static final float[] glyphY = new float[MAX_GLYPHS];
    private static final int[] glyphPacked = new int[MAX_GLYPHS];
    private static final int[] glyphRgba = new int[MAX_GLYPHS];
    private static int plates;
    private static int glyphs;
    private static ParticlePipeline pipeline;
    private static double viewX, viewY, viewZ;

    private JavaNameplates() {
    }

    public static void attach(ParticlePipeline target) {
        pipeline = target;
    }

    public static void beginFrame(double x, double y, double z) {
        viewX = x;
        viewY = y;
        viewZ = z;
        plates = 0;
        glyphs = 0;
    }

    /** NameplateCapture.emit: one same-material glyph run. {@code flat} packs
     * glyphs as x-bits, y-bits, packed, rgba; {@code width} is the plate's
     * half-width on the first run of a label, 0 on the rest. */
    public static void capture(double wx, double wy, double wz, float[] rootMatrix, int texture,
            int lightmap, float width, int[] flat, int count) {
        if (pipeline == null || plates >= MAX_PLATES || count <= 0 || glyphs + count > MAX_GLYPHS) {
            return;
        }
        int gl = EntityTextures.glForHandle(texture);
        // The pipeline drops runs whose texture has no captured view; the font
        // sheet is captured once here (emission time), rebinding because the
        // label scope ends after the font renderer has moved on.
        if (gl > 0) {
            com.rustvulkan.javagpu.JavaTextures.captureRebinding(gl, 0);
        }
        origin[plates][0] = wx;
        origin[plates][1] = wy;
        origin[plates][2] = wz;
        System.arraycopy(rootMatrix, 0, root[plates], 0, 16);
        light[plates][0] = lightmap & 65535;
        light[plates][1] = lightmap >>> 16;
        plateWidth[plates] = width;
        plateTexture[plates] = gl;
        plateGlyphBase[plates] = glyphs;
        plateGlyphCount[plates] = count;
        for (int i = 0; i < count; i++) {
            glyphX[glyphs] = Float.intBitsToFloat(flat[i * 4]);
            glyphY[glyphs] = Float.intBitsToFloat(flat[i * 4 + 1]);
            glyphPacked[glyphs] = flat[i * 4 + 2];
            glyphRgba[glyphs] = flat[i * 4 + 3];
            glyphs++;
        }
        plates++;
    }

    /** JavaParticles.draw, after the pipeline's beginFrame (same ordering
     * constraint as the leashes): expands every plate. */
    public static void flush() {
        ParticlePipeline target = pipeline;
        if (target == null) {
            plates = 0;
            glyphs = 0;
            return;
        }
        int[] charWidth = GuiCapture.fontCharWidth();
        byte[] glyphWidth = GuiCapture.fontGlyphWidth();
        for (int p = 0; p < plates; p++) {
            expand(target, p, charWidth, glyphWidth);
        }
        plates = 0;
        glyphs = 0;
    }

    private static void expand(ParticlePipeline target, int p, int[] charWidth, byte[] glyphWidth) {
        float[] m = root[p];
        float tx = (float) (origin[p][0] - viewX);
        float ty = (float) (origin[p][1] - viewY);
        float tz = (float) (origin[p][2] - viewZ);
        float lu = light[p][0], lv = light[p][1];
        float w = plateWidth[p];
        if (w > 0) {
            // The plate: vanilla's (-w-1,-1) -> (w+1,8) rect at 25% black,
            // untextured — expanded with the same transform as the glyphs.
            float a = 63 / 255.0f;
            float ww = w + 1.0f;
            quad(target, m, tx, ty, tz, -ww, -1, -ww, 8, ww, 8, ww, -1,
                    0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, a, lu, lv, JavaLeashes.WHITE_KEY);
        }
        if (plateTexture[p] == 0 || charWidth == null) {
            return;
        }
        int base = plateGlyphBase[p];
        int count = plateGlyphCount[p];
        for (int i = 0; i < count; i++) {
            int packed = glyphPacked[base + i];
            int c = packed & 0xffff;
            int flags = packed >>> 16;
            float italic = (flags & GLYPH_ITALIC) != 0 ? 1.0f : 0.0f;
            float x = glyphX[base + i];
            float y = glyphY[base + i];
            float[] xs;
            float[] uv;
            if ((flags & GLYPH_ASCII) != 0) {
                if (c >= 256) {
                    continue;
                }
                float ci = (c % 16) * 8;
                float cj = (c / 16) * 8;
                float cw = charWidth[c] - 0.01f;
                xs = new float[] {x + italic, x - italic, x + cw - 1 - italic, x + cw - 1 + italic};
                uv = new float[] {ci / 128, cj / 128, (ci + cw - 1) / 128, (cj + 7.99f) / 128};
            } else {
                if (glyphWidth == null) {
                    continue;
                }
                // glyphWidth packs the start/end columns in its nibbles like
                // vanilla's byte; zero width means the glyph is absent.
                int signed = glyphWidth[c];
                if (signed == 0) {
                    continue;
                }
                int left = signed >> 4;
                int right = (signed & 0xf) + 1;
                float f2 = (c % 16) * 16 + left;
                float f3 = ((c & 255) / 16) * 16;
                float f4 = right - left - 0.02f;
                float half = f4 * 0.5f;
                xs = new float[] {x + italic, x - italic, x + half - italic, x + half + italic};
                uv = new float[] {f2 / 256, f3 / 256, (f2 + f4) / 256, (f3 + 15.98f) / 256};
            }
            int rgba = glyphRgba[base + i];
            float r = (rgba >>> 24 & 0xff) / 255.0f;
            float g = (rgba >>> 16 & 0xff) / 255.0f;
            float b = (rgba >>> 8 & 0xff) / 255.0f;
            float a = (rgba & 0xff) / 255.0f;
            // Corners TL, BL, BR, TR like gui_text: y by index, u/v by index.
            float[] ys = {y, y + 7.99f, y + 7.99f, y};
            float[] us = {uv[0], uv[0], uv[2], uv[2]};
            float[] vs = {uv[1], uv[3], uv[3], uv[1]};
            quad(target, m, tx, ty, tz, xs[0], ys[0], xs[1], ys[1], xs[2], ys[2], xs[3], ys[3],
                    us[0], vs[0], us[1], vs[1], us[2], vs[2], us[3], vs[3], r, g, b, a, lu, lv, plateTexture[p]);
        }
    }

    /** One pen-space quad transformed into camera-relative space and emitted
     * as two triangles. The plate overload passes a single uv pair. */
    private static void quad(ParticlePipeline target, float[] m, float tx, float ty, float tz,
            float x0, float y0, float x1, float y1, float x2, float y2, float x3, float y3,
            float u0, float v0, float u1, float v1, float u2, float v2, float u3, float v3,
            float r, float g, float b, float a, float lu, float lv, int texture) {
        vertex(target, m, tx, ty, tz, x0, y0, u0, v0, r, g, b, a, lu, lv, texture);
        vertex(target, m, tx, ty, tz, x1, y1, u1, v1, r, g, b, a, lu, lv, texture);
        vertex(target, m, tx, ty, tz, x2, y2, u2, v2, r, g, b, a, lu, lv, texture);
        vertex(target, m, tx, ty, tz, x0, y0, u0, v0, r, g, b, a, lu, lv, texture);
        vertex(target, m, tx, ty, tz, x2, y2, u2, v2, r, g, b, a, lu, lv, texture);
        vertex(target, m, tx, ty, tz, x3, y3, u3, v3, r, g, b, a, lu, lv, texture);
    }

    private static void vertex(ParticlePipeline target, float[] m, float tx, float ty, float tz,
            float px, float py, float u, float v,
            float r, float g, float b, float a, float lu, float lv, int texture) {
        // Column-major root: pen positions have z = 0, so only two columns
        // plus the translation row participate.
        float x = m[0] * px + m[4] * py + m[12] + tx;
        float y = m[1] * px + m[5] * py + m[13] + ty;
        float z = m[2] * px + m[6] * py + m[14] + tz;
        target.vertex(texture, x, y, z, u, v, r, g, b, a, lu, lv);
    }
}
