/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.geyesborg.rustvulkan;

import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.vertex.VertexFormat;

/**
 * M4 step 1: observe what the game's entity, tile-entity and particle renderers emit each frame.
 * Vanilla model boxes are compiled into GL display lists once ({@code ModelRenderer}) and
 * replayed with {@code callList}, so two things are recorded: list contents at compile time
 * (through {@code Tessellator.draw} while a list is being compiled) and each list call with the
 * state it runs under. Immediate draws (particles, TESRs, item renderers) go through
 * {@code Tessellator.draw} directly.
 *
 * <p>For now this only counts and, with {@code -Drustvulkan.dumpEntities=true}, logs a summary
 * every 100 frames. Sending the data to Rust is the next step.
 */
public final class EntityCapture {

    private static final boolean DUMP = Boolean.getBoolean("rustvulkan.dumpEntities");

    /** Set while RenderGlobal.renderEntities / ParticleManager.renderParticles run. */
    private static boolean inEntityPass;
    /** Display list being compiled by ModelRenderer (0 when none). */
    private static int compilingList;

    private static int frameDraws;
    private static int frameVertices;
    private static int frameListCalls;
    private static int compiledLists;
    private static int frames;

    private EntityCapture() {
    }

    public static void beginEntityPass() {
        inEntityPass = true;
    }

    public static void endEntityPass() {
        inEntityPass = false;
    }

    public static void beginCompile(int list) {
        compilingList = list;
    }

    public static void endCompile() {
        compilingList = 0;
        compiledLists++;
    }

    /** Called at the head of {@code Tessellator.draw}. */
    public static void onDraw(BufferBuilder buffer) {
        if (compilingList != 0) {
            // Box geometry for a model part; recorded once per list.
            return;
        }
        if (!inEntityPass) {
            return;
        }
        VertexFormat format = buffer.getVertexFormat();
        if (format == null || format.getElementCount() == 0) {
            return;
        }
        frameDraws++;
        frameVertices += buffer.getVertexCount();
    }

    /** Called at the head of {@code GlStateManager.callList}. */
    public static void onCallList(int list) {
        if (inEntityPass) {
            frameListCalls++;
        }
    }

    /** Called once per rendered frame (RenderTickEvent END). */
    public static void endFrame() {
        if (DUMP && ++frames % 100 == 0) {
            RustVulkanMod.LOGGER.info("entity capture: {} immediate draws ({} vertices), {} list calls, {} lists compiled",
                    frameDraws, frameVertices, frameListCalls, compiledLists);
        }
        frameDraws = 0;
        frameVertices = 0;
        frameListCalls = 0;
    }

}
