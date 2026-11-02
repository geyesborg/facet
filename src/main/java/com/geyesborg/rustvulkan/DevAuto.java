/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.world.storage.ISaveHandler;
import net.minecraft.world.storage.WorldInfo;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;

/**
 * Development automation, driven by {@code rustvulkan-dev.properties} in the game directory
 * (absent in normal use):
 * <ul>
 *   <li>{@code autoJoin=<save folder>}: joins that singleplayer world from the main menu, after
 *       enabling commands in its level.dat;</li>
 *   <li>{@code commands=/a;/b}: run on the integrated server a few seconds after joining.</li>
 * </ul>
 */
public final class DevAuto {

    private final Properties props = new Properties();
    private boolean joined;
    private int ticksInWorld;
    private boolean commandsRun;

    DevAuto() {
        File file = new File(Minecraft.getMinecraft().gameDir, "rustvulkan-dev.properties");
        if (file.isFile()) {
            try (FileInputStream in = new FileInputStream(file)) {
                props.load(in);
                RustVulkanMod.LOGGER.info("Dev automation: {}", props);
                if (Boolean.parseBoolean(props.getProperty("probe", "false"))) {
                    System.setProperty("rustvulkan.probe", "true");
                }
                if (Boolean.parseBoolean(props.getProperty("dumpEntities", "false"))) {
                    System.setProperty("rustvulkan.dumpEntities", "true");
                }
                if (props.getProperty("probeOffset") != null) {
                    System.setProperty("rustvulkan.probeOffset", props.getProperty("probeOffset"));
                }
            } catch (IOException e) {
                RustVulkanMod.LOGGER.warn("Could not read {}", file, e);
            }
        }
    }

    /** Teleports the player into the nearest surface water block within 64 blocks (for water checks). */
    private static void standInNearestWater(Minecraft mc, IntegratedServer server) {
        net.minecraft.util.math.BlockPos origin = new net.minecraft.util.math.BlockPos(mc.player);
        net.minecraft.util.math.BlockPos best = null;
        double bestDistance = Double.MAX_VALUE;
        for (net.minecraft.util.math.BlockPos p : net.minecraft.util.math.BlockPos.getAllInBoxMutable(origin.add(-64, -16, -64), origin.add(64, 16, 64))) {
            if (mc.world.getBlockState(p).getMaterial() == net.minecraft.block.material.Material.WATER
                    && mc.world.isAirBlock(p.up())) {
                double d = p.distanceSq(origin);
                if (d < bestDistance) {
                    bestDistance = d;
                    best = p.toImmutable();
                }
            }
        }
        if (best == null) {
            RustVulkanMod.LOGGER.warn("Dev automation: no surface water within 64 blocks");
            return;
        }
        // Face north, looking 55 degrees down, so water fills the lower view.
        String c = String.format(java.util.Locale.ROOT, "/tp @p %d %d %d 180 55", best.getX(), best.getY(), best.getZ());
        RustVulkanMod.LOGGER.info("Dev automation: nearest water {} -> {}", best, c);
        server.getCommandManager().executeCommand(server, c);
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || props.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        String save = props.getProperty("autoJoin");
        if (!joined && save != null && mc.currentScreen instanceof GuiMainMenu) {
            joined = true;
            ISaveHandler handler = mc.getSaveLoader().getSaveLoader(save, false);
            WorldInfo info = handler.loadWorldInfo();
            if (info == null) {
                RustVulkanMod.LOGGER.warn("Dev automation: no world '{}'", save);
                return;
            }
            info.setAllowCommands(true);
            handler.saveWorldInfo(info);
            handler.flush();
            RustVulkanMod.LOGGER.info("Dev automation: joining '{}' with commands enabled", save);
            mc.launchIntegratedServer(save, info.getWorldName(), null);
        }
        IntegratedServer server = mc.getIntegratedServer();
        String commands = props.getProperty("commands");
        if (!commandsRun && commands != null && mc.world != null && mc.player != null && server != null) {
            if (++ticksInWorld >= 60) {
                commandsRun = true;
                for (String command : commands.split(";")) {
                    String c = command.trim();
                    if (!c.isEmpty()) {
                        RustVulkanMod.LOGGER.info("Dev automation: {}", c);
                        server.getCommandManager().executeCommand(server, c);
                    }
                }
                if (Boolean.parseBoolean(props.getProperty("standInWater", "false"))) {
                    standInNearestWater(mc, server);
                }
            }
        }
    }

}
