package org.soutalab.facet.glcompat.recording.commands;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;

import java.nio.FloatBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A recorded mult-matrix command freezes one matrix twice: replay reads
 * only the buffer (execute rewinds it into glMultMatrix, which reads 16
 * floats), while the matrix is what toString reports. Nothing checked the
 * two halves agree, so a command could freeze a buffer that replays a
 * different transform than the matrix it claims, a short buffer that dies
 * unnamed at replay, or a null half. The command now refuses each desync
 * by name where it freezes; create() writes the buffer from the matrix it
 * stores, so the recorded shape is unchanged.
 */
class MultMatrixCmdBufferAgreementContractTest {

    private static Matrix4f matrix() {
        return new Matrix4f().translation(1.0f, 2.0f, 3.0f);
    }

    private static FloatBuffer bufferOf(Matrix4f matrix) {
        FloatBuffer buffer = BufferUtils.createFloatBuffer(16);
        matrix.get(buffer);
        buffer.rewind();
        return buffer;
    }

    @Test
    void bufferDisagreeingWithMatrixRefusedByName() {
        Matrix4f matrix = matrix();
        FloatBuffer buffer = bufferOf(new Matrix4f().translation(9.0f, 2.0f, 3.0f));
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new MultMatrixCmd(matrix, buffer));
        assertTrue(e.getMessage().contains("disagrees"), e.getMessage());
    }

    @Test
    void shortBufferRefusedByName() {
        FloatBuffer buffer = BufferUtils.createFloatBuffer(15);
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> new MultMatrixCmd(matrix(), buffer));
        assertTrue(e.getMessage().contains("15"), e.getMessage());
    }

    @Test
    void nullHalvesRefusedByName() {
        assertEquals("matrix", assertThrows(NullPointerException.class,
                () -> new MultMatrixCmd(null, bufferOf(matrix()))).getMessage());
        assertEquals("buffer", assertThrows(NullPointerException.class,
                () -> new MultMatrixCmd(matrix(), null)).getMessage());
        assertEquals("matrix", assertThrows(NullPointerException.class,
                () -> MultMatrixCmd.create(null)).getMessage());
    }

    @Test
    void agreeingHalvesAndFactoryStillFreeze() {
        Matrix4f matrix = matrix();
        MultMatrixCmd direct = new MultMatrixCmd(matrix, bufferOf(matrix));
        assertEquals(1.0f, direct.matrix().m30());
        MultMatrixCmd created = MultMatrixCmd.create(matrix);
        assertEquals(16, created.buffer().capacity());
        assertEquals(3.0f, created.buffer().get(14));
    }
}
