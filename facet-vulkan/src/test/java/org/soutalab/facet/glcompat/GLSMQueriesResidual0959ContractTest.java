package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL30;
import org.soutalab.facet.vulkan.GlDeviceLimits;

/**
 * q-0959 (e) remainder: the glGet pnames that hold only virtual (tracked) state but had no
 * case in {@link GLSMQueries}, so the queries fell through to the default answer instead of
 * the tracker's own state.
 *
 * <p>F1: per-target texture bindings. The 2D binding was the only one answered from the
 * tracked state; 1D / 3D / cube-map and the array family now answer from the active unit's
 * slot while it holds that target, and from the backend's binding query otherwise (the
 * fallback shape the 2D reader already had). The backend half originally answered 0 for
 * every non-slot target; since the S7 follow-up it answers from the backend's own
 * per-target binding record, so a binding survives the slot moving to another target.
 *
 * <p>F2: glSampleCoverage's parameters. The executor's sampleCoverage is an empty sink, so
 * the values are retained on the context state and the VALUE / INVERT queries answer from it.
 *
 * <p>F3: the line-width range family. The range answers from the device publication
 * ({@link GlDeviceLimits}) and the granularity answers the same constant the capture router
 * answers, so the two query stacks cannot disagree.
 *
 * <p>F4: the buffer forms of GL_TEXTURE_ENV_COLOR (the active unit's tex-env colour) and
 * GL_COLOR_WRITEMASK (the tracked colour mask), in float / int / double spellings.
 */
final class GLSMQueriesResidual0959ContractTest {

