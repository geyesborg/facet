package org.soutalab.facet.vulkan.terrain.lane4;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.FrustumPlanes;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * #1822: the Option A far frustum's scratch form. {@code extractFarFrustumInto}
 * must write exactly the coefficients {@code extractFarFrustum} returns, in
 * full on every call (a reused scratch must not leak a previous frame's
 * planes), and must report non-finite output so the draw path can fall back
 * to the permissive frustum exactly as {@code FrustumPlanes.of} did.
 */
class Lane4FarFrustumScratchContractTest {

    private static float[] mvp() {
        Matrix4f proj = new Matrix4f().perspective((float) Math.toRadians(70.0), 16.0f / 9.0f, 16.0f, 1024.0f, true);
        Matrix4f mv = new Matrix4f().identity();
        return proj.mul(mv, new Matrix4f()).get(new float[16]);
    }

    @Test
    void intoWritesTheSameCoefficientsAsTheAllocatingForm() {
        float[] mvp = mvp();
        float[] out = new float[FrustumPlanes.FLOAT_COUNT];
        assertTrue(Lane4LodFrontend.extractFarFrustumInto(mvp, out));
        assertArrayEquals(Lane4LodFrontend.extractFarFrustum(mvp).coefficients(), out);
    }

    @Test
    void intoFullyOverwritesAReusedScratch() {
        float[] out = new float[FrustumPlanes.FLOAT_COUNT];
        assertTrue(Lane4LodFrontend.extractFarFrustumInto(mvp(), out));
        float[] first = out.clone();

        float[] moved = new Matrix4f().translation(64.0f, 0.0f, -128.0f).get(new float[16]);
        assertTrue(Lane4LodFrontend.extractFarFrustumInto(moved, out));
        assertArrayEquals(Lane4LodFrontend.extractFarFrustum(moved).coefficients(), out);
        // Sanity: the second write really is a different frustum, so the
        // agreement above cannot be a stale-scratch coincidence.
        boolean differs = false;
        for (int i = 0; i < out.length; i++) {
            differs |= out[i] != first[i];
        }
        assertTrue(differs);
    }

    @Test
    void nonFiniteMvpIsReportedAndTheAllocatingFormStaysPermissive() {
        float[] mvp = mvp();
        mvp[0] = Float.NaN;
        float[] out = new float[FrustumPlanes.FLOAT_COUNT];
        assertFalse(Lane4LodFrontend.extractFarFrustumInto(mvp, out));
        assertSame(FrustumPlanes.permissive(), Lane4LodFrontend.extractFarFrustum(mvp));
    }
}
