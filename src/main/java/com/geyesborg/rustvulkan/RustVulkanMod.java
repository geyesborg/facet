/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.IReloadableResourceManager;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.common.event.FMLPreInitializationEvent;

@Mod(modid = "@{MOD_ID}", name = "@{MOD_NAME}", version = "@{MOD_VERSION}", acceptedMinecraftVersions = "[1.12.2]")
public class RustVulkanMod {

    public static final Logger LOGGER = LogManager.getLogger("@{MOD_NAME}");

    @Mod.EventHandler
    public void preInit(FMLPreInitializationEvent event) {
        if (event.getSide().isClient() && NativeRender.load()) {
            WorldFeed feed = new WorldFeed();
            EntityCapture.attach(feed.feed());
            MinecraftForge.EVENT_BUS.register(feed);
            MinecraftForge.EVENT_BUS.register(TintProbe.listener());
            MinecraftForge.EVENT_BUS.register(new DevAuto());
            // Resource packs / F3+T: rebuild the mirror so Rust re-reads textures, models and colours.
            ((IReloadableResourceManager) Minecraft.getMinecraft().getResourceManager())
                    .registerReloadListener(manager -> feed.onResourcesReloaded());
        }
    }

}
