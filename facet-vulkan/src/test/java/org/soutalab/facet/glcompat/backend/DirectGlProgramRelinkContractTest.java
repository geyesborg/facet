package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * Contract test for identical-source relink reuse in {@link DirectGlProgramStore} (DS-4 / q-0173).
 */
final class DirectGlProgramRelinkContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    @Test
    void identicalSourceRelinkReusesSinkProgramWhileChangedSourceRecompiles() {
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);

        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(1.0); }
                """);
        executor.attachShader(program, fs);

        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable in this JVM");
        DirectGlRecords.Program rec = executor.runtime.programStore.programs.get(program);
        long firstHandle = rec.sinkHandle;
        assertNotEquals(0L, firstHandle);

        // Relinking with identical sources reuses the existing sink handle and applies new pre-link attrib binds.
        executor.bindAttribLocation(program, 5, "position");
        executor.linkProgram(program);
        assertEquals(1, executor.getProgrami(program, GL_LINK_STATUS));
        assertEquals(firstHandle, rec.sinkHandle, "identical-source relink must reuse sinkHandle");
        assertEquals(5, executor.getAttribLocation(program, "position"));

        // Modifying shader source forces recompilation and replaces the sink handle.
        executor.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(0.5); }
                """);
        executor.linkProgram(program);
        assertEquals(1, executor.getProgrami(program, GL_LINK_STATUS));
        assertNotEquals(firstHandle, rec.sinkHandle, "changed-source relink must create a fresh sinkHandle");
    }
}
