/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Device-free checks of the shared upsample push block used by all three
 * {@link PackBilateralUpsampler} recording paths.
 */
class PackBilateralUpsamplerPushConstantsTest {

    private static final int FLOAT_COUNT = 6;

    private static FloatBuffer write(int halfWidth, int halfHeight, int fullWidth, int fullHeight,
                                     float nearPlane, float farPlane) {
        FloatBuffer target = ByteBuffer.allocateDirect(FLOAT_COUNT * Float.BYTES)
                .order(ByteOrder.nativeOrder()).asFloatBuffer();
        PackBilateralUpsampler.writePushConstants(target, halfWidth, halfHeight, fullWidth, fullHeight,
                nearPlane, farPlane);
        return target;
    }

    @Test
    void clampsZeroPlanesToPositiveFloors() {
        FloatBuffer pc = write(640, 360, 1280, 720, 0f, 0f);
        assertEquals(0.01f, pc.get(4), 0f);
        assertEquals(1.0f, pc.get(5), 0f);
    }

    @Test
    void clampsPlanesBelowFloors() {
        float[] nearValues = {-10f, 0.009f};
        float[] farValues = {-3f, 0.5f};
        for (float near : nearValues) {
            for (float far : farValues) {
                FloatBuffer pc = write(64, 32, 128, 64, near, far);
                assertEquals(0.01f, pc.get(4), 0f, "near=" + near);
                assertEquals(1.0f, pc.get(5), 0f, "far=" + far);
            }
        }
    }

    @Test
    void preservesBoundaryAndNormalPlanes() {
        FloatBuffer boundary = write(64, 32, 128, 64, 0.01f, 1.0f);
        assertEquals(0.01f, boundary.get(4), 0f);
        assertEquals(1.0f, boundary.get(5), 0f);

        FloatBuffer normal = write(64, 32, 128, 64, 0.05f, 256f);
        assertEquals(0.05f, normal.get(4), 0f);
        assertEquals(256f, normal.get(5), 0f);
    }

    @Test
    void keepsLayoutOrderAndExposesTheFullSixFloatSpan() {
        FloatBuffer pc = write(640, 360, 1280, 720, 0.05f, 512f);
        assertEquals(640f, pc.get(0), 0f);
        assertEquals(360f, pc.get(1), 0f);
        assertEquals(1280f, pc.get(2), 0f);
        assertEquals(720f, pc.get(3), 0f);
        assertEquals(FLOAT_COUNT, pc.limit());
        assertEquals(0, pc.position());
        assertEquals(FLOAT_COUNT, pc.remaining());
    }
}
