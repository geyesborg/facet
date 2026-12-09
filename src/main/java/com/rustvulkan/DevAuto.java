/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.Properties;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiMainMenu;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.integrated.IntegratedServer;
import net.minecraft.util.math.BlockPos;
import java.util.Map;
import net.minecraft.util.text.ITextComponent;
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
 *   <li>{@code timedCommands=600:/a;1200:/b}: each runs once, that many client ticks after
 *       {@code commands} (e.g. scripted dimension changes for join/transition timing).</li>
 * </ul>
 */
public final class DevAuto {

    private final Properties props = new Properties();
    private boolean joined;
    private int ticksInWorld;
    private int baselineTicks;
    private int sceneBTicks;
    private boolean commandsRun;
    private int timedTicks;
    private static boolean crackLogged;

    /** Sender for {@code repeatCommands} that swallows all feedback — the vanilla
     * {@code MinecraftServer} sender logs every result unconditionally, which
     * turns a per-tick command rig into log spam. */
    private static final class SilentSender implements ICommandSender {
        private final MinecraftServer server;

        SilentSender(MinecraftServer server) {
            this.server = server;
        }

        @Override
        public String getName() {
            return "devauto";
        }

        @Override
        public net.minecraft.world.World getEntityWorld() {
            return server.getEntityWorld();
        }

        @Override
        public MinecraftServer getServer() {
            return server;
        }

        @Override
        public boolean canUseCommand(int permLevel, String commandName) {
            return true;
        }

        @Override
        public boolean sendCommandFeedback() {
            return false;
        }

