package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * GLSMQueries' own buffer answers wrote the pname's whole width
 * regardless of the elements remaining, so a short buffer threw
 * {@code IndexOutOfBoundsException} after partially overwriting the
 * caller's buffer in cache mode, while the legacy vector answers
 * (#7195), the array flavours, and the bypass tracker's vector answers
 * already cap at the remaining count. The colour, viewport, and
 * scissor helpers also wrote from index 0, ignoring the buffer
 * position. Every buffer form now caps the same way: a short buffer
 * takes the prefix that fits at its position, an empty buffer takes
 * nothing, elements past the remaining count keep their values, the
 * position does not move, and no GL error is recorded. Exact and wider
 * buffers answer the whole vector, and a getter stays immediate
 * inside GL_COMPILE.
 */
final class GlsmQueryShortBufferContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int SENTINEL = 0x5EED1234;
    private static final float FLOAT_SENTINEL = -1234.5f;
    private static final double DOUBLE_SENTINEL = -1234.5;
    // Id no other test in this module compiles, so the shared static cache cannot collide.
    private static final int LIST_ID = 781014;

    private Thread savedHolder;
    private boolean savedBypass;
    private boolean savedSplash;
    private int savedViewportX;
    private int savedViewportY;
    private int savedViewportWidth;
    private int savedViewportHeight;
    private double savedDepthNear;
    private double savedDepthFar;
    private float savedClearRed;
    private float savedClearGreen;
    private float savedClearBlue;
    private float savedClearAlpha;

    @BeforeEach
    void pinSeat() throws Exception {
        savedHolder = GLStateManager.getDrawableGLHolder();
        savedBypass = GLStateManager.BYPASS_CACHE;
        Field splash = GLStateManager.class.getDeclaredField("splashComplete");
        splash.setAccessible(true);
        savedSplash = splash.getBoolean(null);
        splash.setBoolean(null, true);
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        GLStateManager.BYPASS_CACHE = false;
        GLContextState ctx = GLStateManager.ctx();
        savedViewportX = ctx.viewportState.x;
        savedViewportY = ctx.viewportState.y;
        savedViewportWidth = ctx.viewportState.width;
        savedViewportHeight = ctx.viewportState.height;
        savedDepthNear = ctx.viewportState.depthRangeNear;
        savedDepthFar = ctx.viewportState.depthRangeFar;
        savedClearRed = ctx.clearColor.getRed();
        savedClearGreen = ctx.clearColor.getGreen();
        savedClearBlue = ctx.clearColor.getBlue();
        savedClearAlpha = ctx.clearColor.getAlpha();
        ctx.viewportState.setViewPort(11, 22, 333, 444);
        ctx.viewportState.setDepthRange(0.25, 0.75);
        ctx.clearColor.setRed(0.125f);
        ctx.clearColor.setGreen(0.25f);
        ctx.clearColor.setBlue(0.375f);
        ctx.clearColor.setAlpha(0.5f);
        DirectGlExecutor.EXECUTOR.getError();
    }

    @AfterEach
    void cleanup() throws Exception {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLContextState ctx = GLStateManager.ctx();
        ctx.viewportState.setViewPort(savedViewportX, savedViewportY,
                savedViewportWidth, savedViewportHeight);
        ctx.viewportState.setDepthRange(savedDepthNear, savedDepthFar);
        ctx.clearColor.setRed(savedClearRed);
        ctx.clearColor.setGreen(savedClearGreen);
        ctx.clearColor.setBlue(savedClearBlue);
        ctx.clearColor.setAlpha(savedClearAlpha);
        Field splash = GLStateManager.class.getDeclaredField("splashComplete");
        splash.setAccessible(true);
        splash.setBoolean(null, savedSplash);
        GLStateManager.BYPASS_CACHE = savedBypass;
        GLStateManager.setDrawableGLHolder(savedHolder);
        DirectGlExecutor.EXECUTOR.getError();
    }

    private static IntBuffer shortInts(int capacity, int position, int limit) {
        IntBuffer buffer = BufferUtils.createIntBuffer(capacity);
        for (int i = 0; i < capacity; i++) {
            buffer.put(i, SENTINEL);
        }
        buffer.position(position);
        buffer.limit(limit);
        return buffer;
    }

    private static FloatBuffer shortFloats(int capacity, int position, int limit) {
        FloatBuffer buffer = BufferUtils.createFloatBuffer(capacity);
        for (int i = 0; i < capacity; i++) {
            buffer.put(i, FLOAT_SENTINEL);
        }
        buffer.position(position);
        buffer.limit(limit);
        return buffer;
    }

    private static DoubleBuffer shortDoubles(int capacity, int position, int limit) {
        DoubleBuffer buffer = BufferUtils.createDoubleBuffer(capacity);
        for (int i = 0; i < capacity; i++) {
            buffer.put(i, DOUBLE_SENTINEL);
        }
        buffer.position(position);
        buffer.limit(limit);
        return buffer;
    }

    private static ByteBuffer shortBytes(int capacity, int position, int limit) {
        ByteBuffer buffer = BufferUtils.createByteBuffer(capacity);
        for (int i = 0; i < capacity; i++) {
            buffer.put(i, (byte) 0x5E);
        }
        buffer.position(position);
        buffer.limit(limit);
        return buffer;
    }

    private static void assertNoError(String what) {
        assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(), what);
    }

    @Test
    void shortFloatBufferTakesThePrefixThatFitsAtItsPosition() {
        // Two-component depth range, one element exposed past position 1.
        FloatBuffer depth = shortFloats(5, 1, 2);
        GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE, depth);
        assertNoError("short depth-range query records no error");
        assertEquals(1, depth.position(), "position does not move");
        depth.limit(5);
        assertEquals(FLOAT_SENTINEL, depth.get(0), "element before the position is untouched");
        assertEquals(0.25f, depth.get(1), "near answers in the one exposed element");
        assertEquals(FLOAT_SENTINEL, depth.get(2), "element past the remaining count is untouched");

        // Four-component clear colour: the helper used to write from
        // index 0 and throw past the limit.
        FloatBuffer clear = shortFloats(6, 1, 3);
        GLSMQueries.glGetFloat(GL11.GL_COLOR_CLEAR_VALUE, clear);
        assertNoError("short clear-colour query records no error");
        clear.limit(6);
        assertEquals(FLOAT_SENTINEL, clear.get(0), "element before the position is untouched");
        assertEquals(0.125f, clear.get(1), "red answers at the position");
        assertEquals(0.25f, clear.get(2), "green answers in the second exposed element");
        assertEquals(FLOAT_SENTINEL, clear.get(3), "blue past the remaining count is untouched");

        // Empty scalar and vector buffers write nothing.
        FloatBuffer empty = shortFloats(2, 0, 0);
        GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE, empty);
        GLSMQueries.glGetFloat(GL11.GL_ALPHA_TEST_REF, empty);
        assertNoError("empty float queries record no error");
        empty.limit(2);
        assertEquals(FLOAT_SENTINEL, empty.get(0), "empty buffer is untouched");

        // A wider buffer answers the whole vector and leaves the tail alone.
        FloatBuffer wide = shortFloats(4, 0, 4);
        GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE, wide);
        assertEquals(0.25f, wide.get(0), "wide near answers");
        assertEquals(0.75f, wide.get(1), "wide far answers");
        assertEquals(FLOAT_SENTINEL, wide.get(2), "wide tail is untouched");
    }

    @Test
    void shortMatrixBuffersCapTheSameWay() {
        FloatBuffer exact = shortFloats(16, 0, 16);
        GLSMQueries.glGetFloat(GL11.GL_MODELVIEW_MATRIX, exact);
        assertNoError("exact-width matrix query records no error");

        FloatBuffer shortMatrix = shortFloats(18, 0, 3);
        GLSMQueries.glGetFloat(GL11.GL_MODELVIEW_MATRIX, shortMatrix);
        assertNoError("short matrix query records no error");
        for (int i = 0; i < 3; i++) {
            assertEquals(exact.get(i), shortMatrix.get(i), "matrix prefix element " + i);
        }
        shortMatrix.limit(18);
        assertEquals(FLOAT_SENTINEL, shortMatrix.get(3),
                "matrix element past the remaining count is untouched");

        DoubleBuffer exactDouble = shortDoubles(16, 0, 16);
        GLSMQueries.glGetDouble(GL11.GL_MODELVIEW_MATRIX, exactDouble);
        assertNoError("exact-width double matrix query records no error");
        DoubleBuffer shortDouble = shortDoubles(18, 0, 3);
        GLSMQueries.glGetDouble(GL11.GL_MODELVIEW_MATRIX, shortDouble);
        assertNoError("short double matrix query records no error");
        for (int i = 0; i < 3; i++) {
            assertEquals(exactDouble.get(i), shortDouble.get(i), "double matrix prefix element " + i);
        }
        shortDouble.limit(18);
        assertEquals(DOUBLE_SENTINEL, shortDouble.get(3),
                "double matrix element past the remaining count is untouched");
    }

    @Test
    void shortDoubleIntAndBooleanBuffersCapTheSameWay() {
        DoubleBuffer depth = shortDoubles(4, 1, 2);
        GLSMQueries.glGetDouble(GL11.GL_DEPTH_RANGE, depth);
        assertNoError("short double depth-range query records no error");
        depth.limit(4);
        assertEquals(DOUBLE_SENTINEL, depth.get(0), "element before the position is untouched");
        assertEquals(0.25, depth.get(1), "near answers in the one exposed element");
        assertEquals(DOUBLE_SENTINEL, depth.get(2), "element past the remaining count is untouched");

        DoubleBuffer emptyDouble = shortDoubles(2, 0, 0);
        GLSMQueries.glGetDouble(GL11.GL_DEPTH_CLEAR_VALUE, emptyDouble);
        assertNoError("empty double scalar query records no error");
        emptyDouble.limit(2);
        assertEquals(DOUBLE_SENTINEL, emptyDouble.get(0), "empty double buffer is untouched");

        // Viewport used to write from index 0 regardless of position.
        IntBuffer viewport = shortInts(6, 1, 3);
        GLSMQueries.glGetInteger(GL11.GL_VIEWPORT, viewport);
        assertNoError("short viewport query records no error");
        assertEquals(1, viewport.position(), "position does not move");
        viewport.limit(6);
        assertEquals(SENTINEL, viewport.get(0), "element before the position is untouched");
        assertEquals(11, viewport.get(1), "viewport x answers at the position");
        assertEquals(22, viewport.get(2), "viewport y answers in the second exposed element");
        assertEquals(SENTINEL, viewport.get(3), "width past the remaining count is untouched");

        IntBuffer polygonMode = shortInts(4, 0, 1);
        GLSMQueries.glGetInteger(GL11.GL_POLYGON_MODE, polygonMode);
        assertNoError("short polygon-mode query records no error");
        polygonMode.limit(4);
        assertEquals(SENTINEL, polygonMode.get(1),
                "back mode past the remaining count is untouched");

        ByteBuffer writemask = shortBytes(6, 1, 3);
        GLSMQueries.glGetBoolean(GL11.GL_COLOR_WRITEMASK, writemask);
        assertNoError("short boolean writemask query records no error");
        writemask.limit(6);
        assertEquals((byte) 0x5E, writemask.get(0), "element before the position is untouched");
        assertEquals((byte) 0x5E, writemask.get(3),
                "element past the remaining count is untouched");

        ByteBuffer emptyBoolean = shortBytes(2, 0, 0);
        GLSMQueries.glGetBoolean(GL11.GL_BLEND, emptyBoolean);
        assertNoError("empty boolean scalar query records no error");
        emptyBoolean.limit(2);
        assertEquals((byte) 0x5E, emptyBoolean.get(0), "empty boolean buffer is untouched");
    }

    @Test
    void indexedAndCompileRoutesCapWithoutThrowing() {
        IntBuffer emptyIndexed = shortInts(2, 0, 0);
        GLSMQueries.glGetIntegeri_v(0x8A28, 3, emptyIndexed);
        assertNoError("empty indexed query records no error");
        emptyIndexed.limit(2);
        assertEquals(SENTINEL, emptyIndexed.get(0), "empty indexed buffer is untouched");
        GLSMQueries.glGetIntegeri_v(0x8A28, 3, new int[0]);
        assertNoError("empty indexed array query records no error");

        ByteBuffer emptyIndexedBoolean = shortBytes(2, 0, 0);
        GLSMQueries.glGetBooleani_v(0x8A28, 3, emptyIndexedBoolean);
        assertNoError("empty indexed boolean query records no error");
        emptyIndexedBoolean.limit(2);
        assertEquals((byte) 0x5E, emptyIndexedBoolean.get(0),
                "empty indexed boolean buffer is untouched");

        // A getter is an immediate query: inside GL_COMPILE the short
        // buffer still takes its prefix at once and records no error.
        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        FloatBuffer compileShort = shortFloats(4, 0, 1);
        GLSMQueries.glGetFloat(GL11.GL_DEPTH_RANGE, compileShort);
        assertNoError("short query inside compile records no error");
        assertEquals(0.25f, compileShort.get(0), "compile prefix answers at once");
        compileShort.limit(4);
        assertEquals(FLOAT_SENTINEL, compileShort.get(1),
                "compile element past the remaining count is untouched");
        DisplayListManager.glEndList();
        assertNoError("ending the list records no further error");
    }
}
