package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * The published point-size and line-width ranges are answered to GL queries exactly as
 * frozen, so {@link GlDeviceLimits#publish} refuses a range that is not finite and
 * ordered (and a granularity that is not finite and non-negative) by name, leaving
 * the previous snapshot answering. The point-size range must also be positive, as its
 * published pair is the derived effective range; the line-width pair is the device's
 * own report, whose minimum may legitimately be 0.0 (Intel ANV), so only a negative
 * minimum or a non-positive maximum is refused there.
 */
class GlDeviceLimitsPublishRangeContractTest {

    @AfterEach
    void unpublish() {
        GlDeviceLimits.unpublish();
    }

    private static void publish(float pointMin, float pointMax, float granularity,
                                float lineMin, float lineMax) {
        GlDeviceLimits.publish(8192, 4096, 4096, 24, 48,
                pointMin, pointMax, granularity, lineMin, lineMax, true);
    }

    @Test
    void validRangesPublishAndAnswer() {
        publish(1.0f, 255.875f, 0.125f, 1.0f, 8.0f);
        assertEquals(1.0f, GlDeviceLimits.pointSizeRangeMin());
        assertEquals(255.875f, GlDeviceLimits.pointSizeRangeMax());
        assertEquals(0.125f, GlDeviceLimits.pointSizeGranularity());
        assertEquals(1.0f, GlDeviceLimits.lineWidthMin());
        assertEquals(8.0f, GlDeviceLimits.lineWidthMax());
    }

    @Test
    void collapsedRangesPublish() {
        publish(1.0f, 1.0f, 1.0f, 1.0f, 1.0f);
        assertEquals(1.0f, GlDeviceLimits.pointSizeRangeMax());
        assertEquals(1.0f, GlDeviceLimits.lineWidthMax());
    }

    @Test
    void stateTrackerRangeQueriesAnswerThePublishedLimits() throws Exception {
        publish(1.0f, 64.0f, 0.25f, 1.5f, 7.5f);

        FloatBuffer lineRange = FloatBuffer.allocate(2);
        DirectGlExecutor.EXECUTOR.getFloat(0x0B22, lineRange);
        assertEquals(1.5f, lineRange.get(0), "GL_LINE_WIDTH_RANGE answers the published minimum");
        assertEquals(7.5f, lineRange.get(1), "GL_LINE_WIDTH_RANGE answers the published maximum");

        FloatBuffer aliasedLineRange = FloatBuffer.allocate(2);
        DirectGlExecutor.EXECUTOR.getFloat(0x846E, aliasedLineRange);
        assertEquals(1.5f, aliasedLineRange.get(0), "GL_ALIASED_LINE_WIDTH_RANGE answers the same minimum");
        assertEquals(7.5f, aliasedLineRange.get(1), "GL_ALIASED_LINE_WIDTH_RANGE answers the same maximum");
        assertEquals(1.5f, DirectGlExecutor.EXECUTOR.getFloat(0x0B22),
                "the scalar form of the line-width range answers its first component");

        Object previousEntry = null;
        java.lang.reflect.Field installedField = null;
        try {
            var ctor = org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.class
                    .getDeclaredConstructor();
            ctor.setAccessible(true);
            installedField = org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.class
                    .getDeclaredField("installed");
            installedField.setAccessible(true);
            previousEntry = installedField.get(null);
            installedField.set(null, ctor.newInstance());
            long captureOut = org.lwjgl.system.MemoryUtil.nmemAlloc(8);
            try {
                org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.getFloats(0x0B22, captureOut, false);
                assertEquals(1.5f, org.lwjgl.system.MemoryUtil.memGetFloat(captureOut),
                        "capture GL_LINE_WIDTH_RANGE answers the published minimum");
                assertEquals(7.5f, org.lwjgl.system.MemoryUtil.memGetFloat(captureOut + 4L),
                        "capture GL_LINE_WIDTH_RANGE answers the published maximum");
                org.lwjgl.system.MemoryUtil.memPutFloat(captureOut, -1.0f);
                org.lwjgl.system.MemoryUtil.memPutFloat(captureOut + 4L, -1.0f);
                org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry.getFloats(0x846E, captureOut, false);
                assertEquals(1.5f, org.lwjgl.system.MemoryUtil.memGetFloat(captureOut),
                        "capture GL_ALIASED_LINE_WIDTH_RANGE answers the same minimum");
                assertEquals(7.5f, org.lwjgl.system.MemoryUtil.memGetFloat(captureOut + 4L),
                        "capture GL_ALIASED_LINE_WIDTH_RANGE answers the same maximum");
            } finally {
                org.lwjgl.system.MemoryUtil.nmemFree(captureOut);
            }
        } finally {
            if (installedField != null) {
                installedField.set(null, previousEntry);
            }
        }

        FloatBuffer pointRange = FloatBuffer.allocate(2);
        DirectGlExecutor.EXECUTOR.getFloat(0x0B12, pointRange);
        assertEquals(1.0f, pointRange.get(0), "GL_POINT_SIZE_RANGE stays on the published point minimum");
        assertEquals(64.0f, pointRange.get(1), "GL_POINT_SIZE_RANGE stays on the published point maximum");
    }

    @Test
    void nonFinitePointRangeRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> publish(Float.NaN, 8.0f, 0.125f, 1.0f, 8.0f));
        assertTrue(e.getMessage().contains("pointSizeRange"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, Float.POSITIVE_INFINITY, 0.125f, 1.0f, 8.0f));
    }

    @Test
    void invertedOrNonPositivePointRangeRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> publish(8.0f, 1.0f, 0.125f, 1.0f, 8.0f));
        assertTrue(e.getMessage().contains("pointSizeRange"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> publish(0.0f, 8.0f, 0.125f, 1.0f, 8.0f));
    }

    @Test
    void badGranularityRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, Float.NaN, 1.0f, 8.0f));
        assertTrue(e.getMessage().contains("pointSizeGranularity"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, -0.125f, 1.0f, 8.0f));
    }

    @Test
    void zeroMinimumLineRangePublishesAndAnswers() {
        // Intel ANV reports lineWidthRange [0.0, 8.0] on HD Graphics 620; the pair is
        // published as reported and the answer paths raise the effective minimum to 1.0.
        publish(1.0f, 255.875f, 0.125f, 0.0f, 8.0f);
        assertEquals(1.0f, GlDeviceLimits.lineWidthMin());
        assertEquals(8.0f, GlDeviceLimits.lineWidthMax());
        assertEquals(1.0f, GlDeviceLimits.clampLineWidth(0.5f));
        assertEquals(4.0f, GlDeviceLimits.clampLineWidth(4.0f));
    }

    @Test
    void badLineRangeRefusedByName() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, 8.0f, 1.0f));
        assertTrue(e.getMessage().contains("lineWidthRange"), e.getMessage());
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, Float.NaN, 8.0f));
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, 0.0f, Float.NaN));
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, 0.0f, Float.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, -1.0f, 8.0f));
        assertThrows(IllegalArgumentException.class,
                () -> publish(1.0f, 8.0f, 0.125f, 0.0f, 0.0f));
    }

    @Test
    void refusedPublishLeavesPreviousSnapshotAnswering() {
        publish(1.0f, 64.0f, 0.25f, 1.0f, 4.0f);
        assertThrows(IllegalArgumentException.class,
                () -> publish(Float.NaN, 8.0f, 0.125f, 1.0f, 8.0f));
        assertEquals(64.0f, GlDeviceLimits.pointSizeRangeMax());
        assertEquals(0.25f, GlDeviceLimits.pointSizeGranularity());
        assertEquals(4.0f, GlDeviceLimits.lineWidthMax());
    }
}
