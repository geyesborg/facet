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
        DirectGlRuntime runtime = new DirectGlRuntime();
        runtime.setSink(sink);

        int program = runtime.programStore.createProgram();
        int vs = runtime.programStore.createShader(GL_VERTEX_SHADER);
        runtime.programStore.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        runtime.programStore.attachShader(program, vs);
        int fs = runtime.programStore.createShader(GL_FRAGMENT_SHADER);
        runtime.programStore.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(1.0); }
                """);
        runtime.programStore.attachShader(program, fs);

        runtime.programStore.linkProgram(program);
        Assumptions.assumeTrue(runtime.programStore.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable in this JVM");
        DirectGlRecords.Program rec = runtime.programStore.programs.get(program);
        long firstHandle = rec.sinkHandle;
        assertNotEquals(0L, firstHandle);

        // Relinking with identical sources reuses the existing sink handle and applies new pre-link attrib binds.
        runtime.programStore.bindAttribLocation(program, 5, "position");
        runtime.programStore.linkProgram(program);
        assertEquals(1, runtime.programStore.getProgrami(program, GL_LINK_STATUS));
        assertEquals(firstHandle, rec.sinkHandle, "identical-source relink must reuse sinkHandle");
        assertEquals(5, runtime.programStore.getAttribLocation(program, "position"));

        // Modifying shader source forces recompilation and replaces the sink handle.
        runtime.programStore.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(0.5); }
                """);
        runtime.programStore.linkProgram(program);
        assertEquals(1, runtime.programStore.getProgrami(program, GL_LINK_STATUS));
        assertNotEquals(firstHandle, rec.sinkHandle, "changed-source relink must create a fresh sinkHandle");
    }
}
