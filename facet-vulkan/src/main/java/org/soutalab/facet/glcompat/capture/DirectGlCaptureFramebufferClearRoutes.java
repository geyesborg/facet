package org.soutalab.facet.glcompat.capture;

import java.util.function.IntConsumer;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.FramebufferClearState;

/**
 * The {@code glClearBuffer*} route answers split out of {@link DirectGlCaptureEntry}
 * (issue #449): the per-draw-buffer colour, depth, stencil and depth/stencil clears.
 *
 * <p>Pure structural split, no behaviour change: the moved bodies are verbatim. The
 * entry keeps the {@code installed} resolution and hands its private clear latch to
 * the owner as an {@link IntConsumer} (null when no entry is installed), so the owner
 * works on already resolved inputs exactly like {@code DirectGlCaptureBufferRoutes}.
 */
final class DirectGlCaptureFramebufferClearRoutes {

    /** {@code glClearBufferfv}: colour or depth, with the caller's value. */
    static void clearBufferfv(int buffer, int drawBuffer, long value, IntConsumer clearRecorder) {
        if (DirectGlDispatcher.inLane3()) {
            if (value != 0L && (buffer == 0x1800 || buffer == 0x1801)) { // GL_COLOR or GL_DEPTH
                DirectGlExecutor.EXECUTOR.clearBufferfv(buffer, drawBuffer,
                        MemoryUtil.memFloatBuffer(value, buffer == 0x1800 ? 4 : 1));
            }
            return;
        }
        if (clearRecorder == null || value == 0L) {
            return;
        }
        if (buffer == 0x1800) { // GL_COLOR
            float red = MemoryUtil.memGetFloat(value);
            float green = MemoryUtil.memGetFloat(value + 4L);
            float blue = MemoryUtil.memGetFloat(value + 8L);
            float alpha = MemoryUtil.memGetFloat(value + 12L);
            FramebufferClearState clear = FramebufferClearState.current();
            float oldRed = clear.red(), oldGreen = clear.green(), oldBlue = clear.blue(), oldAlpha = clear.alpha();
            try {
                clear.clearColor(red, green, blue, alpha);
                clearRecorder.accept(0x4000);
            } finally {
                clear.clearColor(oldRed, oldGreen, oldBlue, oldAlpha);
            }
        } else if (buffer == 0x1801) { // GL_DEPTH
            double depth = MemoryUtil.memGetFloat(value);
            FramebufferClearState clear = FramebufferClearState.current();
            double old = clear.depth();
            try {
                clear.clearDepth(depth);
                clearRecorder.accept(0x0100);
            } finally {
                clear.clearDepth(old);
            }
        }
    }

    /** {@code glClearBufferiv}. */
    static void clearBufferiv(int buffer, int drawBuffer, long value, IntConsumer clearRecorder) {
        if (DirectGlDispatcher.inLane3()) {
            if (value != 0L && buffer == 0x1802) { // GL_STENCIL
                DirectGlExecutor.EXECUTOR.clearBufferiv(buffer, drawBuffer,
                        MemoryUtil.memIntBuffer(value, 1));
            }
            return;
        }
        clearBufferfv(buffer, drawBuffer, value, clearRecorder);
    }

    /** {@code glClearBufferuiv}. */
    static void clearBufferuiv(int buffer, int drawBuffer, long value, IntConsumer clearRecorder) {
        if (!DirectGlDispatcher.inLane3()) {
            clearBufferfv(buffer, drawBuffer, value, clearRecorder);
        }
        // Lane 3's framebuffer colors are normalized, so it has no unsigned integer color target.
    }

    /** {@code glClearBufferfi}: the depth/stencil pair clear. */
    static void clearBufferfi(int buffer, int drawBuffer, float depth, int stencil, IntConsumer clearRecorder) {
        if (DirectGlDispatcher.inLane3()) {
            DirectGlExecutor.EXECUTOR.clearBufferfi(buffer, drawBuffer, depth, stencil);
            return;
        }
        if (clearRecorder == null || buffer != 0x84F9) { // GL_DEPTH_STENCIL
            return;
        }
        FramebufferClearState clear = FramebufferClearState.current();
        double old = clear.depth();
        try {
            clear.clearDepth(depth);
            clearRecorder.accept(0x4100);
        } finally {
            clear.clearDepth(old);
        }
    }
}
