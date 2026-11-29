package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.DropContext;
import org.soutalab.celtium.glcompat.backend.DirectGlDropCensus.Reason;

/**
 * The repack extent in the drop-context ring (glprobe residual diagnosis, seat B):
 * a {@code repack_failed} drop's mechanism is one of three overflow shapes - a
 * raw-address offset, an oversized effective stride, a tiny shadow - and the failing
 * attribute's identity alone cannot split them. These tests pin that the extent the
 * bounds check failed on (offset, stride, shadow capacity, copied range) survives the
 * ring in order, that non-repack drops record -1 there rather than a stale extent,
 * that the verify tail prints the extent for a repack entry, and - in source form -
 * that the assembler's bounds check records the extent at the failure point and the
 * drop note carries it. The census is process-wide, so entries are found by the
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
    void assemblerRecordsTheExtentAtTheBoundsCheckInSource() throws IOException {
        String source = Files.readString(findRepoFile(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/glcompat/backend/DirectGlDrawAssembler.java"));
        assertTrue(source.contains("this.lastRepackOffset = attrib.offset();")
                        && source.contains("this.lastRepackStride = attrib.effectiveStride();")
                        && source.contains("this.lastRepackShadowCapacity = shadow.capacity();")
                        && source.contains("this.lastRepackRangeStart = rangeStart;")
                        && source.contains("this.lastRepackRangeCount = rangeCount;"),
                "the bounds check records the extent it failed on, at the failure point");
        assertTrue(source.contains("noteDrop(DirectGlDropCensus.Reason.REPACK_FAILED,")
                        && source.contains("this.lastRepackOffset, this.lastRepackStride,"),
                "the repack drop note carries the recorded extent into the census");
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

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
