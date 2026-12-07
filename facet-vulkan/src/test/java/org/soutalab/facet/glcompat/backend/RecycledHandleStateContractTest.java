package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Recycled-handle state at the program store (0.3 harvest S5-T13, the store-level half).
 * <p>
 * Shader and program ids share one counter and are never reused (pinned by
 * {@code DirectGlProgramStoreIdSpaceTest}), and the executor-level lifetime rules - a shader
 * deleted while attached stays delete-pending until detached - are pinned by
 * {@code DirectGlObjectLifetimeContractTest}. What was unpinned is the store's own bookkeeping
 * at the same seams: a deleted shader's record is gone, so attaching its id afterwards cannot
 * resurrect its source into a later link (the previous program's fragment stage leaking into a
 * new program is the failure this excludes), and deleting a program forgets the program, not
 * its shaders - the same shader objects link again under a new program name.
 */
class RecycledHandleStateContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    private static final String VERTEX_SOURCE = """
            #version 120
            void main() { gl_Position = vec4(0.0); }
            """;
    private static final String FRAGMENT_SOURCE = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static int shader(DirectGlProgramStore store, int type, String source) {
        int shader = store.createShader(type);
        store.shaderSource(shader, source);
        return shader;
    }

    @Test
    void aDeletedShadersSourceDoesNotLeakIntoALaterLink() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlProgramStore store = runtime.programStore;

        int fragment = shader(store, GL_FRAGMENT_SHADER, FRAGMENT_SOURCE);
        store.deleteShader(fragment);
        assertFalse(store.isShader(fragment), "an unattached deleted shader's record is gone");

        int program = store.createProgram();
        store.attachShader(program, shader(store, GL_VERTEX_SHADER, VERTEX_SOURCE));
        store.attachShader(program, fragment);
        store.linkProgram(program);
        assertEquals(0, store.getProgrami(program, GL_LINK_STATUS),
                "the dead id contributes no fragment stage: the link fails instead of silently "
                        + "inheriting the deleted shader's source");
    }

    @Test
    void deletingAProgramKeepsItsShadersLinkable() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlProgramStore store = runtime.programStore;

        int vertex = shader(store, GL_VERTEX_SHADER, VERTEX_SOURCE);
        int fragment = shader(store, GL_FRAGMENT_SHADER, FRAGMENT_SOURCE);
        int program = store.createProgram();
        store.attachShader(program, vertex);
        store.attachShader(program, fragment);
        store.linkProgram(program);
        assertEquals(1, store.getProgrami(program, GL_LINK_STATUS), "premise: the pair links");

        store.deleteProgram(program);
        assertTrue(store.isShader(vertex), "the program's death is not its shaders' death");
        assertTrue(store.isShader(fragment));

        int successor = store.createProgram();
        store.attachShader(successor, vertex);
        store.attachShader(successor, fragment);
        store.linkProgram(successor);
        assertEquals(1, store.getProgrami(successor, GL_LINK_STATUS),
                "the same shader objects, sources intact, link under the new program name");
    }
}
