package org.soutalab.facet.vulkan.pack;

import org.joml.Matrix4f;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1822 (Fly/upload tail): {@code PackFrameExecutor.captureTerrainSnapshot}
 * allocated a fresh {@code Matrix4f} and {@code float[16]} on every frame to compute
 * the pack main view-projection, while the synchronous execute path already reused
 * the executor's scratch pair for the identical computation. Both paths now go
 * through {@link PackFrameExecutor#computePackMainViewProj}, which writes into
 * caller-owned scratch and allocates nothing.
 *
 * <p>These tests execute that production helper directly: they pin that the
 * returned array is exactly the caller's scratch (identity, so no per-call
 * allocation can hide behind it), that repeated calls with different inputs
 * overwrite the scratch with the correct product, and that the values match an
 * independently computed fresh-allocation reference bit for bit.
 */
class PackMainViewProjScratchContractTest {

    /** The VK_Z_REMAP the production code applies: m22 = m32 = 0.5 on identity. */
    private static Matrix4f remap() {
        return new Matrix4f().m22(0.5f).m32(0.5f);
    }

    private static float[] reference(Matrix4f projection, Matrix4f modelView) {
        float[] out = new float[16];
        remap().mul(projection, new Matrix4f()).mul(modelView).get(out);
        return out;
    }

    @Test
    @DisplayName("helper returns the caller's scratch array and matrix, never a fresh one")
    void returnsCallerScratch() {
        Matrix4f scratchMatrix = new Matrix4f();
        float[] out = new float[16];
        Matrix4f projection = new Matrix4f().perspective(1.0f, 1.5f, 0.1f, 100.0f);
        Matrix4f modelView = new Matrix4f().translate(1.0f, 2.0f, -3.0f);

        float[] result = PackFrameExecutor.computePackMainViewProj(
                projection, modelView, scratchMatrix, out);

        assertSame(out, result);
        // The scratch matrix holds the product itself.
        float[] fromScratch = new float[16];
        scratchMatrix.get(fromScratch);
        assertArrayEquals(out, fromScratch, 0.0f);
    }

    @Test
    @DisplayName("values match the fresh-allocation reference exactly")
    void valuesMatchReference() {
        Matrix4f scratchMatrix = new Matrix4f();
        float[] out = new float[16];
        Matrix4f projection = new Matrix4f().perspective(1.2f, 16.0f / 9.0f, 0.05f, 256.0f);
        Matrix4f modelView = new Matrix4f()
                .rotateY(0.7f).rotateX(-0.2f).translate(-8.0f, -64.0f, 12.5f);

        PackFrameExecutor.computePackMainViewProj(projection, modelView, scratchMatrix, out);

        assertArrayEquals(reference(projection, modelView), out, 0.0f);
    }

    @Test
    @DisplayName("a second call overwrites the scratch completely (no stale elements)")
    void secondCallOverwrites() {
        Matrix4f scratchMatrix = new Matrix4f();
        float[] out = new float[16];
        Matrix4f projA = new Matrix4f().perspective(0.9f, 1.0f, 0.1f, 64.0f);
        Matrix4f viewA = new Matrix4f().translate(0.0f, 0.0f, -5.0f);
        Matrix4f projB = new Matrix4f().ortho(-4.0f, 4.0f, -3.0f, 3.0f, 0.1f, 50.0f);
        Matrix4f viewB = new Matrix4f().rotateZ(0.3f).translate(2.0f, -1.0f, -9.0f);

        PackFrameExecutor.computePackMainViewProj(projA, viewA, scratchMatrix, out);
        float[] first = out.clone();
        assertArrayEquals(reference(projA, viewA), first, 0.0f);

        float[] again = PackFrameExecutor.computePackMainViewProj(projB, viewB, scratchMatrix, out);
        assertSame(out, again);
        assertArrayEquals(reference(projB, viewB), out, 0.0f);
    }

    @Test
    @DisplayName("inputs are not mutated by the computation")
    void inputsNotMutated() {
        Matrix4f scratchMatrix = new Matrix4f();
        float[] out = new float[16];
        Matrix4f projection = new Matrix4f().perspective(1.0f, 1.25f, 0.1f, 128.0f);
        Matrix4f modelView = new Matrix4f().rotateX(0.4f).translate(-1.0f, -2.0f, -3.0f);
        float[] projBefore = new float[16];
        float[] viewBefore = new float[16];
        projection.get(projBefore);
        modelView.get(viewBefore);

        PackFrameExecutor.computePackMainViewProj(projection, modelView, scratchMatrix, out);

        float[] projAfter = new float[16];
        float[] viewAfter = new float[16];
        projection.get(projAfter);
        modelView.get(viewAfter);
        assertArrayEquals(projBefore, projAfter, 0.0f);
        assertArrayEquals(viewBefore, viewAfter, 0.0f);
    }
}
