package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

/**
 * The program store's uniform-block contract: glGetUniformBlockIndex answers from the
 * compiled program's own block table (the translator's, in declaration order over uniform
 * blocks), so a guest that binds its blocks by name - Colored Lux's light buffers are the
 * measured caller, one {@code lightBuffer<i>} per program, rebound every frame - gets the
 * index its own binding calls then speak. A program with no blocks keeps the historical
 * answer 0; a program with blocks answers -1 for a name it does not declare.
 */
class DirectGlProgramStoreBlockTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec4 pos;
            void main() { gl_Position = pos; }
            """;

    private static final String TWO_BLOCK_FRAGMENT = """
            #version 120
            layout(std140) uniform lightBuffer0 { vec4 lights0[2]; };
            layout(std140) uniform lightBuffer1 { vec4 lights1[2]; };
            void main() { gl_FragColor = lights0[0] + lights1[0]; }
            """;

    private static final String NO_BLOCK_FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static int link(DirectGlRuntime runtime, String fragmentSource) {
        DirectGlProgramStore store = runtime.programStore;
        int vertex = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vertex, QUAD_VERTEX);
        store.compileShader(vertex);
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, fragmentSource);
        store.compileShader(fragment);
        int program = store.createProgram();
        store.attachShader(program, vertex);
        store.attachShader(program, fragment);
        store.linkProgram(program);
        return program;
    }

    @Test
    void blockIndicesFollowTheProgramsOwnTable() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, TWO_BLOCK_FRAGMENT);
        assertEquals(0, runtime.programStore.getUniformBlockIndex(program, "lightBuffer0"));
        assertEquals(1, runtime.programStore.getUniformBlockIndex(program, "lightBuffer1"));
        assertEquals(-1, runtime.programStore.getUniformBlockIndex(program, "lightBuffer2"),
                "a name the program does not declare is INVALID_INDEX, not another block's index");
    }

    @Test
    void aProgramWithoutBlocksKeepsTheHistoricalAnswer() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, NO_BLOCK_FRAGMENT);
        assertEquals(0, runtime.programStore.getUniformBlockIndex(program, "anything"),
                "no block table: the stub's unconditional 0 is the contract callers were written against");
    }

    @Test
    void anUnlinkedProgramHasNoBlocks() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = runtime.programStore.createProgram();
        assertEquals(-1, runtime.programStore.getUniformBlockIndex(program, "lightBuffer0"));
    }
}
