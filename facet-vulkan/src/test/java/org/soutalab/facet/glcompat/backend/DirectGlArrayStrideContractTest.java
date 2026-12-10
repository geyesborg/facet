package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.junit.jupiter.api.Test;

/**
 * The direct route's array-supply contract: a loose array uniform occupies std140
 * element strides in the uniform block (a {@code vec3} element takes a 16-byte slot,
 * a scalar element likewise), while the guest's bulk {@code glUniform*fv} buffer packs
 * its elements tight. The store must de-stride the write - before this contract the
 * writers walked the block contiguously, so element 1 of a {@code vec3[3]} landed in
 * element 0's padding and elements past the first never received their values at all
 * (the same shape a struct member array reports through the translator's leaf
 * expansion, e.g. a {@code float w[3]} member). Readback through
 * {@code glGetUniformfv}/{@code glGetUniformiv} follows the same de-striding.
 */
class DirectGlArrayStrideContractTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec4 pos;
            void main() { gl_Position = pos; }
            """;

    private static final String ARRAY_FRAGMENT = """
            #version 120
            uniform vec3 palette[3];
            uniform float weights[3];
            uniform int counts[2];
            void main() {
                vec3 c = palette[0] + palette[1] + palette[2];
                float w = weights[0] + weights[1] + weights[2];
                gl_FragColor = vec4(c * w + float(counts[0] + counts[1]), 1.0);
            }
            """;

    private static final String STRUCT_ARRAY_FRAGMENT = """
            #version 120
            struct Band { float w[3]; vec3 tint; };
            uniform Band band;
            void main() {
                gl_FragColor = vec4(band.tint * (band.w[0] + band.w[1] + band.w[2]), 1.0);
            }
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
        store.useProgram(program);
        return program;
    }

    private static int offsetOf(DirectGlRecords.Program rec, String name) {
        for (var member : rec.compiled.uniforms()) {
            if (member.name().equals(name)) {
                return member.offset();
            }
        }
        throw new AssertionError("no uniform member named " + name);
    }

    @Test
    void bulkWritesLandOnStd140ElementStrides() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, ARRAY_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform3fv(store.getUniformLocation(program, "palette"),
                new float[] {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f});
        store.uniform1fv(store.getUniformLocation(program, "weights"),
                new float[] {0.5f, 0.25f, 0.125f});
        store.uniform1iv(store.getUniformLocation(program, "counts"),
                IntBuffer.wrap(new int[] {7, 11}));

        int palette = offsetOf(rec, "palette");
        assertEquals(1f, rec.uniformBlock.getFloat(palette));
        assertEquals(4f, rec.uniformBlock.getFloat(palette + 16),
                "element 1 sits at the std140 stride, not packed after element 0");
        assertEquals(6f, rec.uniformBlock.getFloat(palette + 16 + 8));
        assertEquals(7f, rec.uniformBlock.getFloat(palette + 32));
        assertEquals(9f, rec.uniformBlock.getFloat(palette + 32 + 8));

        int weights = offsetOf(rec, "weights");
        assertEquals(0.5f, rec.uniformBlock.getFloat(weights));
        assertEquals(0.25f, rec.uniformBlock.getFloat(weights + 16),
                "a scalar array strides 16 bytes per element under std140");
        assertEquals(0.125f, rec.uniformBlock.getFloat(weights + 32));

        int counts = offsetOf(rec, "counts");
        assertEquals(7, rec.uniformBlock.getInt(counts));
        assertEquals(11, rec.uniformBlock.getInt(counts + 16));
    }

    @Test
    void bulkReadbackDeStridesTheSameWay() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, ARRAY_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;

        store.uniform3fv(store.getUniformLocation(program, "palette"),
                new float[] {1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 9f});

        FloatBuffer out = FloatBuffer.allocate(9);
        store.getUniformfv(program, store.getUniformLocation(program, "palette"), out);
        // The store writes through a duplicate view, so this buffer's position never
        // moved; absolute gets below read what was written.
        out.clear();
        for (int i = 0; i < 9; i++) {
            assertEquals(i + 1f, out.get(i), "readback value " + i + " is the packed guest value");
        }
    }

    private static final String MATRIX_ARRAY_FRAGMENT = """
            #version 120
            uniform mat4 bones[2];
            uniform float tail;
            void main() {
                vec4 p = bones[0] * vec4(1.0) + bones[1] * vec4(1.0);
                gl_FragColor = p * tail;
            }
            """;

    @Test
    void matrixArrayBulkWriteSeatsEveryMatrixAndCapsAtMemberLength() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, MATRIX_ARRAY_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1f(store.getUniformLocation(program, "tail"), 7f);
        float[] matrices = new float[48];
        for (int i = 0; i < matrices.length; i++) {
            matrices[i] = i + 1f;
        }
        // Three matrices offered to a mat4[2]: both elements must land (the classic
        // entry used to drop everything past the first) and the third must not
        // overrun into the following member.
        store.uniformMatrix4(store.getUniformLocation(program, "bones"), false,
                FloatBuffer.wrap(matrices));

        int bones = offsetOf(rec, "bones");
        assertEquals(1f, rec.uniformBlock.getFloat(bones));
        assertEquals(16f, rec.uniformBlock.getFloat(bones + 60),
                "first matrix last column sits at its std140 vec4 slot");
        assertEquals(17f, rec.uniformBlock.getFloat(bones + 64),
                "second matrix of the array is seated, not dropped");
        assertEquals(32f, rec.uniformBlock.getFloat(bones + 64 + 60));
        assertEquals(7f, rec.uniformBlock.getFloat(offsetOf(rec, "tail")),
                "over-count matrix does not overrun the member");
    }

    @Test
    void structMemberArraysStrideThroughTheLeafSupply() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime, STRUCT_ARRAY_FRAGMENT);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);

        store.uniform1fv(store.getUniformLocation(program, "band.w"),
                new float[] {2f, 3f, 4f});
        store.uniform3f(store.getUniformLocation(program, "band.tint"), 0.5f, 0.25f, 0.125f);

        int w = offsetOf(rec, "band.w");
        assertEquals(2f, rec.uniformBlock.getFloat(w));
        assertEquals(3f, rec.uniformBlock.getFloat(w + 16));
        assertEquals(4f, rec.uniformBlock.getFloat(w + 32));
        int tint = offsetOf(rec, "band.tint");
        assertEquals(0.5f, rec.uniformBlock.getFloat(tint));
        assertEquals(0.125f, rec.uniformBlock.getFloat(tint + 8));
    }
}
