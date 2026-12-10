package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;

import org.junit.jupiter.api.Test;

/**
 * {@code glUniform1iv} on a sampler location seats texture units, exactly as the
 * scalar {@code glUniform1i} does. The iv form used to fall through to the packed
 * uniform block writer, whose member lookup answers null for sampler locations,
 * so the assignment vanished silently and the sampler kept its link-time unit.
 * The readback side had the same hole: {@code glGetUniformiv/fv} on a sampler
 * location wrote nothing. These tests pin the single-sampler write, a run of
 * samplers addressed from the first, the non-sampler iv write staying on the
 * packed block, and both readbacks answering the seated unit.
 */
class DirectGlUniform1ivSamplerContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String VERTEX = """
            #version 120
            attribute vec2 position;
            void main() { gl_Position = vec4(position, 0.0, 1.0); }
            """;

    private static final String FRAGMENT = """
            #version 120
            uniform int mode;
            uniform sampler2D texA;
            uniform sampler2D texB;
            void main() {
                gl_FragColor = texture2D(texA, vec2(0.5)) + texture2D(texB, vec2(0.25))
                        + float(mode);
            }
            """;

    private static int link(DirectGlRuntime runtime) {
        DirectGlProgramStore store = runtime.programStore;
        int vertex = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vertex, VERTEX);
        store.compileShader(vertex);
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, FRAGMENT);
        store.compileShader(fragment);
        int program = store.createProgram();
        store.attachShader(program, vertex);
        store.attachShader(program, fragment);
        store.linkProgram(program);
        store.useProgram(program);
        return program;
    }

    private static int samplerIndexOf(DirectGlRecords.Program rec, String name) {
        for (int i = 0; i < rec.compiled.samplers().size(); i++) {
            if (rec.compiled.samplers().get(i).name().equals(name)) {
                return i;
            }
        }
        throw new AssertionError("no sampler named " + name);
    }

    @Test
    void uniform1ivSeatsASingleSamplerUnit() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1iv(store.getUniformLocation(program, "texB"), IntBuffer.wrap(new int[] {7}));

        assertEquals(7, rec.samplerUnits[samplerIndexOf(rec, "texB")]);
    }

    @Test
    void uniform1ivSeatsARunOfSamplersFromTheFirst() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        int first = Math.min(samplerIndexOf(rec, "texA"), samplerIndexOf(rec, "texB"));
        String firstName = rec.compiled.samplers().get(first).name();

        store.uniform1iv(store.getUniformLocation(program, firstName),
                IntBuffer.wrap(new int[] {3, 5}));

        assertEquals(3, rec.samplerUnits[first]);
        assertEquals(5, rec.samplerUnits[first + 1]);
    }

    @Test
    void uniform1ivOnAPlainMemberStillWritesThePackedBlock() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1iv(store.getUniformLocation(program, "mode"), IntBuffer.wrap(new int[] {9}));

        IntBuffer out = IntBuffer.allocate(1);
        store.getUniformiv(program, store.getUniformLocation(program, "mode"), out);
        assertEquals(9, out.get(0));
    }

    @Test
    void getUniformReadbackAnswersTheSeatedSamplerUnit() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        int location = store.getUniformLocation(program, "texA");
        store.uniform1iv(location, IntBuffer.wrap(new int[] {6}));

        IntBuffer ints = IntBuffer.wrap(new int[] {-1});
        store.getUniformiv(program, location, ints);
        assertEquals(6, ints.get(0));

        FloatBuffer floats = FloatBuffer.wrap(new float[] {-1f});
        store.getUniformfv(program, location, floats);
        assertEquals(6f, floats.get(0));
    }
}
