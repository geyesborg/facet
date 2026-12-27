package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;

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
        }
    }
}
