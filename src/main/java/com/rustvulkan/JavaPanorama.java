/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import com.rustvulkan.javagpu.PanoramaPipeline;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraft.client.resources.IResource;
import net.minecraft.client.resources.IResourceManager;
import net.minecraft.util.ResourceLocation;

import java.awt.image.BufferedImage;
import java.lang.foreign.MemorySegment;
import java.util.Arrays;

/**
 * Java-renderer main-menu panorama. {@code GuiMainMenu.renderSkybox} HEAD asks
 * {@link #replace}; when it answers true vanilla's eight GL passes are
 * cancelled and {@link PanoramaPipeline} draws the same image behind the
 * frame's GUI. Anything it cannot reproduce (a face set that fails to load,
 * another mod patching the menu class) declines and vanilla runs.
 *
 * <p>The faces come from the resource manager, so resource packs and mods
 * that swap {@code TITLE_PANORAMA_PATHS} work; a resource reload re-reads them.
 */
public final class JavaPanorama {
    private static PanoramaPipeline pipeline;
    private static ResourceLocation[] loadedFor;
    /** The face set last tried and failed: not retried until a resource reload. */
    private static ResourceLocation[] failedFor;
    private static boolean listening;
    private static boolean pending;
    private static float timer;
    private static float width;
    private static float height;

    private JavaPanorama() {
    }

    public static void attach(PanoramaPipeline target) {
        pipeline = target;
    }

    public static void detach() {
        pipeline = null;
        pending = false;
        loadedFor = null;
    }

    /** {@code renderSkybox} HEAD (client thread): true when this frame's
     * panorama is drawn natively and vanilla's may be cancelled. */
    public static boolean replace(float panoramaTimer, int guiWidth, int guiHeight, ResourceLocation[] faces) {
        PanoramaPipeline target = pipeline;
        if (target == null || !JavaGpuProbe.active() || faces == null || faces.length != 6
                || !Float.isFinite(panoramaTimer) || guiWidth <= 0 || guiHeight <= 0
                || GuiCapture.panoramaForeign()) {
            return false;
        }
        if (!listening) {
            listening = true;
            IResourceManager manager = Minecraft.getMinecraft().getResourceManager();
            if (manager instanceof IReloadableResourceManager reloadable) {
                // Runs once on registration too; nothing is loaded yet then.
                reloadable.registerReloadListener(reloaded -> {
                    loadedFor = null;
                    failedFor = null;
                    PanoramaPipeline current = pipeline;
                    if (current != null) {
                        current.dropFaces();
                    }
                });
            }
        }
        if (!Arrays.equals(faces, loadedFor)) {
            if (Arrays.equals(faces, failedFor) || !load(target, faces)) {
                return false;
            }
        }
        timer = panoramaTimer;
        width = guiWidth;
        height = guiHeight;
        pending = true;
        return true;
    }

    private static boolean load(PanoramaPipeline target, ResourceLocation[] faces) {
        int[][] argb = new int[6][];
        int[] widths = new int[6];
        int[] heights = new int[6];
        try {
            IResourceManager manager = Minecraft.getMinecraft().getResourceManager();
            for (int i = 0; i < 6; i++) {
                try (IResource resource = manager.getResource(faces[i])) {
                    BufferedImage image = javax.imageio.ImageIO.read(resource.getInputStream());
                    if (image == null || image.getWidth() <= 0 || image.getHeight() <= 0) {
                        throw new java.io.IOException("undecodable image " + faces[i]);
                    }
                    widths[i] = image.getWidth();
                    heights[i] = image.getHeight();
                    argb[i] = image.getRGB(0, 0, widths[i], heights[i], null, 0, widths[i]);
                }
            }
            target.setFaces(argb, widths, heights);
        } catch (Throwable t) {
            failedFor = faces.clone();
            loadedFor = null;
            RustVulkanMod.LOGGER.warn("Panorama faces {} unavailable; the menu background stays on the vanilla path",
                    Arrays.toString(faces), t);
            return false;
        }
        loadedFor = faces.clone();
        failedFor = null;
        RustVulkanMod.LOGGER.info("java panorama: faces loaded {}", Arrays.toString(faces));
        return true;
    }

    /** Probe, before the main pass: the offscreen cube and blur passes. */
    public static void render(MemorySegment encoder) {
        PanoramaPipeline target = pipeline;
        if (pending && target != null) {
            target.render(encoder, timer, width, height);
        }
    }

    /** Probe, first draw of the main pass: vanilla draws the skybox before
     * anything else on the menu. */
    public static void draw(MemorySegment pass) {
        PanoramaPipeline target = pipeline;
        if (pending && target != null) {
            target.draw(pass);
        }
    }

    /** The probe consumed the frame (presented or skipped). */
    public static void endFrame() {
        pending = false;
    }
}
