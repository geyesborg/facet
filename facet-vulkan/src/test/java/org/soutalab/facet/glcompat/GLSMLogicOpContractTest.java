package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * {@code glLogicOp} accepts only the sixteen logic ops
 * {@code GL_CLEAR}..{@code GL_SET}; any other opcode is
 * {@code GL_INVALID_ENUM} and leaves the recorded state unchanged. The GLSM
 * setter recorded whatever it was handed, so the {@code GL_LOGIC_OP_MODE}
 * query answered a refused opcode back and the executor's Vulkan mapping
 * silently fell back to COPY for it.
 */
final class GLSMLogicOpContractTest {

    @Test
    void undefinedLogicOpsAreRefusedAndTheQueryKeepsTheOldState() {
        try {
            GLSMBlend.glLogicOp(GL11.GL_XOR);
            assertEquals(GL11.GL_XOR, GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE));

            for (int bad : new int[] {0, GL11.GL_CLEAR - 1, GL11.GL_SET + 1, GL11.GL_FRONT, -1}) {
                GLSMBlend.glLogicOp(bad);
                assertEquals(GL11.GL_XOR, GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE),
                        "an undefined logic op must not replace the recorded one");
            }

            GLSMBlend.glLogicOp(GL11.GL_CLEAR);
            assertEquals(GL11.GL_CLEAR, GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE),
                    "the defined logic ops still land");
            GLSMBlend.glLogicOp(GL11.GL_SET);
            assertEquals(GL11.GL_SET, GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE),
                    "the defined logic ops still land");
        } finally {
            GLSMBlend.glLogicOp(GL11.GL_COPY);
            // The refused calls above record GL_INVALID_ENUM on the shared
            // executor; drain it so it cannot leak into another test.
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void undefinedLogicOpsRecordInvalidEnumInBothCacheModes() {
        boolean bypassCache = GLStateManager.BYPASS_CACHE;
        try {
            GLSMBlend.glLogicOp(GL11.GL_XOR);
            // Drain any error an earlier test left on the shared executor;
            // the assertions below are about this test's refused calls.
            // EXECUTOR.getError() is the tracker GLSMQueries.glGetError()
            // delegates to.
            DirectGlExecutor.EXECUTOR.getError();

            for (boolean bypass : new boolean[] {false, true}) {
                GLStateManager.BYPASS_CACHE = bypass;
                GLSMBlend.glLogicOp(GL11.GL_SET + 1);
                assertEquals(GL11.GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError(),
                        "an undefined logic op records GL_INVALID_ENUM, not GL_NO_ERROR"
                                + " (BYPASS_CACHE=" + bypass + ")");
                assertEquals(GL11.GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError(),
                        "the recorded error is read-and-clear");
                assertEquals(GL11.GL_XOR, GLSMQueries.glGetInteger(GL11.GL_LOGIC_OP_MODE),
                        "recording the error must not move the recorded opcode");
            }
        } finally {
            GLStateManager.BYPASS_CACHE = bypassCache;
            GLSMBlend.glLogicOp(GL11.GL_COPY);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }
}
