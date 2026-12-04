/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLConstructionEvent;

@Mod(modid = "@{MOD_ID}", name = "@{MOD_NAME}", version = "@{MOD_VERSION}", acceptedMinecraftVersions = "[1.12.2]")
public class RustVulkanMod {

    public static final Logger LOGGER = LogManager.getLogger("@{MOD_NAME}");

    /** The owning feed, for {@link NativeRender}'s drop-recovery callbacks. */
    private static WorldFeed worldFeed;

    /** {@link NativeRender} reports dropped records here: the feed resends retained state. */
    static void feedRecovery(boolean framing) {
        WorldFeed feed = worldFeed;
        if (feed != null) {
            feed.feedRecovery(framing);
        }
    }

    /** Menus read assets too (the native panorama): send the roots if no world has yet. */
    static void ensureAssetRoots() {
        WorldFeed feed = worldFeed;
        if (feed != null) {
            feed.ensureAssetRoots();
        }
    }

    /** Ships one asset file (+ its {@code .mcmeta}) resolved by the resource
     *  manager — the Java-delivered store that replaced Rust's jar scan. */
    static void ensureAssetFile(String path) {
        WorldFeed feed = worldFeed;
        if (feed != null) {
            feed.ensureAssetFile(path);
        }
    }

    /** {@code LoadingScreenRenderer.func_73718_a} fires inside {@code loadWorld}'s
     * blocking wait: stream already-loaded sections there instead of arriving at
     * the first real frame with an empty pipeline. */
    static void pumpWorldFeed() {
        EntityTextures.prewarmAtlas();
        WorldFeed feed = worldFeed;
        if (feed != null) {
            feed.drainDirty();
        }
    }

    /** True while a join/dimension flood has hundreds of sections queued —
     * the tick-catchup cap in {@code MinecraftMixin} trades sim speed for
     * frame rate exactly then. */
    public static boolean deepBacklog() {
        WorldFeed feed = worldFeed;
        return feed != null && feed.deepBacklog();
    }

    @Mod.EventHandler
    public void construction(FMLConstructionEvent event) {
        // Earliest lifecycle point: construction runs before the first resource
        // reload and before preInit, so the feed records land before the splash
        // needs them instead of ~1-2 s in. The resource manager is still empty
        // here — the classpath fallback covers that window.
        if (event.getSide().isClient() && NativeRender.load()) {
            WorldFeed feed = new WorldFeed();
            worldFeed = feed;
            EntityCapture.attach(feed.feed());
            GuiCapture.attach(feed.feed());
            CameraCapture.attach(feed);
            NativeDamage.attach(feed);
            MinecraftForge.EVENT_BUS.register(feed);
            MinecraftForge.EVENT_BUS.register(TintProbe.listener());
            MinecraftForge.EVENT_BUS.register(new DevAuto());
            // Ship the fixed asset set up front, and flush now — no frame-end
            // flush runs this early, so the records would sit in the buffer
            // past the splash's first frames.
            feed.ensureAssetRoots();
            feed.feed().flush();
            // Resource packs / F3+T: rebuild the mirror so Rust re-reads textures, models and colours.
            ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                    .registerReloadListener(manager -> feed.onResourcesReloaded());
        } else if (event.getSide().isClient() && Boolean.getBoolean("rustvulkan.disable")) {
            // Vanilla baseline for fps comparisons: the dev rig still joins the world and logs fps.
            MinecraftForge.EVENT_BUS.register(new DevAuto());
        }
    }

}
