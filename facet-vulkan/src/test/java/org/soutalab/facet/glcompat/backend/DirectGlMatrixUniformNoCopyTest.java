package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.FloatBuffer;
import org.junit.jupiter.api.Test;

/**
 * The matrix uniform writer ({@code DirectGlProgramStore.putMatrix}) reads the guest's
 * buffer in place: the FFP and compat uniform uploaders hand it one reused mat4 buffer on
 * every matrix change, and the writer used to copy that buffer into a fresh duplicate view
 * and a fresh {@code float[]} per call before seating it. The contract here is that the
 * in-place read seats exactly what the copy seated - every element, at every caller
 * position, transposed or not, for every square dimension and for matrix arrays capped at
 * the member length - leaves the caller's position and limit untouched, and no longer
 * allocates per call. Every assertion runs the production store on a linked program.
 */
class DirectGlMatrixUniformNoCopyTest {

    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;

    private static final String QUAD_VERTEX = """
            #version 120
            attribute vec4 pos;
            void main() { gl_Position = pos; }
            """;

    private static final String MATRIX_FRAGMENT = """
            #version 120
            uniform mat4 mv;
            uniform mat3 normalMat;
            uniform mat2 rot;
            uniform mat4 bones[2];
            uniform float tail;
            void main() {
                vec4 p = mv * vec4(1.0) + bones[0] * vec4(1.0) + bones[1] * vec4(1.0);
                vec3 n = normalMat * vec3(1.0);
                vec2 r = rot * vec2(1.0);
                gl_FragColor = (p + vec4(n, r.x + r.y)) * tail;
            }
            """;

    private static int link(DirectGlRuntime runtime) {
        DirectGlProgramStore store = runtime.programStore;
        int vertex = store.createShader(GL_VERTEX_SHADER);
        store.shaderSource(vertex, QUAD_VERTEX);
        store.compileShader(vertex);
        int fragment = store.createShader(GL_FRAGMENT_SHADER);
        store.shaderSource(fragment, MATRIX_FRAGMENT);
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

    /**
     * The pre-change seating, kept here as the oracle: copy {@code matricesToWrite}
     * matrices out of a duplicate, then place each element in its std140 column slot.
     */
    private static void referenceSeat(ByteBuffer block, int offset, int arrayLength, int dimension,
                                      boolean transpose, FloatBuffer matrices, int matrixCount) {
        FloatBuffer view = matrices.duplicate();
        int count = dimension * dimension;
        int toWrite = Math.min(matrixCount, view.remaining() / count);
        toWrite = Math.min(toWrite, Math.max(1, arrayLength));
        if (toWrite <= 0) {
            return;
        }
        float[] values = new float[count * toWrite];
        view.get(values);
        for (int m = 0; m < toWrite; m++) {
            for (int column = 0; column < dimension; column++) {
                for (int row = 0; row < dimension; row++) {
                    float value = transpose ? values[m * count + row * dimension + column]
                            : values[m * count + column * dimension + row];
                    int at = offset + (m * dimension * 4 + column * 4 + row) * 4;
                    if (at + 4 <= block.capacity()) {
                        block.putFloat(at, value);
                    }
                }
            }
        }
    }

    /** A direct float buffer of {@code length} distinct values, positioned at {@code position}. */
    private static FloatBuffer filled(int length, int position, float seed) {
        FloatBuffer buffer = ByteBuffer.allocateDirect(length * 4).order(ByteOrder.nativeOrder())
                .asFloatBuffer();
        for (int i = 0; i < length; i++) {
            buffer.put(i, seed + i * 1.5f);
        }
        buffer.position(position);
        return buffer;
    }

    private static void assertBlocksEqual(ByteBuffer expected, ByteBuffer actual, String what) {
        assertEquals(expected.capacity(), actual.capacity(), what + ": block size");
        for (int i = 0; i < expected.capacity(); i += 4) {
            assertEquals(expected.getInt(i), actual.getInt(i), what + ": block word at byte " + i);
        }
    }

    @Test
    void inPlaceReadSeatsWhatTheCopySeatedAtEveryPositionDimensionAndTranspose() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        String[] names = {"mv", "normalMat", "rot", "bones"};
        int[] dimensions = {4, 3, 2, 4};
        int[] arrayLengths = {1, 1, 1, 2};
        float seed = 1f;
        for (int u = 0; u < names.length; u++) {
            int location = store.getUniformLocation(program, names[u]);
            int dimension = dimensions[u];
            int count = dimension * dimension;
            for (boolean transpose : new boolean[] {false, true}) {
                // position 0, an unaligned position, and a buffer offering three matrices
                // (over the member length for every member here)
                for (int position : new int[] {0, 3, 17}) {
                    for (int offered : new int[] {1, 3}) {
                        FloatBuffer matrices = filled(position + count * offered, position, seed);
                        seed += 100f;
                        ByteBuffer expected = ByteBuffer.allocate(rec.uniformBlock.capacity())
                                .order(rec.uniformBlock.order());
                        expected.put(rec.uniformBlock.duplicate().clear()).clear();
                        referenceSeat(expected, offsetOf(rec, names[u]), arrayLengths[u], dimension,
                                transpose, matrices, Math.max(1, matrices.remaining() / count));
                        int limitBefore = matrices.limit();
                        rec.uniformsDirty = false;

                        switch (dimension) {
                            case 2 -> store.uniformMatrix2(location, transpose, matrices);
                            case 3 -> store.uniformMatrix3(location, transpose, matrices);
                            default -> store.uniformMatrix4(location, transpose, matrices);
                        }

                        String what = names[u] + " transpose=" + transpose + " position=" + position
                                + " offered=" + offered;
                        assertBlocksEqual(expected, rec.uniformBlock, what);
                        assertEquals(position, matrices.position(), what + ": caller position kept");
                        assertEquals(limitBefore, matrices.limit(), what + ": caller limit kept");
                        assertTrue(rec.uniformsDirty, what + ": write marks the block dirty");
                    }
                }
            }
        }
    }