    @Test
    void textureBindingQueriesAnswerPerTarget() {
        final int tex3d = GLSMTextures.glGenTextures();
        final int tex1d = GLSMTextures.glGenTextures();
        final int texCube = GLSMTextures.glGenTextures();
        final int texArray = GLSMTextures.glGenTextures();
        try {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, tex3d);
            assertEquals(tex3d, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D),
                    "the 3D binding query answers the name bound to the 3D target");

            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_1D, tex1d);
            assertEquals(tex1d, GLSMQueries.glGetInteger(GL11.GL_TEXTURE_BINDING_1D),
                    "the 1D binding query answers the name bound to the 1D target");
            // The unit's single slot now holds the 1D target, so the 3D query leaves the
            // tracked state for the backend's binding query - the same fallback shape the
            // 2D reader has always had. The original F1 landing pinned this fallback to 0
            // because the backend ledger held no binding pname; the S7 follow-up
            // (2026-12-09) taught the backend tracker the binding family, answering from
            // its per-(unit, target) binding record, so the 3D name now survives the
            // slot's move to another target - and still never leaks the slot's foreign
            // (1D) name.
            assertEquals(tex3d, GLSMQueries.glGetInteger(GL12.GL_TEXTURE_BINDING_3D),
                    "a non-slot target answers its own recorded binding from the backend ledger");

            GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, texCube);
            assertEquals(texCube, GLSMQueries.glGetInteger(GL13.GL_TEXTURE_BINDING_CUBE_MAP),
                    "the cube-map binding query answers the name bound to the cube-map target");

            GLSMTextures.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, texArray);
            assertEquals(texArray, GLSMQueries.glGetInteger(GL30.GL_TEXTURE_BINDING_2D_ARRAY),
                    "the 2D-array binding query answers the name bound to the 2D-array target");
        } finally {
            GLSMTextures.glBindTexture(GL12.GL_TEXTURE_3D, 0);
            GLSMTextures.glBindTexture(GL11.GL_TEXTURE_1D, 0);
            GLSMTextures.glBindTexture(GL13.GL_TEXTURE_CUBE_MAP, 0);
            GLSMTextures.glBindTexture(GL30.GL_TEXTURE_2D_ARRAY, 0);
            GLSMTextures.glDeleteTextures(tex3d);
            GLSMTextures.glDeleteTextures(tex1d);
            GLSMTextures.glDeleteTextures(texCube);
            GLSMTextures.glDeleteTextures(texArray);
        }
    }

    @Test
    void sampleCoverageParametersAreRetainedAndQueryable() {
        GLSMRasterizer.glSampleCoverage(0.25f, true);
        try {
            assertEquals(0.25f, GLSMQueries.glGetFloat(GL13.GL_SAMPLE_COVERAGE_VALUE),
                    "the coverage value answers what glSampleCoverage last set");
            assertTrue(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT),
                    "the invert flag answers what glSampleCoverage last set");
            assertEquals(1, GLSMQueries.glGetInteger(GL13.GL_SAMPLE_COVERAGE_INVERT),
                    "the integer spelling of the invert flag agrees");
        } finally {
            GLSMRasterizer.glSampleCoverage(1.0f, false);
        }
        assertEquals(1.0f, GLSMQueries.glGetFloat(GL13.GL_SAMPLE_COVERAGE_VALUE));
        assertFalse(GLSMQueries.glGetBoolean(GL13.GL_SAMPLE_COVERAGE_INVERT));
    }

    @Test
    void lineWidthRangeAnswersFromTheDevicePublication() {
        final FloatBuffer range = BufferUtils.createFloatBuffer(2);
        GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH_RANGE, range);
        assertEquals(GlDeviceLimits.lineWidthMin(), range.get(0));
        assertEquals(GlDeviceLimits.lineWidthMax(), range.get(1));

        final FloatBuffer aliased = BufferUtils.createFloatBuffer(2);
        GLSMQueries.glGetFloat(GL12.GL_ALIASED_LINE_WIDTH_RANGE, aliased);
        assertEquals(range.get(0), aliased.get(0), "the aliased spelling answers the same range");
        assertEquals(range.get(1), aliased.get(1), "the aliased spelling answers the same range");

        assertEquals(1.0f, GLSMQueries.glGetFloat(GL11.GL_LINE_WIDTH_GRANULARITY),
                "the granularity answers the constant the capture router answers");

        final DoubleBuffer widened = BufferUtils.createDoubleBuffer(2);
        GLSMQueries.glGetDouble(GL11.GL_LINE_WIDTH_RANGE, widened);
        assertEquals((double) range.get(0), widened.get(0));
        assertEquals((double) range.get(1), widened.get(1));
    }

    @Test
    void textureEnvColorBufferFormAnswersTheActiveUnitsColour() {
        final FloatBuffer colour = BufferUtils.createFloatBuffer(4);
        colour.put(0, 0.25f).put(1, 0.5f).put(2, 0.75f).put(3, 1.0f);
        GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, colour);
        try {
            final FloatBuffer out = BufferUtils.createFloatBuffer(4);
            GLSMQueries.glGetFloat(GL11.GL_TEXTURE_ENV_COLOR, out);
            assertEquals(0.25f, out.get(0));
            assertEquals(0.5f, out.get(1));
            assertEquals(0.75f, out.get(2));
            assertEquals(1.0f, out.get(3));

            final DoubleBuffer widened = BufferUtils.createDoubleBuffer(4);
            GLSMQueries.glGetDouble(GL11.GL_TEXTURE_ENV_COLOR, widened);
            assertEquals(0.25, widened.get(0));
            assertEquals(0.5, widened.get(1));
            assertEquals(0.75, widened.get(2));
            assertEquals(1.0, widened.get(3));
        } finally {
            final FloatBuffer reset = BufferUtils.createFloatBuffer(4);
            GLSMTexEnvGen.glTexEnv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, reset);
        }
    }

    @Test
    void colorWritemaskBufferFormsAnswerTheTrackedMask() {
        GLStateManager.glColorMask(true, false, true, false);
        try {
            final FloatBuffer floats = BufferUtils.createFloatBuffer(4);
            GLSMQueries.glGetFloat(GL11.GL_COLOR_WRITEMASK, floats);
            assertEquals(1.0f, floats.get(0));
            assertEquals(0.0f, floats.get(1));
            assertEquals(1.0f, floats.get(2));
            assertEquals(0.0f, floats.get(3));

            final IntBuffer ints = BufferUtils.createIntBuffer(4);
            GLSMQueries.glGetInteger(GL11.GL_COLOR_WRITEMASK, ints);
            assertEquals(1, ints.get(0));
            assertEquals(0, ints.get(1));
            assertEquals(1, ints.get(2));
            assertEquals(0, ints.get(3));

            final int[] array = new int[4];
            GLSMQueries.glGetInteger(GL11.GL_COLOR_WRITEMASK, array);
            assertEquals(1, array[0]);
            assertEquals(0, array[1]);
            assertEquals(1, array[2]);
            assertEquals(0, array[3]);

            final ByteBuffer bytes = BufferUtils.createByteBuffer(4);
            GLSMQueries.glGetBoolean(GL11.GL_COLOR_WRITEMASK, bytes);
            assertEquals(GL11.GL_TRUE, bytes.get(0));
            assertEquals(GL11.GL_FALSE, bytes.get(1));
            assertEquals(GL11.GL_TRUE, bytes.get(2));
            assertEquals(GL11.GL_FALSE, bytes.get(3));

            final DoubleBuffer widened = BufferUtils.createDoubleBuffer(4);
            GLSMQueries.glGetDouble(GL11.GL_COLOR_WRITEMASK, widened);
            assertEquals(1.0, widened.get(0));
            assertEquals(0.0, widened.get(1));
            assertEquals(1.0, widened.get(2));
            assertEquals(0.0, widened.get(3));
        } finally {
            GLStateManager.glColorMask(true, true, true, true);
        }
    }
}
