/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.nio.FloatBuffer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GLContext;

/**
 * Reads the actual fixed-function GL fog state at the point a pass is about to draw
 * and publishes it to Rust through the shared camera. Mode/range/density/colour and the
 * NV_fog_distance coordinate policy are captured verbatim; a disabled world fog means a
 * mode-0 record, not "absent". Changed snapshots only — the seqlock write is skipped when
 * the state is unchanged. Cleared on world/resource lifecycle, never per frame.
 */
public final class FogCapture {

    private static final int GL_FOG_DISTANCE_MODE_NV = 34138;
    private static final int EYE_RADIAL_NV = 34139;
    private static final float[] SENTINEL = { -1.0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f };

    private static final float[] OUT = new float[8];
    private static final float[] LAST_WORLD = new float[8];
    private static final float[] LAST_SKY = new float[8];
    private static boolean haveWorld;
    private static boolean haveSky;

    /** Shadow of the fixed-function fog state, fed by the {@code GlStateManager}
     * hooks (every vanilla fog write passes through them). The driver queries
     * they replace ran on every block-layer pass — ~30 calls/frame for a state
     * that the hooks already publish exactly. -1 = not yet read once from GL. */
    private static boolean shadowEnabled;
    private static int shadowMode = GL11.GL_EXP;
    private static float shadowDensity = 1.0f, shadowStart, shadowEnd = 1.0f;
    private static final float[] SHADOW_COLOR = new float[4];
    private static float shadowRadial = -1.0f;

    private FogCapture() { }

    public static void enabled(boolean on) {
        shadowEnabled = on;
    }

    public static void mode(int glMode) {
        shadowMode = glMode;
    }

    public static void density(float value) {
        shadowDensity = value;
    }

    public static void start(float value) {
        shadowStart = value;
    }

    public static void end(float value) {
        shadowEnd = value;
    }

    /** The live world fog in {@link #capture}'s layout: mode (0 off, 1 linear, 2 exp,
     * 3 exp2), start, end, density, r, g, b, radial — for the Java renderer, which
     * reads it in-process instead of through the feed. */
    public static void snapshot(float[] out) {
        out[0] = !shadowEnabled ? 0 : switch (shadowMode) {
            case GL11.GL_LINEAR -> 1;
            case GL11.GL_EXP -> 2;
            case GL11.GL_EXP2 -> 3;
            default -> 0;
        };
        out[1] = shadowStart;
        out[2] = shadowEnd;
        out[3] = shadowDensity;
        out[4] = SHADOW_COLOR[0];
        out[5] = SHADOW_COLOR[1];
        out[6] = SHADOW_COLOR[2];
        out[7] = Math.max(shadowRadial, 0.0f);
    }

    /** The current GL fog colour is black. */
    public static boolean black() {
        return SHADOW_COLOR[0] == 0.0F && SHADOW_COLOR[1] == 0.0F && SHADOW_COLOR[2] == 0.0F;
    }

    /** {@code GlStateManager.glFog(pname, FloatBuffer)} — fog colour is the only
     * pnamed float parameter vanilla passes. */
    public static void fogParams(int pname, FloatBuffer params) {
        if (pname == GL11.GL_FOG_COLOR && params != null && params.remaining() >= 4) {
            for (int i = 0; i < 4; i++) {
                SHADOW_COLOR[i] = params.get(params.position() + i);
            }
        }
    }

    /** {@code GlStateManager.glFogi(pname, param)} — radial fog distance mode. */
    public static void fogParam(int pname, int param) {
        if (pname == GL_FOG_DISTANCE_MODE_NV) {
            shadowRadial = param == EYE_RADIAL_NV ? 1.0f : 0.0f;
        }
    }

    /**
     * Captures the current GL fog state for the world ({@code sky=false}) or sky pass.
     * RenderGlobal calls this at HEAD of the pass, after its own {@code setupFog(...)}
     * (including Forge callbacks), so this reads the actual state vanilla will draw with.
     */
    public static void capture(boolean sky) {
        if (!NativeRender.ready()) {
            return;
        }
        // The sky pass is captured enabled: vanilla draws the sky fogged by contract, and
        // Rust applies the state only to the draws that are fogged in GL.
        boolean enabled = sky || shadowEnabled;
        int mode;
        if (!enabled) {
            mode = 0;
        } else {
            switch (shadowMode) {
                case GL11.GL_LINEAR -> mode = 1;
                case GL11.GL_EXP -> mode = 2;
                case GL11.GL_EXP2 -> mode = 3;
                default -> {
                    return; // Unrecognized mode: don't fabricate state.
                }
            }
        }
        float start = shadowStart;
        float end = shadowEnd;
        float density = shadowDensity;
        float radial;
        if (shadowRadial >= 0.0f || !GLContext.getCapabilities().GL_NV_fog_distance) {
            radial = Math.max(shadowRadial, 0.0f);
        } else {
            // Never written through glFogi — the driver default applies (read once).
            radial = GL11.glGetInteger(GL_FOG_DISTANCE_MODE_NV) == EYE_RADIAL_NV ? 1.0f : 0.0f;
            shadowRadial = radial;
        }
        OUT[0] = mode;
        OUT[1] = start;
        OUT[2] = end;
        OUT[3] = density;
        OUT[4] = SHADOW_COLOR[0];
        OUT[5] = SHADOW_COLOR[1];
        OUT[6] = SHADOW_COLOR[2];
        OUT[7] = radial;
        for (float v : OUT) {
            if (!Float.isFinite(v)) {
                return;
            }
        }
        float[] last = sky ? LAST_SKY : LAST_WORLD;
        boolean have = sky ? haveSky : haveWorld;
        if (!have || !java.util.Arrays.equals(OUT, last)) {
            System.arraycopy(OUT, 0, last, 0, 8);
            if (sky) {
                haveSky = true;
            } else {
                haveWorld = true;
            }
            NativeRender.fogState(sky, OUT);
        }
    }

    /** Drops the cached snapshots and republishes the sentinel; no GL access. */
    public static void reset() {
        haveWorld = false;
        haveSky = false;
        System.arraycopy(SENTINEL, 0, LAST_WORLD, 0, 8);
        System.arraycopy(SENTINEL, 0, LAST_SKY, 0, 8);
        if (NativeRender.ready()) {
            NativeRender.resetFogState();
        }
    }
}
