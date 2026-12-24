package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The COMBINE4 fog guard: the lit fog writer has always refused to fog a group whose projection is
 * not perspective (its eye-space reconstruction cannot read one), while the unlit writer that serves
 * COMBINE4 applied whatever fog snapshot the group was offered with, whatever the projection. A
 * COMBINE4 group offered in pixel space under a GUI/orthographic projection - Xaero's World Map
 * tiles, drawn into their own framebuffer - therefore got world fog the fixed pipeline would never
 * have applied there. This is the latent static asymmetry recorded on issue #3654; closing it is
 * not a fix for that issue's main symptom, whose fog seat a leg rejected under the reporter's own
 * conditions.
 * <p>
 * The pins execute the production writer ({@code facet$writeFogPush}) against a real push buffer:
 * a non-perspective COMBINE4 group is written with fog selector 0 (so its fragment stage computes
 * fogAmount 0), a perspective COMBINE4 group keeps the offered fog tuple, and the guard is scoped
 * to COMBINE4 - the other unlit families keep the behaviour they had.
 */
class Combine4FogNonPerspectiveGuardContractTest {

    /** The reporter's fog tuple shape: GL_LINEAR, start 324, end 432. */
    private static float[] fogSnapshot() {
        // {selector, density, start, end, r, g, b, weight}; selector 3 = LINEAR, spherical.
        return new float[] {3.0f, 0.0f, 324.0f, 432.0f, 0.7f, 0.8f, 0.9f, 1.0f};
    }

    private static float[] identity() {
        float[] m = new float[16];
        m[0] = m[5] = m[10] = m[15] = 1.0f;
        return m;
    }

    /** A symmetric perspective projection, the shape {@code facet$isPerspectiveProjection} reads. */
    private static float[] perspective() {
        float[] p = new float[16];
        p[0] = 1.1918f;
        p[5] = 2.1186f;
        p[10] = -1.0001f;
        p[11] = -1.0f;
        p[14] = -0.1000f;
        return p;
    }

    /** A GUI orthographic projection (glOrtho form): P[11] is 0, not -1. */
    private static float[] orthographic() {
        float[] p = new float[16];
        p[0] = 2.0f / 3840.0f;
        p[5] = -2.0f / 2160.0f;
        p[10] = -0.001f;
        p[12] = -1.0f;
        p[13] = 1.0f;
        p[15] = 1.0f;
        return p;
    }

    private static ImmediateGroup group(int formatId, float[] projection) {
        ImmediateGroup group = new ImmediateGroup(null, projection, identity(), formatId, 0, 0L, null, 0L);
        group.fog = fogSnapshot();
        return group;
    }

    private static Lane2ImmediateRecorder recorder() {
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(null, null, null);
        // The skip log line reads the frame id; this harness has no frame, so spend the log budget.
        recorder.combine4FogSkipLogs = Integer.MAX_VALUE;
        return recorder;
    }

    @Test
    void thePredicateSeparatesPerspectiveFromOrthographic() {
        assertTrue(Lane2ImmediateRecorder.facet$isPerspectiveProjection(perspective()));
        assertFalse(Lane2ImmediateRecorder.facet$isPerspectiveProjection(orthographic()));
        assertFalse(Lane2ImmediateRecorder.facet$isPerspectiveProjection(identity()),
                "identity is not a perspective projection");
        assertFalse(Lane2ImmediateRecorder.facet$isPerspectiveProjection(null));
        assertFalse(Lane2ImmediateRecorder.facet$isPerspectiveProjection(new float[8]),
                "a short array is not a projection this predicate may read");
    }

    @Test
    void aNonPerspectiveCombine4GroupIsWrittenWithFogAmountZero() {
        Lane2ImmediateRecorder recorder = recorder();
        ByteBuffer push = ByteBuffer.allocate(256);
        recorder.facet$writeFogPush(group(VulkanImmediateFormats.COMBINE4, orthographic()), push);
        assertEquals(0.0f, push.getFloat(156), 0.0f,
                "u_FogParams.w (offset 156) is selector 0 = mode NONE, so facetFogAmount returns 0");
        assertEquals(1L, recorder.combine4FogSkipCount(), "the skip is counted, not silent");
    }

    @Test
    void aPerspectiveCombine4GroupKeepsTheOfferedFog() {
        Lane2ImmediateRecorder recorder = recorder();
        ByteBuffer push = ByteBuffer.allocate(256);
        recorder.facet$writeFogPush(group(VulkanImmediateFormats.COMBINE4, perspective()), push);
        assertEquals(3.0f, push.getFloat(156), 0.0f, "the LINEAR selector reaches the shader unchanged");
        assertEquals(324.0f, push.getFloat(148), 0.0f, "fog start at offset 148");
        assertEquals(432.0f, push.getFloat(152), 0.0f, "fog end at offset 152");
        assertEquals(0.7f, push.getFloat(128), 0.0f, "fog colour at offset 128");
        assertEquals(0L, recorder.combine4FogSkipCount(), "a perspective world draw is not a skip");
    }

    @Test
    void theGuardIsScopedToCombine4() {
        Lane2ImmediateRecorder recorder = recorder();
        ByteBuffer push = ByteBuffer.allocate(256);
        recorder.facet$writeFogPush(group(VulkanImmediateFormats.POSITION_TEX, orthographic()), push);
        assertEquals(3.0f, push.getFloat(156), 0.0f,
                "the other unlit families keep the fog they were offered with, as before this guard");
        assertEquals(0L, recorder.combine4FogSkipCount());
    }

    @Test
    void aCombine4GroupWithoutFogStaysSelectorZeroWithoutCountingASkip() {
        Lane2ImmediateRecorder recorder = recorder();
        ImmediateGroup group = group(VulkanImmediateFormats.COMBINE4, orthographic());
        group.fog = null;
        ByteBuffer push = ByteBuffer.allocate(256);
        recorder.facet$writeFogPush(group, push);
        assertEquals(0.0f, push.getFloat(156), 0.0f);
        assertEquals(0L, recorder.combine4FogSkipCount(), "fog off is not a skipped fog");
    }
}
