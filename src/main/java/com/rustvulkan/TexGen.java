/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.gl.GlState;

import java.nio.FloatBuffer;

/**
 * Fixed-function texture-coordinate generation ({@code glTexGen}) for texture
 * unit 0, tracked from {@code GlStateManager} and evaluated by the mesh floor
 * per vertex: eye-linear and object-linear planes, the two modes the game and
 * ordinary mods use. Client thread only.
 */
public final class TexGen {
    private static final int EYE_LINEAR = 9216;
    private static final int OBJECT_LINEAR = 9217;
    private static final int OBJECT_PLANE = 9473;
    private static final int EYE_PLANE = 9474;

    private static final boolean[] ENABLED = new boolean[4];
    private static final int[] MODE = {EYE_LINEAR, EYE_LINEAR, EYE_LINEAR, EYE_LINEAR};
    /** Object planes as given; eye planes already multiplied by the inverse of
     * the modelview that was current when they were specified, as GL stores them. */
    private static final float[][] OBJECT = {{1, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 0, 0}, {0, 0, 0, 0}};
    private static final float[][] EYE = {{1, 0, 0, 0}, {0, 1, 0, 0}, {0, 0, 0, 0}, {0, 0, 0, 0}};
    private static final float[] INVERSE = new float[16];

    private TexGen() {
    }

    public static void mode(int coordinate, int mode) {
        if (GlState.activeUnit() == 0) {
            MODE[coordinate] = mode;
        }
    }

    public static void enabled(int coordinate, boolean on) {
        if (GlState.activeUnit() == 0) {
            ENABLED[coordinate] = on;
        }
    }

    public static void plane(int coordinate, int pname, FloatBuffer params) {
        if (GlState.activeUnit() != 0 || params == null || params.remaining() < 4) {
            return;
        }
        int at = params.position();
        float a = params.get(at);
        float b = params.get(at + 1);
        float c = params.get(at + 2);
        float d = params.get(at + 3);
        if (pname == OBJECT_PLANE) {
            float[] plane = OBJECT[coordinate];
            plane[0] = a;
            plane[1] = b;
            plane[2] = c;
            plane[3] = d;
        } else if (pname == EYE_PLANE && invertAffine(GlState.modelview(), INVERSE)) {
            // Row vector times the inverse modelview (column-major storage).
            float[] plane = EYE[coordinate];
            for (int j = 0; j < 4; j++) {
                plane[j] = a * INVERSE[j * 4] + b * INVERSE[j * 4 + 1] + c * INVERSE[j * 4 + 2]
                        + d * INVERSE[j * 4 + 3];
            }
        }
    }

    /** Coordinates are generated for the draw: S and T are both enabled. */
    public static boolean active() {
        return ENABLED[0] && ENABLED[1];
    }

    /** The generated (s, t, r, q) of an object-space vertex under modelview
     * {@code mv}. A coordinate that is not generated takes the current texture
     * coordinate's default: 0, and 1 for q. */
    public static void coordinate(float x, float y, float z, float[] mv, float[] out) {
        float ex = mv[0] * x + mv[4] * y + mv[8] * z + mv[12];
        float ey = mv[1] * x + mv[5] * y + mv[9] * z + mv[13];
        float ez = mv[2] * x + mv[6] * y + mv[10] * z + mv[14];
        float ew = mv[3] * x + mv[7] * y + mv[11] * z + mv[15];
        for (int i = 0; i < 4; i++) {
            if (!ENABLED[i]) {
                out[i] = i == 3 ? 1.0F : 0.0F;
            } else if (MODE[i] == EYE_LINEAR) {
                float[] p = EYE[i];
                out[i] = p[0] * ex + p[1] * ey + p[2] * ez + p[3] * ew;
            } else if (MODE[i] == OBJECT_LINEAR) {
                float[] p = OBJECT[i];
                out[i] = p[0] * x + p[1] * y + p[2] * z + p[3];
            } else {
                out[i] = i == 3 ? 1.0F : 0.0F;
            }
        }
    }

    /** Inverse of an affine column-major 4x4; false when it is singular. */
    private static boolean invertAffine(float[] m, float[] out) {
        float a = m[0], b = m[4], c = m[8];
        float d = m[1], e = m[5], f = m[9];
        float g = m[2], h = m[6], k = m[10];
        float det = a * (e * k - f * h) - b * (d * k - f * g) + c * (d * h - e * g);
        if (!(Math.abs(det) > 1.0e-20F)) {
            return false;
        }
        float inv = 1.0F / det;
        float r00 = (e * k - f * h) * inv, r01 = (c * h - b * k) * inv, r02 = (b * f - c * e) * inv;
        float r10 = (f * g - d * k) * inv, r11 = (a * k - c * g) * inv, r12 = (c * d - a * f) * inv;
        float r20 = (d * h - e * g) * inv, r21 = (b * g - a * h) * inv, r22 = (a * e - b * d) * inv;
        float tx = m[12], ty = m[13], tz = m[14];
        out[0] = r00; out[4] = r01; out[8] = r02; out[12] = -(r00 * tx + r01 * ty + r02 * tz);
        out[1] = r10; out[5] = r11; out[9] = r12; out[13] = -(r10 * tx + r11 * ty + r12 * tz);
        out[2] = r20; out[6] = r21; out[10] = r22; out[14] = -(r20 * tx + r21 * ty + r22 * tz);
        out[3] = 0; out[7] = 0; out[11] = 0; out[15] = 1;
        return true;
    }
}
