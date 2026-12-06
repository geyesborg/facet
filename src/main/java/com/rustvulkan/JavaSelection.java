/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.SelectionPipeline;

/**
 * Java-renderer selection outline. {@code EntityCapture.selectionBox} taps
 * vanilla's {@code drawSelectionBox} with the block's expanded selection AABB;
 * the frame keeps the last one (vanilla draws at most one per frame) and the
 * pipeline extrudes the wire cube's edges into screen-space fat lines, ported
 * from {@code native/src/selection_box.rs}.
 */
public final class JavaSelection {
    private static SelectionPipeline pipeline;
    private static double minX, minY, minZ, maxX, maxY, maxZ;
    private static boolean present;
    private static double viewX, viewY, viewZ;
    private static float viewportW = 1, viewportH = 1;
    private static final float[] PROJ = new float[16];
    private static final float[] MV = new float[16];
    private static final float[] MODEL = new float[16];
    private static final float[] FULL = new float[16];

    private JavaSelection() {
    }

    public static void attach(SelectionPipeline target) {
        pipeline = target;
    }

    public static void beginFrame(float[] proj, float[] mv, double x, double y, double z) {
        System.arraycopy(proj, 0, PROJ, 0, 16);
        System.arraycopy(mv, 0, MV, 0, 16);
        viewX = x;
        viewY = y;
        viewZ = z;
        present = false;
    }

    /** The probe's surface size in pixels — the fat-line extrusion is in NDC. */
    public static void viewport(int width, int height) {
        viewportW = Math.max(width, 1);
        viewportH = Math.max(height, 1);
    }

    /** {@code EntityCapture.selectionBox}: the expanded world-space bounds. */
    public static void capture(double x0, double y0, double z0, double x1, double y1, double z1) {
        minX = x0;
        minY = y0;
        minZ = z0;
        maxX = x1;
        maxY = y1;
        maxZ = z1;
        present = true;
    }

    /** {@code JavaTerrain.draw}: records the outline after the opaque world,
     * where vanilla's {@code drawSelectionBox} sits in the frame. */
    public static void draw(java.lang.foreign.MemorySegment pass) {
        SelectionPipeline target = pipeline;
        if (target == null || !present) {
            return;
        }
        double sx = maxX - minX, sy = maxY - minY, sz = maxZ - minZ;
        if (!(sx > 0 && sy > 0 && sz > 0) || Math.max(sx, Math.max(sy, sz)) >= 1024.0) {
            return;
        }
        // model = T(min - eye) * S(size), then the camera rotation on top —
        // positions land in the same camera-relative space as everything else.
        java.util.Arrays.fill(MODEL, 0.0f);
        MODEL[0] = (float) sx;
        MODEL[5] = (float) sy;
        MODEL[10] = (float) sz;
        MODEL[15] = 1.0f;
        MODEL[12] = (float) (minX - viewX);
        MODEL[13] = (float) (minY - viewY);
        MODEL[14] = (float) (minZ - viewZ);
        multiply(FULL, MV, MODEL);
        target.draw(pass, FULL, PROJ, viewportW, viewportH);
    }

    private static void multiply(float[] out, float[] a, float[] b) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
    }
}