    @Test
    void programAddressedWriteReadsInPlaceOnANonCurrentProgram() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int target = link(runtime);
        int current = link(runtime); // leaves the second program current
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(target);
        DirectGlRecords.Program other = store.programs.get(current);
        ByteBuffer otherBefore = ByteBuffer.allocate(other.uniformBlock.capacity())
                .order(other.uniformBlock.order());
        otherBefore.put(other.uniformBlock.duplicate().clear()).clear();

        FloatBuffer matrices = filled(5 + 32, 5, 40f);
        ByteBuffer expected = ByteBuffer.allocate(rec.uniformBlock.capacity()).order(rec.uniformBlock.order());
        expected.put(rec.uniformBlock.duplicate().clear()).clear();
        referenceSeat(expected, offsetOf(rec, "bones"), 2, 4, true, matrices, 2);

        store.programUniformMatrix(target, store.getUniformLocation(target, "bones"), 4, 4, true, matrices, 2);

        assertBlocksEqual(expected, rec.uniformBlock, "glProgramUniformMatrix4fv bones[2]");
        assertBlocksEqual(otherBefore, other.uniformBlock, "the current program is untouched");
        assertEquals(5, matrices.position(), "caller position kept");
    }

    @Test
    void shortBufferWritesNothing() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        rec.uniformsDirty = false;
        ByteBuffer before = ByteBuffer.allocate(rec.uniformBlock.capacity()).order(rec.uniformBlock.order());
        before.put(rec.uniformBlock.duplicate().clear()).clear();

        // 15 floats remain: less than one mat4, so the writer seats nothing.
        store.programUniformMatrix(program, store.getUniformLocation(program, "mv"), 4, 4, false,
                filled(20, 5, 9f), 1);

        assertBlocksEqual(before, rec.uniformBlock, "short buffer");
        assertEquals(false, rec.uniformsDirty, "a write that seats nothing leaves the block clean");
    }

    @Test
    void repeatedMatrixUploadDoesNotAllocatePerCall() {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        org.junit.jupiter.api.Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        org.junit.jupiter.api.Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        DirectGlRuntime runtime = new DirectGlRuntime();
        int program = link(runtime);
        DirectGlProgramStore store = runtime.programStore;
        DirectGlRecords.Program rec = store.programs.get(program);
        int mv = store.getUniformLocation(program, "mv");
        int normal = store.getUniformLocation(program, "normalMat");
        // The uploaders' shape: one reused direct mat4 buffer and one mat3 buffer.
        FloatBuffer mat4Buf = filled(16, 0, 1f);
        FloatBuffer mat3Buf = filled(9, 0, 50f);

        int rounds = 100_000;
        for (int r = 0; r < rounds; r++) {
            mat4Buf.put(r & 15, r);
            store.uniformMatrix4(mv, (r & 1) != 0, mat4Buf);
            store.uniformMatrix3(normal, false, mat3Buf);
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int r = 0; r < rounds; r++) {
            mat4Buf.put(r & 15, r);
            store.uniformMatrix4(mv, (r & 1) != 0, mat4Buf);
            store.uniformMatrix3(normal, false, mat3Buf);
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        // The last round (r = rounds - 1, odd) wrote transposed; its element 15 is r.
        int last = rounds - 1;
        int at = offsetOf(rec, "mv");
        assertEquals((float) last, rec.uniformBlock.getFloat(at + (3 * 4 + 3) * 4),
                "the final upload's last element is seated");
        assertEquals(0, mat4Buf.position(), "caller position kept across uploads");
        // Before the change each pair of calls copied 25 floats into fresh arrays plus two
        // duplicate views - several megabytes over these rounds.
        assertTrue(allocated < 64 * 1024,
                "matrix upload path allocated " + allocated + " bytes over " + rounds + " rounds");
    }
}
