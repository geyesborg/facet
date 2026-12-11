package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.DropContext;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.Reason;

/**
 * The repack extent in the drop-context ring (glprobe residual diagnosis, seat B):
 * a {@code repack_failed} drop's mechanism is one of three overflow shapes - a
 * raw-address offset, an oversized effective stride, a tiny shadow - and the failing
 * attribute's identity alone cannot split them. These tests pin that the extent the
 * bounds check failed on (offset, stride, shadow capacity, copied range) survives the
 * ring in order, that non-repack drops record -1 there rather than a stale extent,
 * that the verify tail prints the extent for a repack entry, and - end to end
 * through the executor - that the assembler's bounds check records the extent at the failure point
 * and the drop note carries it. The census is process-wide, so entries are found by the
 * unique vertex-array ids each test uses.
 */
final class DirectGlDropRepackExtentTest {

    @Test
    void repackNoteRecordsTheFullExtentInOrder() {
        int vao = 733101;
        long rawAddressOffset = 140_000_000_000_000L;

        DirectGlDropCensus.note(Reason.REPACK_FAILED, vao, 7, 0, 4,
                rawAddressOffset, 24, 4096, 3, 12);

        DropContext entry = findByVertexArray(vao);
        assertEquals(Reason.REPACK_FAILED, entry.reason());
        assertEquals(7, entry.currentProgram());
        assertEquals(0, entry.attribIndex());
        assertEquals(4, entry.attribBuffer());
        assertEquals(rawAddressOffset, entry.repackOffset(),
                "the offset is a long: the raw-address shape it exists to expose does not fit an int");
        assertEquals(24, entry.repackStride());
        assertEquals(4096, entry.repackShadowCapacity());
        assertEquals(3, entry.repackRangeStart());
        assertEquals(12, entry.repackRangeCount());
    }

    @Test
    void nonRepackNoteRecordsNoExtent() {
        int vao = 733102;

        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, vao, 6, 0, 194);

        DropContext entry = findByVertexArray(vao);
        assertEquals(-1L, entry.repackOffset(), "a non-repack drop has no repack extent");
        assertEquals(-1, entry.repackStride());
        assertEquals(-1, entry.repackShadowCapacity());
        assertEquals(-1, entry.repackRangeStart());
        assertEquals(-1, entry.repackRangeCount());
    }

    @Test
    void summaryTailPrintsTheExtentForARepackEntry() {
        int vao = 733103;
        DirectGlDropCensus.note(Reason.REPACK_FAILED, vao, 7, 0, 4,
                987_654_321L, 24, 128, 0, 4);

        String summary = DirectGlDropCensus.dropSummary();
        assertTrue(summary.contains("repack_failed vao=" + vao + " prog=7 attrib=0 buf=4"
                        + " off=987654321 stride=24 cap=128 range=0+4"),
                "the tail prints the extent beside the failing attribute: " + summary);
    }

    @Test
    void summaryTailOmitsTheExtentForOtherReasons() {
        int vao = 733104;
        DirectGlDropCensus.note(Reason.NO_PROGRAM, vao, 0, -1, -1);

        String summary = DirectGlDropCensus.dropSummary();
        assertTrue(summary.contains("no_program vao=" + vao + " prog=0 attrib=-1 buf=-1;")
                        || summary.contains("no_program vao=" + vao + " prog=0 attrib=-1 buf=-1]"),
                "a non-repack tail entry ends at its buffer: " + summary);
        assertFalse(summary.contains("no_program vao=" + vao + " prog=0 attrib=-1 buf=-1 off="),
                "no extent is printed for a drop that recorded none: " + summary);
    }

    @Test
    void assemblerRecordsTheExtentAtTheBoundsCheckEndToEnd() {
        // The bounds check fails on element 0 when the divisor attribute's offset alone lands
        // past the shadow: positions table of 64 bytes, attribute offset 128 - no instancing
        // subtlety needed, the first (only) broadcast element is already out of range. The draw
        // is dropped and the census entry must carry exactly the extent the check failed on.
        DirectGlExecutorTest.FakeSink sink = new DirectGlExecutorTest.FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        int program = executor.createProgram();
        int vs = executor.createShader(0x8B31);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(0x8B30);
        executor.shaderSource(fs, """
                #version 120
                void main() { gl_FragColor = vec4(1.0); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        org.junit.jupiter.api.Assumptions.assumeTrue(executor.getProgrami(program, 0x8B82) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int positions = executor.genBuffers();
        executor.bindBuffer(0x8892, positions);
        java.nio.ByteBuffer positionData = java.nio.ByteBuffer.allocateDirect(64)
                .order(java.nio.ByteOrder.nativeOrder());
        executor.bufferData(0x8892, positionData, 0x88E4);
        executor.vertexAttribIPointer(0, 4, 0x1404, 16, 128);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribDivisor(0, 1);
        int arena = executor.genBuffers();
        executor.bindBuffer(0x8892, arena);
        java.nio.ByteBuffer arenaData = java.nio.ByteBuffer.allocateDirect(8 * 12)
                .order(java.nio.ByteOrder.nativeOrder());
        executor.bufferData(0x8892, arenaData, 0x88E4);
        executor.vertexAttribPointer(1, 3, 0x1406, false, 12, 0);
        executor.enableVertexAttribArray(1);

        int element = executor.genBuffers();
        executor.bindBuffer(0x8893, element);
        java.nio.ByteBuffer indexData = java.nio.ByteBuffer.allocateDirect(3 * 4)
                .order(java.nio.ByteOrder.nativeOrder());
        indexData.putInt(0, 0);
        indexData.putInt(4, 1);
        indexData.putInt(8, 2);
        executor.bufferData(0x8893, indexData, 0x88E4);

        // The elements form: drawArraysInstanced is refused wholesale at the executor (the sink's
        // vertex input is per-vertex only), and more than one instance with a divisor attribute is
        // refused upstream of the repack - the broadcast path serves exactly the single-instance
        // elements shape, which is where the bounds check lives.
        executor.drawElementsInstanced(0x0004, 3, 0x1405, 0L, 1);

        assertEquals(1, executor.droppedDraws(), "the out-of-extent broadcast element refuses the draw");
        assertEquals(0, sink.draws.size(), "the refused draw submits nothing");
        DropContext entry = findByVertexArray(vao);
        assertEquals(Reason.REPACK_FAILED, entry.reason());
        assertEquals(0, entry.attribIndex(), "the divisor attribute the check failed on");
        assertEquals(positions, entry.attribBuffer());
        assertEquals(128L, entry.repackOffset(), "the attribute offset is the failing extent's start");
        assertEquals(16, entry.repackStride());
        assertEquals(64, entry.repackShadowCapacity(), "the shadow the element overflowed");
        assertEquals(0, entry.repackRangeStart());
        assertEquals(3, entry.repackRangeCount(), "the draw's vertex range rides the note");
    }

    // -- helpers ----------------------------------------------------------------

    private static DropContext findByVertexArray(int vao) {
        List<DropContext> ring = DirectGlDropCensus.contextRing();
        for (int i = ring.size() - 1; i >= 0; i--) {
            if (ring.get(i).vertexArray() == vao) {
                return ring.get(i);
            }
        }
        throw new AssertionError("no drop context recorded for vao " + vao);
    }

}
