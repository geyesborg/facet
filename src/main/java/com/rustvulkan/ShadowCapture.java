/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.HashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;

import net.minecraft.client.renderer.BufferBuilder;

/**
 * Retained ground shadows: vanilla {@code Render.renderShadow} still builds the
 * POSITION_TEX_COLOR quad, all size/child/distance/brightness/Forge decisions stay
 * in Java; the BufferBuilder geometry is captured onto a stable native handle and
 * only the actual {@code glDrawArrays} is suppressed — for entities whose body is
 * already natively rendered, and only when the dynamic capture fully succeeded.
 * Every unsupported draw keeps the vanilla fallback visible. The reset lifecycle
 * emits no records: native-side state is cleared by the same resetWorld records.
 */
public final class ShadowCapture {

    private static FeedBuffer feed;
    private static final Map<Integer, EntityCapture.DynamicMesh> MESHES = new HashMap<>();
    private static final Set<Integer> SEEN = new HashSet<>();
    private static int currentEntity;
    private static boolean replaced;
    private static int depth;
    private static boolean pendingSkip;

    private ShadowCapture() { }

    static void attach(FeedBuffer target) {
        feed = target;
    }

    /** Clears only the in-flight scope (bounds exception leaks); seen set and the
     * retained mesh cache survive. */
    static void clearScope() {
        depth = 0;
        pendingSkip = false;
        currentEntity = 0;
        replaced = false;
    }

    /** Real recorded frames only (entity-pass marker, before the pose record). */
    static void beginFrame() {
        SEEN.clear();
        clearScope();
    }

    /** HEAD of {@code Render.renderShadow}: only the outermost call scopes an entity. */
    public static void begin(int entity, boolean replacing) {
        depth++;
        if (depth == 1) {
            currentEntity = entity;
            replaced = replacing;
        }
    }

    public static void end() {
        if (depth > 0) {
            depth--;
        }
        if (depth == 0) {
            pendingSkip = false;
        }
    }

    /** Inside a {@code Render.renderShadow} scope: its draws are already emitted by
     * the shadow path, so the generic entity-pass emitter must skip them. */
    static boolean scoped() {
        return depth > 0;
    }

    /** Each Tessellator draw inside the shadow scope: the FIRST thing is clearing a
     * pending suppression, so a failed capture can never skip the fallback draw. */
    public static void onDraw(BufferBuilder buffer) {
        pendingSkip = false;
        if (feed == null || depth != 1 || !EntityCapture.recording() || buffer == null || buffer.getVertexCount() <= 0) {
            return;
        }
        SEEN.add(currentEntity);
        EntityCapture.DynamicMesh mesh = MESHES.computeIfAbsent(currentEntity,
                id -> new EntityCapture.DynamicMesh(EntityCapture.reserveMesh()));
        pendingSkip = EntityCapture.captureDynamic(mesh, buffer) && replaced;
    }

    /** The uploader redirects its real glDrawArrays here; only a successful capture
     * of a replaced body suppresses this one call. */
    public static boolean consumeSuppression() {
        boolean skip = pendingSkip;
        pendingSkip = false;
        return skip;
    }

    public static void afterDraw() {
        pendingSkip = false;
    }

    /** Before EntityTextures.finishFrame: retire meshes whose entity drew no shadow
     * this frame (one RESET each), then forget them. */
    static void finishFrame() {
        if (feed == null) {
            MESHES.clear();
            return;
        }
        var it = MESHES.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            if (!SEEN.contains(entry.getKey())) {
                entry.getValue().retire(feed);
                it.remove();
            }
        }
    }

    /** World/reset lifecycle: forget everything without emitting records. */
    static void reset() {
        MESHES.clear();
        SEEN.clear();
        clearScope();
    }
}
