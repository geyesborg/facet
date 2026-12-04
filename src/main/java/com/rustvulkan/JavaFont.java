/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;

import javax.imageio.ImageIO;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.FontRenderer;
import net.minecraft.util.ResourceLocation;

import com.rustvulkan.javagpu.TextPipeline;
import com.rustvulkan.mixin.FontRendererAccessor;

/**
 * Loads font pixels and metrics for the Java-owned text pipeline through the
 * game's resource manager, so resource-pack font overrides apply exactly as
 * they do for vanilla. All methods must run on the client thread.
 */
public final class JavaFont {
    private static final ResourceLocation ASCII = new ResourceLocation("textures/font/ascii.png");

    private JavaFont() {
    }

    /** Uploads ascii.png and the font metrics. Returns false when the game's
     * font renderer is not initialized yet — callers retry on a later frame. */
    public static boolean uploadBase(TextPipeline pipeline) {
        Minecraft mc = Minecraft.getMinecraft();
        FontRenderer font = mc.fontRenderer;
        if (font == null) {
            return false;
        }
        FontRendererAccessor access = (FontRendererAccessor) font;
        byte[] ascii = readPng(ASCII, 128, 128);
        if (ascii == null) {
            return false;
        }
        pipeline.uploadAscii(ascii);
        pipeline.uploadMetrics(access.rvCharWidth(), access.rvGlyphWidth());
        return true;
    }

    /** Uploads one unicode page. Returns false when the page has no resource —
     * vanilla treats those glyphs as missing too. */
    public static boolean uploadUnicodePage(TextPipeline pipeline, int page) {
        ResourceLocation location = new ResourceLocation(
                String.format("textures/font/unicode_page_%02x.png", page));
        byte[] rgba = readPng(location, 256, 256);
        if (rgba == null) {
            return false;
        }
        pipeline.uploadUnicodePage(page, rgba);
        return true;
    }

    /** Decodes a PNG through the resource manager into tightly packed RGBA
     * bytes. Null when the resource is absent or unreadable. */
    private static byte[] readPng(ResourceLocation location, int width, int height) {
        BufferedImage image;
        try (InputStream in = Minecraft.getMinecraft().getResourceManager().getResource(location).getInputStream()) {
            image = ImageIO.read(in);
        } catch (IOException | RuntimeException e) {
            return null;
        }
        if (image == null || image.getWidth() < width || image.getHeight() < height) {
            return null;
        }
        byte[] rgba = new byte[width * height * 4];
        int at = 0;
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int argb = image.getRGB(x, y);
                rgba[at++] = (byte) (argb >> 16);
                rgba[at++] = (byte) (argb >> 8);
                rgba[at++] = (byte) argb;
                rgba[at++] = (byte) (argb >>> 24);
            }
        }
        return rgba;
    }
}
