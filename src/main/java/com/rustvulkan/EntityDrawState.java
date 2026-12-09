package com.rustvulkan;

import java.nio.FloatBuffer;
import java.nio.ByteBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL14;
import org.lwjgl.opengl.GL20;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.gl.GlStream;

final class EntityDrawState {
    static final int FOG = 1 << 13;
    /** GL_POLYGON_OFFSET_FILL/LINE/POINT: biases pipeline depth like glPolygonOffset. */
    static final int POLYGON_OFFSET = 1 << 14;
    static final int POLYGON_OFFSET_LINE = 1 << 15;
    static final int POLYGON_OFFSET_POINT = 1 << 16;
    /** Set while RenderGlobal.renderEntityOutline replays glowing entities — the
     * call belongs to the outline mask, not the scene. */
    static final int OUTLINE = 1 << 17;
    /** The fog colour is black for this draw (Java renderer only). Vanilla's
     * {@code setupFogColor(true)} does that around additive layers (enderman
     * and spider eyes, the end portal), so they fade out with distance
     * instead of adding the fog colour over the whole model. */
    static final int FOG_BLACK = 1 << 18;

    private static final FloatBuffer COLOR = BufferUtils.createFloatBuffer(16);
    private static final ByteBuffer MASK = BufferUtils.createByteBuffer(16);

    private EntityDrawState() {
    }

    static void write(FeedBuffer feed, int sampler) {
        feed.putInt(sampler);
        writeState(feed, true);
    }

    /** GUI draw state: same fields minus the leading sampler and minus the FOG bit
     * (the GUI wire validator rejects fogged draws). */
    static void writeGui(FeedBuffer feed) {
        writeState(feed, false);
    }

    private static void writeState(FeedBuffer feed, boolean entity) {
        if (GlStream.live()) {
            int[] m = GlState.state();
            // The suppress mask calls bypass the mirror (raw GL11 in GuiCapture),
            // so m[0] already holds the unsuppressed intent — including genuine
            // depth-write-off draws like entity shadows. The non-live path below
            // does need the override: its real glGet reads the masked state.
            int flags = entity ? m[0] : m[0] & ~FOG;
            if (entity && EntityCapture.outlining()) {
                flags |= OUTLINE;
            }
            feed.putInt(flags);
            for (int i = 1; i < 16; i++) {
                feed.putInt(m[i]);
            }
            return;
        }
        int flags = (GL11.glIsEnabled(GL11.GL_CULL_FACE) ? 1 : 0)
                | (GL11.glIsEnabled(GL11.GL_DEPTH_TEST) ? 2 : 0)
                | (GL11.glGetBoolean(GL11.GL_DEPTH_WRITEMASK) ? 4 : 0)
                | (GL11.glIsEnabled(GL11.GL_BLEND) ? 8 : 0)
                | (GL11.glIsEnabled(GL11.GL_LIGHTING) ? 16 : 0)
                | (GL11.glIsEnabled(GL11.GL_ALPHA_TEST) ? 32 : 0)
                | (GL11.glGetInteger(GL11.GL_FRONT_FACE) == GL11.GL_CW ? 64 : 0)
                | (entity && GL11.glIsEnabled(GL11.GL_FOG) ? FOG : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_FILL) ? POLYGON_OFFSET : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_LINE) ? POLYGON_OFFSET_LINE : 0)
                | (GL11.glIsEnabled(GL11.GL_POLYGON_OFFSET_POINT) ? POLYGON_OFFSET_POINT : 0)
                | (entity && EntityCapture.outlining() ? OUTLINE : 0);
        int cull = GL11.glGetInteger(GL11.GL_CULL_FACE_MODE);
        flags |= cull == GL11.GL_FRONT ? 128 : cull == GL11.GL_FRONT_AND_BACK ? 256 : 0;
        if (GuiCapture.suppressing()) {
            // A suppressed scope masks the vanilla write but the record keeps the
            // unsuppressed state so Rust renders what the unmasked draw would.
            flags |= 4;
        } else {
            MASK.clear();
            GL11.glGetBooleanv(GL11.GL_COLOR_WRITEMASK, MASK);
            for (int i = 0; i < 4; i++) {
                flags |= MASK.get(i) == 0 ? 1 << (9 + i) : 0;
            }
        }
        feed.putInt(flags).putInt(GL11.glGetInteger(GL11.GL_DEPTH_FUNC))
                .putInt(GL11.glGetInteger(GL14.GL_BLEND_SRC_RGB)).putInt(GL11.glGetInteger(GL14.GL_BLEND_DST_RGB))
                .putInt(GL11.glGetInteger(GL14.GL_BLEND_SRC_ALPHA)).putInt(GL11.glGetInteger(GL14.GL_BLEND_DST_ALPHA))
                .putInt(GL11.glGetInteger(GL20.GL_BLEND_EQUATION_RGB)).putInt(GL11.glGetInteger(GL20.GL_BLEND_EQUATION_ALPHA))
                .putInt(GL11.glGetInteger(GL11.GL_ALPHA_TEST_FUNC)).putInt(Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_ALPHA_TEST_REF)));
        COLOR.clear();
        GL11.glGetFloatv(GL14.GL_BLEND_COLOR, COLOR);
        for (int i = 0; i < 4; i++) {
            feed.putInt(Float.floatToRawIntBits(COLOR.get(i)));
        }
        feed.putInt(Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_FACTOR)))
                .putInt(Float.floatToRawIntBits(GL11.glGetFloat(GL11.GL_POLYGON_OFFSET_UNITS)));
    }
}
