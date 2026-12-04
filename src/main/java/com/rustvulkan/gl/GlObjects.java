/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.gl;

import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

/**
 * Java-owned GL object bookkeeping, fed in both modes by the resource calls
 * that elision never skips: framebuffer colour attachments ({@code GuiCapture}'s
 * offscreen lane), VBO byte copies ({@code GlProxy}'s pointer-API decode) and
 * the object binding fields {@link GlState} falls back to in real-GL mode.
 * Per-draw state tracking lives in {@link GlMirror} (real-GL) or the native
 * block (stub); these tables describe objects, not draw state.
 *
 * <p>Raw-GL call sites only: vanilla Framebuffer internals are untransformed
 * and ride the FramebufferMixin path, so these never double-fire. Mutators
 * bump the mirror's cold counters so real-GL capture keys notice the change;
 * in stub mode the bump writes dormant fields the block's own versions cover.
 */
public final class GlObjects {

    // ----- framebuffer objects ------------------------------------------------

    /** Bound draw/read framebuffer objects (0 = window surface). */
    public static int drawFramebuffer;
    public static int readFramebuffer;
    /** Colour-attachment texture (GL name) per raw FBO — absent/0 = none. */
    public static final java.util.HashMap<Integer, Integer> fboColor = new java.util.HashMap<>();

    public static void bindFramebuffer(int target, int fbo) {
        GlMirror.bumpCold();
        if (target == GL30.GL_READ_FRAMEBUFFER) {
            readFramebuffer = fbo;
        } else if (target == GL30.GL_DRAW_FRAMEBUFFER) {
            drawFramebuffer = fbo;
        } else {
            drawFramebuffer = fbo;
            readFramebuffer = fbo;
        }
    }

    public static void deleteFramebuffer(int id) {
        GlMirror.bumpCold();
        fboColor.remove(id);
        // Deleting a bound FBO unbinds it in the driver — the bookkeeping follows
        // so offscreen() doesn't stay latched on a dead target.
        if (drawFramebuffer == id) {
            drawFramebuffer = 0;
        }
        if (readFramebuffer == id) {
            readFramebuffer = 0;
        }
    }

    private static int boundFor(int target) {
        return target == GL30.GL_READ_FRAMEBUFFER ? readFramebuffer : drawFramebuffer;
    }

    public static void framebufferTexture(int target, int attachment, int tex) {
        GlMirror.bumpCold();
        if (attachment == GL30.GL_COLOR_ATTACHMENT0) {
            fboColor.put(boundFor(target), tex);
        }
    }

    /** Colour renderbuffer attachments aren't GPU-lane targets. */
    public static void framebufferRenderbuffer(int target, int attachment) {
        GlMirror.bumpCold();
        if (attachment == GL30.GL_COLOR_ATTACHMENT0) {
            fboColor.remove(boundFor(target));
        }
    }

    // ----- vertex buffers ------------------------------------------------------

    /** Bound GL_ARRAY_BUFFER / GL_ELEMENT_ARRAY_BUFFER and their contents.
     * A null byte[] means the upload came through the size-only glBufferData
     * form, an oversized upload, or an untracked map — VBO draws then keep
     * the old invisible path. Contents are budgeted access-order: vanilla
     * terrain VBOs (which never reach a transformed draw site) can cycle
     * through without growing the table without bound. */
    public static int boundArrayBuffer;
    public static int boundElementBuffer;
    private static final long BUFFER_BUDGET = 64L << 20;
    private static long mirroredBytes;

    public static final java.util.LinkedHashMap<Integer, byte[]> buffers =
            new java.util.LinkedHashMap<>(64, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(java.util.Map.Entry<Integer, byte[]> e) {
                    if (mirroredBytes > BUFFER_BUDGET) {
                        byte[] v = e.getValue();
                        mirroredBytes -= v == null ? 0 : v.length;
                        return true;
                    }
                    return false;
                }
            };

    private static java.nio.ByteBuffer mappedBuffer;

    public static void bindBuffer(int target, int id) {
        GlMirror.bumpCold();
        if (target == GL15.GL_ELEMENT_ARRAY_BUFFER) {
            boundElementBuffer = id;
        } else if (target == GL15.GL_ARRAY_BUFFER) {
            boundArrayBuffer = id;
        }
    }

    private static int bufferFor(int target) {
        return target == GL15.GL_ELEMENT_ARRAY_BUFFER ? boundElementBuffer : boundArrayBuffer;
    }

    public static void deleteBuffer(int id) {
        GlMirror.bumpCold();
        byte[] old = buffers.remove(id);
        mirroredBytes -= old == null ? 0 : old.length;
        if (boundArrayBuffer == id) {
            boundArrayBuffer = 0;
        }
        if (boundElementBuffer == id) {
            boundElementBuffer = 0;
        }
    }

    public static void bufferData(int target, byte[] data) {
        GlMirror.bumpCold();
        byte[] old = buffers.put(bufferFor(target), data);
        mirroredBytes += (data == null ? 0 : data.length) - (old == null ? 0 : old.length);
    }

    public static void bufferSubData(int target, long offset, byte[] data) {
        GlMirror.bumpCold();
        if (data == null) {
            return;
        }
        byte[] cur = buffers.get(bufferFor(target));
        int at = (int) offset;
        int len = cur == null ? 0 : Math.min(data.length, cur.length - at);
        if (at >= 0 && len > 0) {
            System.arraycopy(data, 0, cur, at, len);
        }
    }

    private static long mappedOffset;
    private static int mappedId;

    /** The buffer bound at MAP time — a mod may rebind before unmapping. */
    public static void mapBuffer(int target, long offset, java.nio.ByteBuffer mapped) {
        GlMirror.bumpCold();
        mappedBuffer = mapped;
        mappedId = bufferFor(target);
        mappedOffset = offset;
    }

    public static void unmapBuffer() {
        GlMirror.bumpCold();
        if (mappedBuffer == null) {
            return;
        }
        byte[] cur = buffers.get(mappedId);
        int at = (int) mappedOffset;
        if (cur != null && at >= 0 && at < cur.length) {
            // clear(): mods leave the position wherever their writes ended —
            // read the whole mapped range back regardless.
            java.nio.ByteBuffer dup = mappedBuffer.duplicate();
            dup.clear();
            dup.get(cur, at, Math.min(dup.remaining(), cur.length - at));
        }
        mappedBuffer = null;
    }

    private GlObjects() {
    }
}
