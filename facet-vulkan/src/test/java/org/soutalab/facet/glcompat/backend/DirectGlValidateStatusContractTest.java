package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * The program store's validate contract: {@code glValidateProgram} records an outcome and
 * {@code glGetProgrami(GL_VALIDATE_STATUS)} answers it. The converter's link compiled and
 * SPIR-V-linked every stage and created the sink program, so a linked program validates
 * and an unlinked one fails with the reason in the info log - the shape fp2's
 * ShaderManager reads when it validates every program it builds (its heightmap program
 * linked cleanly and was still answered 0 while validateProgram was an empty stub with
 * no status case in the query switch: FP2-LEG-RERUN8-VERDICTS-2026-12-01). A program
 * nobody validated yet answers from its link truth, in agreement with the capture
 * entry's fallback for ids with no record. The same switch's GL_ATTACHED_SHADERS case
 * answers the attached count (it previously returned the uniform block size under a
 * comment naming a different pname entirely).
 */
class DirectGlValidateStatusContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_VALIDATE_STATUS = 0x8B83;
    private static final int GL_ATTACHED_SHADERS = 0x8B85;

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec4 pos;
            void main() { gl_Position = pos; }
            """;

    private static final String PLAIN_FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static final String BROKEN_FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(undeclaredName); }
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
    void aLinkedProgramValidatesAndAnswersSoBeforeAndAfterTheCall() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, PLAIN_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        assertEquals(1, store.getProgrami(program, GL_LINK_STATUS));
        assertEquals(1, store.getProgrami(program, GL_VALIDATE_STATUS),
                "never validated: the answer follows the link truth");
        store.validateProgram(program);
        assertEquals(1, store.getProgrami(program, GL_VALIDATE_STATUS),
                "a successfully linked program validates");
    }

    @Test
    void aFailedLinkFailsValidationAndTheLogCarriesTheReason() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, BROKEN_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        assertEquals(0, store.getProgrami(program, GL_LINK_STATUS));
        assertEquals(0, store.getProgrami(program, GL_VALIDATE_STATUS),
                "never validated: an unlinked program answers 0");
        store.validateProgram(program);
        assertEquals(0, store.getProgrami(program, GL_VALIDATE_STATUS));
        assertFalse(store.getProgramInfoLog(program).isEmpty(),
                "the guest reads the reason from the info log");
    }

    @Test
    void aNeverLinkedProgramFailsValidationWithAReason() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlProgramStore store = runtime.programStore;
        int program = store.createProgram();
        store.validateProgram(program);
        assertEquals(0, store.getProgrami(program, GL_VALIDATE_STATUS));
        assertTrue(store.getProgramInfoLog(program).contains("not been linked"),
                "no link was ever attempted, so validate itself supplies the reason");
    }

    @Test
    void relinkingReplacesTheRecordedOutcome() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        DirectGlProgramStore store = runtime.programStore;
        int program = link(runtime, BROKEN_FRAGMENT);
        store.validateProgram(program);
        assertEquals(0, store.getProgrami(program, GL_VALIDATE_STATUS));
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, PLAIN_FRAGMENT);
        store.compileShader(fragment);
        store.detachShader(program, attachedFragment(store, program));
        store.attachShader(program, fragment);
        store.linkProgram(program);
        assertEquals(1, store.getProgrami(program, GL_LINK_STATUS));
        assertEquals(1, store.getProgrami(program, GL_VALIDATE_STATUS),
                "the stale failed validation must not outlive the new link");
        store.validateProgram(program);
        assertEquals(1, store.getProgrami(program, GL_VALIDATE_STATUS));
    }

    @Test
    void attachedShadersAnswersTheAttachedCount() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, PLAIN_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        assertEquals(2, store.getProgrami(program, GL_ATTACHED_SHADERS));
        store.detachShader(program, attachedFragment(store, program));
        assertEquals(1, store.getProgrami(program, GL_ATTACHED_SHADERS));
    }

    @Test
    void anUnknownProgramAnswersZero() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        assertEquals(0, runtime.programStore.getProgrami(9999, GL_VALIDATE_STATUS));
        runtime.programStore.validateProgram(9999);
        assertEquals(0, runtime.programStore.getProgrami(9999, GL_VALIDATE_STATUS));
    }

    private static int attachedFragment(DirectGlProgramStore store, int program) {
        int[] count = new int[1];
        int[] shaders = new int[4];
        store.getAttachedShaders(program, count, shaders);
        for (int i = 0; i < count[0]; i++) {
            if (store.getShaderi(shaders[i], 0x8B4F) == GL_FRAGMENT_SHADER) {
                return shaders[i];
            }
        }
        throw new IllegalStateException("no fragment shader attached");
    }
}
