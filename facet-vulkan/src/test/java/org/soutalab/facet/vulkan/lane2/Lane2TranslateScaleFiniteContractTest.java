package org.soutalab.facet.vulkan.lane2;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * A non-finite translate or scale must not poison a Lane 2 matrix stack
 * top. The rotate entries in all three owners already refuse a non-finite
 * angle or axis as a no-op, and the GLSM entries refuse a non-finite
 * glTranslate/glScale the same way; the translate/scale entries here -
 * the mirror's projection stack (its modelview rides the register), the
 * single table's three stacks, and the immediate funnel's legacy stacks -
 * wrote NaN/Infinity through, corrupting every later draw until a pop or
 * loadIdentity. A refused call moves no top, version or dirty bit; finite
 * calls, including zero/negative scale factors and a huge finite
 * translate, are unchanged. The funnel's double entries judge the float
 * cast, so a finite double past the float range refuses too.
 */
class Lane2TranslateScaleFiniteContractTest {

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = 1.0f;
        m[5] = 1.0f;
        m[10] = 1.0f;
        m[15] = 1.0f;
        return m;
    }

    @Test
    void mirrorRefusesNonFiniteTranslateAndScaleOnBothStacks() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        mirror.reset();
        try {
            float[] out = new float[16];
            mirror.translate(1.0f, 2.0f, 3.0f);
            mirror.modelViewMatrix(out);
            float[] modelview = out.clone();
            mirror.translate(Float.NaN, 0.0f, 0.0f);
            mirror.scale(1.0f, Float.POSITIVE_INFINITY, 1.0f);
            mirror.modelViewMatrix(out);
            assertArrayEquals(modelview, out, 0.0f,
                    "a refused modelview translate/scale leaves the top unchanged");

            mirror.setMatrixMode(Lane2StateMirror.GL_PROJECTION);
            mirror.translate(4.0f, 5.0f, 6.0f);
            mirror.projectionMatrix(out);
            float[] projection = out.clone();
            mirror.translate(0.0f, Float.NEGATIVE_INFINITY, 0.0f);
            mirror.scale(Float.NaN, 1.0f, 1.0f);
            mirror.projectionMatrix(out);
            assertArrayEquals(projection, out, 0.0f,
                    "a refused projection translate/scale leaves the top unchanged");

            // Texture mode still only counts the op, refused or not, as
            // rotate already does there.
            long ops = mirror.textureModeMatrixOps();
            mirror.setMatrixMode(Lane2StateMirror.GL_TEXTURE);
            mirror.translate(Float.NaN, 0.0f, 0.0f);
            assertEquals(ops + 1, mirror.textureModeMatrixOps());
        } finally {
            mirror.reset();
        }
    }

    @Test
    void tableRefusesNonFiniteTranslateAndScaleWithoutMovingState() {
        RenderStateTable table = new RenderStateTable();
        table.setFlushOnChange(false);
        float[] out = new float[16];
        table.translate(1.0f, 2.0f, 3.0f);
        table.modelviewMatrix(out);
        float[] modelview = out.clone();
        table.consumeDirtyMask();
        long version = table.matrixVersion();
        table.translate(Float.NaN, 0.0f, 0.0f);
        table.scale(1.0f, 1.0f, Float.POSITIVE_INFINITY);
        table.modelviewMatrix(out);
        assertArrayEquals(modelview, out, 0.0f,
                "a refused modelview translate/scale leaves the top unchanged");
        assertEquals(0L, table.dirtyMask(), "a refused call marks nothing dirty");
        assertEquals(version, table.matrixVersion(), "a refused call moves no version");

        table.setMatrixMode(RenderStateTable.GL_PROJECTION);
        table.consumeDirtyMask();
        long projectionVersion = table.projectionVersion();
        table.translate(0.0f, Float.POSITIVE_INFINITY, 0.0f);
        table.scale(Float.NEGATIVE_INFINITY, 1.0f, 1.0f);
        table.projectionMatrix(out);
        assertArrayEquals(identity(), out, 0.0f,
                "a refused projection translate/scale leaves the top at identity");
        assertEquals(projectionVersion, table.projectionVersion());

        table.setMatrixMode(RenderStateTable.GL_TEXTURE);
        long textureVersion = table.textureMatrixVersion();
        table.translate(Float.NaN, Float.NaN, Float.NaN);
        table.scale(1.0f, Float.NaN, 1.0f);
        assertEquals(textureVersion, table.textureMatrixVersion(),
                "a refused texture translate/scale moves no version");

        // Finite boundaries still land on the table.
        table.setMatrixMode(RenderStateTable.GL_MODELVIEW);
        table.loadIdentity();
        table.scale(0.0f, -2.0f, 1.0f);
        table.modelviewMatrix(out);
        assertEquals(0.0f, out[0], 0.0f, "zero scale factor is valid and lands");
        assertEquals(-2.0f, out[5], 0.0f, "negative scale factor is valid and lands");
        table.loadIdentity();
        table.translate(1.0e30f, -1.0e30f, 0.0f);
        table.modelviewMatrix(out);
        assertEquals(1.0e30f, out[12], 0.0f, "huge finite translate lands");
        assertTrue(table.matrixVersion() > version, "valid calls still move the version");
    }

    @Test
    void immediateFunnelRefusesNonFiniteTranslateAndScale() {
        Lane2ImmediateState funnel = new Lane2ImmediateState();
        funnel.translate(1.0, 2.0, 3.0);
        float[] modelview = funnel.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW);
        funnel.translate(Double.NaN, 0.0, 0.0);
        // A finite double past the float range casts to infinity in the
        // float stacks and refuses on the cast.
        funnel.translate(0.0, 1.0e308, 0.0);
        funnel.scale(1.0, Double.POSITIVE_INFINITY, 1.0);
        funnel.scale(-1.0e308, 1.0, 1.0);
        assertArrayEquals(modelview,
                funnel.matrix(Lane2ImmediateState.MATRIX_MODE_MODELVIEW), 0.0f,
                "a refused funnel translate/scale leaves the top unchanged");

        funnel.matrixMode(Lane2ImmediateState.MATRIX_MODE_PROJECTION);
        long projectionVersion = funnel.projectionVersion();
        funnel.translate(0.0, 0.0, Double.NEGATIVE_INFINITY);
        funnel.scale(Double.NaN, 1.0, 1.0);
        assertArrayEquals(identity(),
                funnel.matrix(Lane2ImmediateState.MATRIX_MODE_PROJECTION), 0.0f,
                "a refused projection translate/scale leaves the top at identity");
        assertEquals(projectionVersion, funnel.projectionVersion(),
                "a refused call moves no projection version");
    }
}
