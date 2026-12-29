package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import java.nio.ByteBuffer;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

/**
 * A failed {@code glProgramBinary} load sets {@code GL_LINK_STATUS} false, so the
 * locations cached for the program's previous link no longer describe it.
 * {@code glLinkProgram} retires those locations before relinking; the binary
 * route only retired them after a successful load, leaving a failed load's
 * stale locations published for {@code CompatUniformManager.onUseProgram} to
 * keep uploading under.
 */
class ProgramBinaryCompatUniformRetirementContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String QUAD_VERTEX = """
            #version 120
            void main() { gl_Position = vec4(0.0); }
            """;

    private static final String FOG_FRAGMENT = """
            #version 120
            uniform float glsm_FogDensity;
            void main() { gl_FragColor = vec4(glsm_FogDensity); }
            """;

    @BeforeEach
    void cachingOnThisThread() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
    }

    /** Creates and links a program exposing {@code glsm_FogDensity}, registered with the manager. */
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
                "the CPU link must succeed for the retirement contract to mean anything");
        assertNotEquals(-1, EXECUTOR.getUniformLocation(program, "glsm_FogDensity"),
                "the linked program must expose glsm_FogDensity");
        CompatUniformManager.onLinkProgram(program, epoch);
        return program;
    }

    private static void deleteProgram(int program) {
        CompatUniformManager.onDeleteProgram(program);
        EXECUTOR.deleteProgram(program);
    }

    @Test
    void aFailedBinaryLoadRetiresThePreviousLinksLocations() {
        int target = linkFogProgram();
        int foreign = linkFogProgram();
        try {
            // The store names another program, so a still-published target
            // state would align the store to the target on use.
            EXECUTOR.useProgram(foreign);
            long alignmentsBefore = CompatUniformManager.programAlignmentCount();

            ByteBuffer binary = BufferUtils.createByteBuffer(4);
            GLSMPrograms.glProgramBinary(target, 0, binary);
            assertEquals(GL11.GL_FALSE, EXECUTOR.getProgrami(target, GL20.GL_LINK_STATUS),
                    "the binary load must fail for the retirement contract to mean anything");

            CompatUniformManager.onUseProgram(target);

            assertEquals(foreign, EXECUTOR.currentProgram(),
                    "a failed binary load retires the previous link's locations; "
                            + "using the program must not resurrect it into the store");
            assertEquals(alignmentsBefore, CompatUniformManager.programAlignmentCount(),
                    "no upload is attempted under the retired locations");
        } finally {
            deleteProgram(target);
            deleteProgram(foreign);
        }
    }

    @Test
    void relinkingAfterAFailedBinaryLoadPublishesFreshLocations() {
        int target = linkFogProgram();
        int foreign = linkFogProgram();
        try {
            GLSMPrograms.glProgramBinary(target, 0, BufferUtils.createByteBuffer(4));
            assertEquals(GL11.GL_FALSE, EXECUTOR.getProgrami(target, GL20.GL_LINK_STATUS));

            long epoch = CompatUniformManager.beforeLinkProgram(target);
            EXECUTOR.linkProgram(target);
            assertEquals(GL11.GL_TRUE, EXECUTOR.getProgrami(target, GL20.GL_LINK_STATUS),
                    "the relink must succeed for the fresh-locations pin to mean anything");
            CompatUniformManager.onLinkProgram(target, epoch);

            EXECUTOR.useProgram(foreign);
            long alignmentsBefore = CompatUniformManager.programAlignmentCount();
            CompatUniformManager.onUseProgram(target);

            assertEquals(target, EXECUTOR.currentProgram(),
                    "the relinked program's fresh locations are published and usable");
            assertEquals(alignmentsBefore + 1, CompatUniformManager.programAlignmentCount());
        } finally {
            deleteProgram(target);
            deleteProgram(foreign);
        }
    }

    @Test
    void aFailedBinaryLoadOnAnUnregisteredProgramPublishesNothing() {
        int target = EXECUTOR.createProgram();
        int foreign = linkFogProgram();
        try {
            EXECUTOR.useProgram(foreign);
            long alignmentsBefore = CompatUniformManager.programAlignmentCount();

            GLSMPrograms.glProgramBinary(target, 0, BufferUtils.createByteBuffer(4));
            CompatUniformManager.onUseProgram(target);

            assertEquals(foreign, EXECUTOR.currentProgram(),
                    "a program with no cached locations stays unpublished after a failed load");
            assertEquals(alignmentsBefore, CompatUniformManager.programAlignmentCount());
        } finally {
            deleteProgram(target);
            deleteProgram(foreign);
        }
    }
}
