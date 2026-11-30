package org.soutalab.celtium.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.FloatBuffer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.soutalab.celtium.glcompat.backend.DirectGlExecutor.EXECUTOR;

/**
 * The T-3 uniform-key contract (GL11/Forge seam census C-6, Neon escalation ruling
 * 2026-11-30): the compat uniform uploads resolve against the runtime store's current
 * program, not against the program {@code onUseProgram} was called for. The normal
 * path keeps the two equal, but a store left naming another program (the FFP variant,
 * a stale excursion value, or 0 after a delete) must not receive the upload under the
 * target program's location indices, and the upload must not drop either: the manager
 * aligns the store to the upload's program first. A deleted program is the one
 * exception - its state is invalid, its uploads keep dropping, and the guard must not
 * resurrect it into the store.
 */
class CompatUniformManagerProgramGuardContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String QUAD_VERTEX = """
            #version 120
            void main() { gl_Position = vec4(0.0); }
            """;

    private static final String FOG_FRAGMENT = """
            #version 120
            uniform float actinium_FogDensity;
            void main() { gl_FragColor = vec4(actinium_FogDensity); }
            """;

    private static final float DENSITY = 0.375f;
    private static final float SENTINEL = 9.0f;

    @BeforeEach
    void cachingOnThisThread() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
    }

    /** Creates and links a program exposing {@code actinium_FogDensity}, registered with the manager. */
    private static int linkFogProgram() {
        int vertex = EXECUTOR.createShader(GL_VERTEX_SHADER);
        EXECUTOR.shaderSource(vertex, QUAD_VERTEX);
        EXECUTOR.compileShader(vertex);
        int fragment = EXECUTOR.createShader(GL_FRAGMENT_SHADER);
        EXECUTOR.shaderSource(fragment, FOG_FRAGMENT);
        EXECUTOR.compileShader(fragment);
        int program = EXECUTOR.createProgram();
        EXECUTOR.attachShader(program, vertex);
        EXECUTOR.attachShader(program, fragment);
        long epoch = CompatUniformManager.beforeLinkProgram(program);
        EXECUTOR.linkProgram(program);
        assertEquals(GL11.GL_TRUE, EXECUTOR.getProgrami(program, GL20.GL_LINK_STATUS),
                "the CPU link must succeed for the guard contract to mean anything");
        CompatUniformManager.onLinkProgram(program, epoch);
        return program;
    }

    private static int fogLocation(int program) {
        int location = EXECUTOR.getUniformLocation(program, "actinium_FogDensity");
        assertNotEquals(-1, location, "the linked program must expose actinium_FogDensity");
        return location;
    }

    private static float readFog(int program) {
        FloatBuffer out = BufferUtils.createFloatBuffer(1);
        EXECUTOR.getUniformfv(program, fogLocation(program), out);
        return out.get(0);
    }

    @Test
    void uploadsLandInTheirOwnProgramWhenTheStoreNamesAnother() {
        int target = linkFogProgram();
        int foreign = linkFogProgram();
        GLStateManager.getFogState().setDensity(DENSITY);

        // The foreign program holds a sentinel at the same location index the
        // target's upload will use (identical sources, identical numbering).
        EXECUTOR.useProgram(foreign);
        EXECUTOR.uniform1f(fogLocation(foreign), SENTINEL);
        assertEquals(SENTINEL, readFog(foreign), 0.0f, "the sentinel prefill must land first");

        long alignmentsBefore = CompatUniformManager.programAlignmentCount();
        CompatUniformManager.onUseProgram(target);

        assertEquals(target, EXECUTOR.currentProgram(),
                "the guard aligns the store to the program being uploaded");
        assertEquals(alignmentsBefore + 1, CompatUniformManager.programAlignmentCount(),
                "the misalignment is counted, not silent");
        assertEquals(DENSITY, readFog(target), 0.0f, "the upload lands in its own program's block");
        assertEquals(SENTINEL, readFog(foreign), 0.0f,
                "the foreign program's block is not overwritten under the target's locations");
    }

    @Test
    void anAlignedStoreUploadsWithoutTheGuardFiring() {
        int target = linkFogProgram();
        GLStateManager.getFogState().setDensity(DENSITY);
        EXECUTOR.useProgram(target);

        long alignmentsBefore = CompatUniformManager.programAlignmentCount();
        CompatUniformManager.onUseProgram(target);

        assertEquals(alignmentsBefore, CompatUniformManager.programAlignmentCount(),
                "the normal path stays a single comparison - no alignment, no state change");
        assertEquals(DENSITY, readFog(target), 0.0f, "the upload still lands");
    }

    @Test
    void aDeletedProgramIsNotResurrectedIntoTheStore() {
        int target = linkFogProgram();
        EXECUTOR.useProgram(target);
        EXECUTOR.deleteProgram(target);
        CompatUniformManager.onDeleteProgram(target);
        assertEquals(0, EXECUTOR.currentProgram(), "the delete zeroed the store's program");

        long alignmentsBefore = CompatUniformManager.programAlignmentCount();
        CompatUniformManager.onUseProgram(target);

        assertEquals(0, EXECUTOR.currentProgram(),
                "a deleted program's uploads drop; the guard must not resurrect it");
        assertEquals(alignmentsBefore, CompatUniformManager.programAlignmentCount());
    }
}
