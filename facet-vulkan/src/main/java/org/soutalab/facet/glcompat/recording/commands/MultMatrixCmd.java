package org.soutalab.facet.glcompat.recording.commands;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLStateManager;
import org.jetbrains.annotations.NotNull;
import org.joml.Matrix4f;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;
import java.util.Objects;
import org.soutalab.facet.glcompat.GLSMMatrices;

/**
 * Command: glMultMatrix(matrix)
 * Multiplies the current matrix by the specified matrix.
 */
public record MultMatrixCmd(Matrix4f matrix, FloatBuffer buffer) implements DisplayListCommand {

    public MultMatrixCmd {
        // The command freezes one matrix twice: replay reads only the
        // buffer (execute rewinds it into glMultMatrix, which reads 16
        // floats), while the matrix is what toString reports. Nothing
        // checked the two halves agree, so a command could freeze a
        // buffer that replays a different transform than the matrix it
        // claims, a short buffer that dies unnamed at replay, or a null
        // half. Refuse the desync where it freezes. The sole producer
        // (create, via TransformOptimizer) writes the buffer from the
        // matrix it stores, so no real command changes.
        Objects.requireNonNull(matrix, "matrix");
        Objects.requireNonNull(buffer, "buffer");
        if (buffer.capacity() < 16) {
            throw new IllegalArgumentException(
                    "MultMatrixCmd buffer holds " + buffer.capacity() + " floats, a matrix needs 16");
        }
        final float[] elements = {
            matrix.m00(), matrix.m01(), matrix.m02(), matrix.m03(),
            matrix.m10(), matrix.m11(), matrix.m12(), matrix.m13(),
            matrix.m20(), matrix.m21(), matrix.m22(), matrix.m23(),
            matrix.m30(), matrix.m31(), matrix.m32(), matrix.m33()
        };
        for (int i = 0; i < elements.length; i++) {
            if (Float.compare(buffer.get(i), elements[i]) != 0) {
                throw new IllegalArgumentException(
                        "MultMatrixCmd buffer disagrees with its matrix at element " + i
                                + ": buffer=" + buffer.get(i) + " matrix=" + elements[i]);
            }
        }
    }

    /**
     * Create a MultMatrixCmd with pre-allocated buffer.
     */
    public static MultMatrixCmd create(Matrix4f matrix) {
        Objects.requireNonNull(matrix, "matrix");
        final FloatBuffer buffer = BufferUtils.createFloatBuffer(16);
        matrix.get(buffer);
        buffer.rewind();
        return new MultMatrixCmd(new Matrix4f(matrix), buffer);
    }

    @Override
    public void execute() {
        buffer.rewind();
        GLSMMatrices.glMultMatrix(buffer);
    }

    @Override
    public @NotNull String toString() {
        return String.format("MultMatrix(%s)", matrix);
    }
}
