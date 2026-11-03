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
    /** One frame per client tick is recorded (the feed flushes per tick; Rust uses the latest frame). */
    private static boolean armed;
    private static boolean recording;
    /** Display list being compiled by ModelRenderer (0 when none). */
    private static int compilingList;

    private static int frameDraws;
    private static int frameVertices;
    private static int frameListCalls;
    private static int compiledLists;
    private static int frames;
    private static FeedBuffer feed;
    private static final java.nio.FloatBuffer MATRIX = org.lwjgl.BufferUtils.createFloatBuffer(16);
    private static final java.nio.FloatBuffer COLOR = org.lwjgl.BufferUtils.createFloatBuffer(16);
    private static final java.util.Set<Integer> SENT_LISTS = new java.util.HashSet<>();

    private EntityCapture() {
    }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    /** Called once per client tick: the next rendered frame's entity pass is recorded. */
    public static void arm() {
        armed = true;
    }

    public static void beginEntityPass() {
        inEntityPass = true;
        recording = armed;
        armed = false;
        if (recording) {
            frameMarker();
        }
    }

    public static void endEntityPass() {
        inEntityPass = false;
        recording = false;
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
            // Box geometry for a model part; recorded once per list and sent to Rust.
            VertexFormat format = buffer.getVertexFormat();
            if (feed != null && format != null && buffer.getVertexCount() > 0 && SENT_LISTS.add(compilingList)) {
                int bytes = buffer.getVertexCount() * format.getSize();
                byte[] data = new byte[bytes];
                java.nio.ByteBuffer src = buffer.getByteBuffer().duplicate();
                src.position(0);
                src.get(data, 0, bytes);
                int n = format.getElementCount();
                feed.begin(FeedBuffer.TAG_GL_LIST, 24L + 16L * n + 4L + bytes)
                        .putInt(compilingList).putInt(buffer.getDrawMode()).putInt(buffer.getVertexCount())
                        .putInt(format.getSize()).putInt(n);
                for (int i = 0; i < n; i++) {
                    net.minecraft.client.renderer.vertex.VertexFormatElement e = format.getElement(i);
                    feed.putInt(e.getUsage().ordinal()).putInt(e.getType().ordinal()).putInt(e.getElementCount()).putInt(format.getOffset(i));
                }
                feed.putInt(bytes).putBytes(data);
            }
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
        if (!inEntityPass || feed == null) {
            return;
        }
        frameListCalls++;
        if (!recording) {
            return;
        }
        MATRIX.clear();
        org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_MODELVIEW_MATRIX, MATRIX);
        COLOR.clear();
        org.lwjgl.opengl.GL11.glGetFloatv(org.lwjgl.opengl.GL11.GL_CURRENT_COLOR, COLOR);
        int texture = org.lwjgl.opengl.GL11.glGetInteger(org.lwjgl.opengl.GL11.GL_TEXTURE_BINDING_2D);
        feed.begin(FeedBuffer.TAG_LIST_CALL, 8L + 16L * 4 + 6L * 4).putInt(list).putInt(texture);
        for (int i = 0; i < 16; i++) {
            feed.putInt(Float.floatToRawIntBits(MATRIX.get(i)));
        }
        for (int i = 0; i < 4; i++) {
            feed.putInt(Float.floatToRawIntBits(COLOR.get(i)));
        }
        feed.putInt(Float.floatToRawIntBits(net.minecraft.client.renderer.OpenGlHelper.lastBrightnessX))
                .putInt(Float.floatToRawIntBits(net.minecraft.client.renderer.OpenGlHelper.lastBrightnessY));
    }

    /** Marks the start of a frame's entity draws (RenderGlobal.renderEntities head). */
    static void frameMarker() {
        if (feed != null) {
            feed.begin(FeedBuffer.TAG_FRAME, 4).putInt(frames);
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
