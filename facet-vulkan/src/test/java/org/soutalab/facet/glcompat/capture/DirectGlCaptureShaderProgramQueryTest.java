package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for the #449 split owner: the shader/program status query answers
 * live in {@code DirectGlCaptureShaderProgramQuery}. An id that is neither a
 * recorded program nor a recorded shader keeps the historical defaults, and
 * the parameter write path stores exactly the queried answer.
 */
final class DirectGlCaptureShaderProgramQueryTest {

    private static final int GL_COMPILE_STATUS = 0x8B81;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_VALIDATE_STATUS = 0x8B83;
    private static final int GL_INFO_LOG_LENGTH = 0x8B84;
    private static final int UNKNOWN_OBJECT = 999_999;

    @Test
    void unknownObjectKeepsTheDefaultAnswers() {
        assertEquals(1, DirectGlCaptureShaderProgramQuery.shaderProgramQueryAnswer(UNKNOWN_OBJECT, GL_LINK_STATUS));
        assertEquals(1, DirectGlCaptureShaderProgramQuery.shaderProgramQueryAnswer(UNKNOWN_OBJECT, GL_VALIDATE_STATUS));
        assertEquals(1, DirectGlCaptureShaderProgramQuery.shaderProgramQueryAnswer(UNKNOWN_OBJECT, GL_COMPILE_STATUS));
        assertEquals(0, DirectGlCaptureShaderProgramQuery.shaderProgramQueryAnswer(UNKNOWN_OBJECT, GL_INFO_LOG_LENGTH));
        assertEquals(0, DirectGlCaptureShaderProgramQuery.shaderProgramQueryAnswer(UNKNOWN_OBJECT, 0x9999));
    }

    @Test
    void shaderObjectParameterWritesTheAnswerAndIgnoresNullOut() {
        ByteBuffer out = MemoryUtil.memAlloc(4);
        try {
            long addr = MemoryUtil.memAddress(out);
            DirectGlCaptureShaderProgramQuery.shaderObjectParameter(UNKNOWN_OBJECT, GL_LINK_STATUS, addr);
            assertEquals(1, MemoryUtil.memGetInt(addr));
            DirectGlCaptureShaderProgramQuery.shaderObjectParameter(UNKNOWN_OBJECT, GL_INFO_LOG_LENGTH, addr);
            assertEquals(0, MemoryUtil.memGetInt(addr));
        } finally {
            MemoryUtil.memFree(out);
        }
        // A null out pointer is a no-op, not a crash.
        DirectGlCaptureShaderProgramQuery.shaderObjectParameter(UNKNOWN_OBJECT, GL_LINK_STATUS, 0L);
    }
}