        @Override
        public void sendMessage(ITextComponent component) {
        }
    }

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
                if (Boolean.parseBoolean(props.getProperty("stats", "false"))) {
                    System.setProperty("rustvulkan.stats", "true");
                }
                if (Boolean.parseBoolean(props.getProperty("drawprobe", "false"))) {
                    System.setProperty("rustvulkan.drawprobe", "true");
                }
                EntityRepeat.enabled = Boolean.parseBoolean(props.getProperty("entityRepeat", "false"));
                CaptureTimer.enabled = Boolean.parseBoolean(props.getProperty("logFps", "false"));
                GuiStats.enabled = Boolean.parseBoolean(props.getProperty("guiStats", "false"));
                if (props.getProperty("probeOffset") != null) {
                    System.setProperty("rustvulkan.probeOffset", props.getProperty("probeOffset"));
                }
            } catch (IOException e) {
                RustVulkanMod.LOGGER.warn("Could not read {}", file, e);
            }
        }
    }

    /** Times the GL state queries the capture hooks rely on (ns per call, second pass after JIT warm-up). */
    private static void glBench() {
        final int n = 20000;
        java.nio.FloatBuffer matrix = org.lwjgl.BufferUtils.createFloatBuffer(16);
        int previousUnit = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL13.GL_ACTIVE_TEXTURE);
        long[] ns = new long[5];
        for (int round = 0; round < 2; round++) {
            long t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                org.lwjgl.opengl.GL11.glIsEnabled(org.lwjgl.opengl.GL11.GL_BLEND);
            }
            ns[0] = System.nanoTime() - t;
            t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_BLEND_SRC);
            }
            ns[1] = System.nanoTime() - t;
            t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                matrix.clear();
                org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_MODELVIEW_MATRIX, matrix);
            }
            ns[2] = System.nanoTime() - t;
            t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                org.lwjgl.opengl.GL13.glActiveTexture(org.lwjgl.opengl.GL13.GL_TEXTURE0 + (i & 1));
            }
            ns[3] = System.nanoTime() - t;
            t = System.nanoTime();
            for (int i = 0; i < n; i++) {
                org.lwjgl.opengl.GL11.glGetTexEnvi(0x2300, 0x2200);
            }
            ns[4] = System.nanoTime() - t;
        }
        org.lwjgl.opengl.GL13.glActiveTexture(previousUnit);
        RustVulkanMod.LOGGER.info("GL query cost ns/call: glIsEnabled {}, glGetInteger {}, glGetFloatv(matrix) {}, glActiveTexture {}, glGetTexEnvi {}",
                ns[0] / n, ns[1] / n, ns[2] / n, ns[3] / n, ns[4] / n);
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

    /** {@code worldTextTest=x,y,z} in the dev properties: draws a vanilla
     * nameplate-style label at that world position from a
     * {@code RenderWorldLastEvent} handler, the way a mod's floating text is
     * drawn (not through an entity's nameplate). */
    private static volatile String worldTextTest;

    @SubscribeEvent
    public void onRenderWorldLast(net.minecraftforge.client.event.RenderWorldLastEvent event) {
        String spec = worldTextTest;
        if (spec == null) {
            return;
        }
        try {
            String[] parts = spec.split(",");
            Minecraft mc = Minecraft.getMinecraft();
            net.minecraft.client.renderer.entity.RenderManager manager = mc.getRenderManager();
            net.minecraft.client.renderer.EntityRenderer.drawNameplate(mc.fontRenderer, "World text Test 123 \u00a7cred \u00a7lbold",
                    (float) (Double.parseDouble(parts[0].trim()) - manager.viewerPosX),
                    (float) (Double.parseDouble(parts[1].trim()) - manager.viewerPosY),
                    (float) (Double.parseDouble(parts[2].trim()) - manager.viewerPosZ),
                    0, manager.playerViewY, manager.playerViewX, false, false);
        } catch (RuntimeException malformed) {
            worldTextTest = null;
        }
    }

    @SubscribeEvent
    public void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END || props.isEmpty()) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (CaptureTimer.enabled && Boolean.getBoolean("rustvulkan.disable") && mc.world != null
                && ++baselineTicks % 200 == 0) {
            RustVulkanMod.LOGGER.info("capture cost: fps {} (renderer disabled, vanilla baseline)", Minecraft.getDebugFPS());
        }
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
                // Run on the server thread: the integrated server ticks even while
                // the client is unfocused (pauseOnLostFocus off), and commands like
                // /summon mutate server state (EntityTracker) it iterates.
                server.addScheduledTask(() -> {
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
                });
            }
        }
        // The timer keeps counting after leaving the world (pause → title screen):
        // only open the scene while there is still a player to open it for.
        if (commandsRun && sceneBTicks >= 0 && ++sceneBTicks == 700 && mc.player != null
                && Boolean.parseBoolean(props.getProperty("sceneB", "false"))) {
            // 35 s after the commands: F3 overlay plus the creative inventory, the heavy
            // GUI scene used to compare fps between builds.
            RustVulkanMod.LOGGER.info("Dev automation: scene B (F3 + creative inventory)");
            mc.gameSettings.showDebugInfo = true;
            mc.displayGuiScreen(new net.minecraft.client.gui.inventory.GuiContainerCreative(mc.player));
        }
        if (commandsRun && sceneBTicks == 100 && Boolean.parseBoolean(props.getProperty("glBench", "false"))) {
            glBench();
        }
        String timed = props.getProperty("timedCommands");
        if (commandsRun && timed != null && server != null) {
            int now = ++timedTicks;
            for (String entry : timed.split(";")) {
                int colon = entry.indexOf(':');
                if (colon > 0 && Integer.parseInt(entry.substring(0, colon).trim()) == now) {
                    String c = entry.substring(colon + 1).trim();
                    RustVulkanMod.LOGGER.info("Dev automation (tick {}): {}", now, c);
                    if (c.equals("entities")) {
                        // What is around the player, as the client sees it:
                        // identifies things in a screenshot without guessing.
                        for (net.minecraft.entity.Entity e : mc.world.loadedEntityList) {
                            if (e != mc.player && e.getDistanceSq(mc.player) < 100.0) {
                                RustVulkanMod.LOGGER.info("Dev entities: {} at {} {} {} {}",
                                        e.getClass().getSimpleName(), String.format("%.1f", e.posX),
                                        String.format("%.1f", e.posY), String.format("%.1f", e.posZ),
                                        e instanceof net.minecraft.entity.item.EntityItem item
                                                ? item.getItem().toString() : "");
                            }
                        }
                        try {
                            java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
                            for (java.lang.reflect.Field f : mc.effectRenderer.getClass().getDeclaredFields()) {
                                f.setAccessible(true);
                                Object v = f.get(mc.effectRenderer);
                                if (v instanceof Object[] outer) {
                                    for (Object mid : outer) {
                                        if (mid instanceof Object[] inner) {
                                            for (Object q : inner) {
                                                if (q instanceof java.util.Collection<?> list) {
                                                    for (Object particle : list) {
                                                        kinds.merge(particle.getClass().getName(), 1, Integer::sum);
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            RustVulkanMod.LOGGER.info("Dev entities: particles {}", kinds);
                            net.minecraft.util.math.BlockPos centre = mc.player.getPosition();
                            for (net.minecraft.util.math.BlockPos at : net.minecraft.util.math.BlockPos
                                    .getAllInBox(centre.add(-4, -1, -4), centre.add(4, 2, 4))) {
                                net.minecraft.block.state.IBlockState state = mc.world.getBlockState(at);
                                if (state.getBlock() != net.minecraft.init.Blocks.AIR
                                        && state.getBlock() != net.minecraft.init.Blocks.STONE) {
                                    RustVulkanMod.LOGGER.info("Dev entities: block {} at {}", state, at);
                                }
                            }
                            for (net.minecraft.entity.Entity e : mc.world.loadedEntityList) {
                                if (e != mc.player && e.getDistanceSq(mc.player) < 400.0) {
                                    RustVulkanMod.LOGGER.info("Dev entities: near {} at {} {} {}",
                                            e.getClass().getSimpleName(), String.format("%.1f", e.posX),
                                            String.format("%.1f", e.posY), String.format("%.1f", e.posZ));
                                }
                            }
                            RustVulkanMod.LOGGER.info("Dev entities: player effects {} riding {} passengers {}",
                                    mc.player.getActivePotionEffects(), mc.player.getRidingEntity(),
                                    mc.player.getPassengers());
                        } catch (ReflectiveOperationException | RuntimeException unreadable) {
                            RustVulkanMod.LOGGER.info("Dev entities: particles unreadable {}", unreadable.toString());
                        }
                        for (net.minecraft.tileentity.TileEntity te : mc.world.loadedTileEntityList) {
                            if (te.getPos().distanceSq(mc.player.getPosition()) < 100.0) {
                                RustVulkanMod.LOGGER.info("Dev entities: tile {} at {}",
                                        te.getClass().getSimpleName(), te.getPos());
                            }
                        }
                        continue;
                    }
                    if (c.equals("screenshot")) {
                        // The game's own F2 path (screenshots/ in the game
                        // directory): the same image source in the vanilla
                        // reference run and with the renderer on, without
                        // sending keys to whatever window has focus.
                        mc.ingameGUI.getChatGUI().printChatMessage(net.minecraft.util.ScreenShotHelper
                                .saveScreenshot(mc.gameDir, mc.displayWidth, mc.displayHeight, mc.getFramebuffer()));
                        continue;
                    }
                    server.addScheduledTask(() -> server.getCommandManager().executeCommand(server, c));
                }
            }
        }
        worldTextTest = props.getProperty("worldTextTest");
        String crackTest = props.getProperty("crackTest");
        if (crackTest != null && mc.world != null && mc.player != null) {
            String[] parts = crackTest.split(",");
            BlockPos pos = new BlockPos(Integer.parseInt(parts[0].trim()), Integer.parseInt(parts[1].trim()),
                    Integer.parseInt(parts[2].trim()));
            int stage = parts.length > 3 ? Integer.parseInt(parts[3].trim()) : 5;
            com.rustvulkan.mixin.RenderGlobalAccessor access = (com.rustvulkan.mixin.RenderGlobalAccessor) mc.renderGlobal;
            Map<Integer, net.minecraft.client.renderer.DestroyBlockProgress> damaged = access.rvDamagedBlocks();
            net.minecraft.client.renderer.DestroyBlockProgress progress = damaged.get(mc.player.getEntityId());
            if (progress == null || !progress.getPosition().equals(pos)) {
                progress = new net.minecraft.client.renderer.DestroyBlockProgress(mc.player.getEntityId(), pos);
                damaged.put(mc.player.getEntityId(), progress);
            }
            progress.setPartialBlockDamage(stage);
            progress.setCloudUpdateTick(access.getRvCloudTickCounter());
            if (!crackLogged) {
                crackLogged = true;
                RustVulkanMod.LOGGER.info("crackTest: injected damage at {} stage {} key {}", pos, stage, mc.player.getEntityId());
            }
        }
        if (props.getProperty("autoRespawn") != null && mc.world != null && mc.player != null
                && !mc.player.isEntityAlive()) {
            mc.player.respawnPlayer();
        }
        // hurtTest=<radius>: every few ticks, set the nearest living entity's
        // client-side hurtTime so the damage overlay flashes — visual
        // verification of the entity hurt overlay without input injection.
        String hurtTest = props.getProperty("hurtTest");
        if (hurtTest != null && mc.world != null && mc.player != null
                && mc.world.getTotalWorldTime() % 8 == 0) {
            double radius = Double.parseDouble(hurtTest.trim());
            net.minecraft.entity.EntityLivingBase nearest = null;
            double best = radius * radius;
            for (net.minecraft.entity.Entity entity : mc.world.loadedEntityList) {
                if (entity instanceof net.minecraft.entity.EntityLivingBase living
                        && entity != mc.player && !living.isChild()) {
                    double dist = entity.getDistanceSq(mc.player);
                    if (dist < best) {
                        best = dist;
                        nearest = living;
                    }
                }
            }
            if (nearest != null) {
                nearest.hurtTime = 10;
                nearest.maxHurtTime = 10;
            }
        }
        String repeatCommands = props.getProperty("repeatCommands");
        if (repeatCommands != null && mc.world != null && mc.player != null && server != null) {
            int interval = Integer.parseInt(props.getProperty("repeatInterval", "60"));
            if (interval > 0 && mc.world.getTotalWorldTime() % interval == 0) {
                ICommandSender sender = new SilentSender(server);
                server.addScheduledTask(() -> {
                    for (String command : repeatCommands.split(";")) {
                        String c = command.trim();
                        if (!c.isEmpty()) {
                            server.getCommandManager().executeCommand(sender, c);
                        }
                    }
                });
            }
        }
    }

}
