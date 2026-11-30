package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

/**
 * The shader/program id-space contract: both kinds draw their names from one
 * counter, as in real GL, so a numeric id names at most one object of either
 * kind. With independent counters the first program and the first shader both
 * took the number 1, and every id-resolving query that asks the program side
 * first (the capture entry's shared status answer does) answered a shader's
 * compile query with the program's state - compile status 0 and an empty info
 * log - which is what made a guest discard a successfully linked program
 * behind the empty {@code Shader lux:terrain error:}. These tests pin the
 * shared space at the store, the seat every query surface delegates to.
 */
class DirectGlProgramStoreIdSpaceTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_COMPILE_STATUS = 0x8B81;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void interleavedAllocationNeverReusesANumberAcrossKinds() {
        DirectGlProgramStore store = new DirectGlRuntime().programStore;
        Set<Integer> seen = new HashSet<>();
        for (int i = 0; i < 8; i++) {
            int program = store.createProgram();
            int vertex = store.createShader(GL_VERTEX_SHADER);
            int fragment = store.createShader(GL_FRAGMENT_SHADER);
            assertTrue(seen.add(program), "program id " + program + " was already handed out");
            assertTrue(seen.add(vertex), "shader id " + vertex + " was already handed out");
            assertTrue(seen.add(fragment), "shader id " + fragment + " was already handed out");
            assertTrue(store.isProgram(program));
            assertFalse(store.isShader(program));
            assertTrue(store.isShader(vertex));
            assertFalse(store.isProgram(vertex));
            assertTrue(store.isShader(fragment));
            assertFalse(store.isProgram(fragment));
        }
        assertFalse(store.isShader(0), "0 stays the no-object sentinel");
        assertFalse(store.isProgram(0), "0 stays the no-object sentinel");
    }

    @Test
    void aShaderCreatedAfterAProgramIsNotAnsweredAsThatProgram() {
        DirectGlProgramStore store = new DirectGlRuntime().programStore;
        int program = store.createProgram();
        int vertex = store.createShader(GL_VERTEX_SHADER);
        assertNotEquals(program, vertex,
                "the lux:terrain shape: the first shader must not take the first program's number");
        assertFalse(store.isProgram(vertex));
        store.shaderSource(vertex, """
                #version 120
                void main() { gl_Position = vec4(0.0); }
                """);
        store.compileShader(vertex);
        assertEquals(1, store.getShaderi(vertex, GL_COMPILE_STATUS),
                "the shader's own compile answer, not the program branch's default 0");
        assertEquals(0, store.getProgrami(program, GL_LINK_STATUS),
                "the program keeps its own answers for its own id");
    }

    @Test
    void deletionOfOneKindNeverRetiresTheOtherKindAndIdsStayMonotonic() {
        DirectGlProgramStore store = new DirectGlRuntime().programStore;
        int shader = store.createShader(GL_VERTEX_SHADER);
        int program = store.createProgram();
        store.deleteShader(shader);
        assertTrue(store.isProgram(program), "deleting a shader must not retire a program's name");
        int program2 = store.createProgram();
        int shader2 = store.createShader(GL_FRAGMENT_SHADER);
        store.deleteProgram(program2);
        assertTrue(store.isShader(shader2), "deleting a program must not retire a shader's name");
        int fresh = store.createShader(GL_VERTEX_SHADER);
        assertTrue(fresh > shader2 && fresh > program,
                "ids are never recycled: a fresh name is larger than every name handed out before");
    }
}
