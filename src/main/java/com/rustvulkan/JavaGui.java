/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.gl.GlState;

/**
 * Java-owned semantic rect consumer: the {@code Gui} helper hooks land here.
 * Each emission snapshots the modelview affine — mods position GUI content
 * through the matrix stack — and writes one instance into the frame batch.
 *
 * <p>Coverage is incremental: solid and gradient rects are native; textured
 * rects wait for the texture subsystem and fall through untouched, exactly
 * like before.
 */
public final class JavaGui {
    private JavaGui() {
    }

    /** {@code Gui.drawRect}: one solid rect in vanilla ARGB. */
    public static void solid(float x0, float y0, float x1, float y1, int argb) {
        if (!JavaText.active()) {
            return;
        }
        JavaText.setTransform(GlState.modelview());
        JavaText.rect(x0, y0, x1, y1, argb);
    }

    /** {@code Gui.drawGradientRect}: vertical gradient, {@code argbTop} at the
     * top edge. */
    public static void gradient(float x0, float y0, float x1, float y1, int argbTop, int argbBottom) {
        if (!JavaText.active()) {
            return;
        }
        JavaText.setTransform(GlState.modelview());
        JavaText.rectGradient(x0, y0, x1, y1, argbTop, argbBottom);
    }

    /** The {@code drawTexturedModalRect} family: normalized UVs, modulation
     * from the current fixed-function color. The bound texture of the active
     * unit is the draw's texture — the hooks fire while it is still bound, so
     * the lazy capture in {@code JavaTextures} can read its pixels back. */
    public static void textured(float x0, float y0, float x1, float y1,
            float u0, float v0, float u1, float v1) {
        if (!JavaText.active()) {
            return;
        }
        int texture = GlState.boundTexture(GlState.activeUnit());
        if (texture == 0) {
            return;
        }
        com.rustvulkan.javagpu.JavaTextures.captureAtEmission(texture);
        JavaText.setTransform(GlState.modelview());
        JavaText.texturedRect(texture, x0, y0, x1, y1, u0, v0, u1, v1);
    }
}
