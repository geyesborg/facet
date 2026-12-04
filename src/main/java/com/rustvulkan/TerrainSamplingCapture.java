/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.util.BlockRenderLayer;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;

/**
 * Captures the actual GL texture parameters of the block atlas at the point each
 * {@link BlockRenderLayer} draws, because vanilla's {@code setBlurMipmap} calls and
 * animated-texture uploads can leave per-layer states differing. No bindings are
 * changed — parameters are read and restored through the active-unit save pattern.
 * Only in-atlas UV behaviour is covered; out-of-atlas wrap parity is not claimed.
 */
public final class TerrainSamplingCapture {

    /** GL enum ints keyed by their actual constant values (linear filters etc.). */
    public record State(int min, int mag, float minLod, float maxLod, float bias, int maxLevel, float aniso) { }

    /** GL_TEXTURE_MAX_ANISOTROPY_EXT (EXT_texture_filter_anisotropic). */
    private static final int GL_TEXTURE_MAX_ANISOTROPY_EXT = 0x84FE;

    private static final State[] LAST = new State[4];
    /** (texture id, param version) the LAST[slot] state was queried under — when both
     * still hold, the driver queries can't have changed and the whole call is skipped. */
    private static final int[] LAST_ID = new int[4];
    private static final int[] LAST_VERSION = new int[4];
    private static float maxBias = -1.0f;
    private static boolean unsupportedLogged;
    private static int anisoSupported = -1;

    private static FeedBuffer feed;

    private TerrainSamplingCapture() { }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    /** HEAD of {@code RenderGlobal.renderBlockLayer} for every layer. */
    public static void capture(BlockRenderLayer layer) {
        if (feed == null || !NativeRender.ready()) {
            return;
        }
        int slot = layer.ordinal();
        if (slot < 0 || slot > 3) {
            return;
        }
        // Cheap fast path: the atlas id from the state mirror (no driver call) plus the
        // tracked parameter version — unchanged means LAST[slot] still holds the real state.
        int defaultUnit = OpenGlHelper.defaultTexUnit - GL13.GL_TEXTURE0;
        int bound = com.rustvulkan.gl.GlStream.live() && defaultUnit >= 0
                && defaultUnit < com.rustvulkan.gl.GlMirror.UNITS
                ? com.rustvulkan.gl.GlState.boundTexture(defaultUnit) : -1;
        int atlas = Minecraft.getMinecraft().getTextureMapBlocks().getGlTextureId();
        int version = EntityTextures.paramVersion();
        if (bound == atlas && bound != 0 && LAST[slot] != null
                && LAST_ID[slot] == bound && LAST_VERSION[slot] == version) {
            return;
        }
        int previousUnit = GL11.glGetInteger(GL13.GL_ACTIVE_TEXTURE);
        try {
            if (previousUnit != OpenGlHelper.defaultTexUnit) {
                GL13.glActiveTexture(OpenGlHelper.defaultTexUnit);
            }
            if (GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D)
                    != atlas
                    || GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_BASE_LEVEL) != 0) {
                if (!unsupportedLogged) {
                    unsupportedLogged = true;
                    RustVulkanMod.LOGGER.info("rustvulkan: terrain sampler capture skipped non-default atlas state");
                }
                return;
            }
            int min = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER);
            int mag = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER);
            float minLod = GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MIN_LOD);
            float maxLod = GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LOD);
            int maxLevel = GL11.glGetTexParameteri(GL11.GL_TEXTURE_2D, GL12.GL_TEXTURE_MAX_LEVEL);
            float bias = GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL14.GL_TEXTURE_LOD_BIAS);
            if (anisoSupported < 0) {
                anisoSupported = org.lwjgl.opengl.GLContext.getCapabilities().GL_EXT_texture_filter_anisotropic ? 1 : 0;
            }
            float aniso = anisoSupported == 1
                    ? GL11.glGetTexParameterf(GL11.GL_TEXTURE_2D, GL_TEXTURE_MAX_ANISOTROPY_EXT) : 1.0f;
            if (!(Float.isFinite(aniso) && aniso >= 1.0f)) {
                aniso = 1.0f;
            }
            if (maxBias < 0.0f) {
                float limit = GL11.glGetFloat(GL14.GL_MAX_TEXTURE_LOD_BIAS);
                if (Float.isFinite(limit) && limit >= 0.0f) {
                    maxBias = limit;
                } else {
                    return;
                }
            }
            if (maxBias >= 0.0f) {
                bias = Math.max(-maxBias, Math.min(maxBias, bias));
            }
            boolean knownMin = min == GL11.GL_NEAREST || min == GL11.GL_LINEAR
                    || min >= GL11.GL_NEAREST_MIPMAP_NEAREST && min <= GL11.GL_LINEAR_MIPMAP_LINEAR;
            boolean knownMag = mag == GL11.GL_NEAREST || mag == GL11.GL_LINEAR;
            if (!knownMin || !knownMag || maxLevel < 0
                    || !(Float.isFinite(minLod) && Float.isFinite(maxLod) && Float.isFinite(bias))) {
                return;
            }
            LAST_ID[slot] = atlas;
            LAST_VERSION[slot] = version;
            State last = LAST[slot];
            boolean changed = last == null || last.min() != min || last.mag() != mag
                    || last.minLod() != minLod || last.maxLod() != maxLod
                    || last.bias() != bias || last.maxLevel() != maxLevel || last.aniso() != aniso;
            if (changed) {
                LAST[slot] = new State(min, mag, minLod, maxLod, bias, maxLevel, aniso);
                feed.terrainSampler(slot, min, mag, minLod, maxLod, bias, maxLevel, aniso);
                if (last == null) {
                    RustVulkanMod.LOGGER.info("rustvulkan: terrain layer {} sampler min=0x{} mag=0x{} lod=[{},{}] bias={} maxLevel={} aniso={}",
                            slot, Integer.toHexString(min), Integer.toHexString(mag), minLod, maxLod, bias, maxLevel, aniso);
                }
            }
        } finally {
            if (previousUnit != OpenGlHelper.defaultTexUnit) {
                GL13.glActiveTexture(previousUnit);
            }
        }
    }

    /** Drops cached states; the next capture republishes each layer. */
    public static void reset() {
        for (int i = 0; i < LAST.length; i++) {
            LAST[i] = null;
            LAST_ID[i] = 0;
            LAST_VERSION[i] = -1;
        }
        unsupportedLogged = false;
    }
}
