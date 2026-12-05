package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.DropContext;
import org.soutalab.facet.glcompat.backend.DirectGlDropCensus.Reason;
import org.soutalab.facet.vulkan.BackendCallCounters;

/**
 * The drop-context ring of {@link DirectGlDropCensus} (glprobe (b), second diagnosis):
 * the reason totals counted the probe's drops but could not attribute them - the same
 * reason fires for different scenes, and the mechanism behind a no_program drop turns
 * on the exact program id the store named. These tests pin the ring's recording (the
 * context fields survive in order), its bound (the oldest contexts are evicted, never
 * the newest), the verify summary's reason-by-VAO aggregation and tail, the assembler's
 * end-to-end context on a headless drop, and - in source form - the two seats that must
 * carry an attribute context (the unready gate and the repack failure) plus the Lane 3
 * sink cumulative the terminal verify line now carries beside the drop summary.
 * The census is process-wide, so counts are read as deltas and each test isolates
 * itself with a vertex-array id no other test uses.
 */
final class DirectGlDropContextTest {

    private static final int GL_TRIANGLES = 0x0004;

    @Test
    void contextNoteRecordsEveryFieldInOrder() {
        long recordedBefore = DirectGlDropCensus.contextsRecorded();

        DirectGlDropCensus.note(Reason.REPACK_FAILED, 7001, 55, 2, 9);
        DirectGlDropCensus.note(Reason.NO_PROGRAM, 7001, 0, -1, -1);

        assertEquals(recordedBefore + 2, DirectGlDropCensus.contextsRecorded(),
                "each context note is recorded exactly once");
        List<DropContext> ring = DirectGlDropCensus.contextRing();
        DropContext last = ring.get(ring.size() - 1);
        assertEquals(Reason.NO_PROGRAM, last.reason());
        assertEquals(7001, last.vertexArray());
        assertEquals(0, last.currentProgram(),
                "a store naming program 0 is recorded as 0, not as 'no context'");
        assertEquals(-1, last.attribIndex(), "a non-attribute drop records -1 for the attribute");
        assertEquals(-1, last.attribBuffer());
        DropContext previous = ring.get(ring.size() - 2);
        assertEquals(Reason.REPACK_FAILED, previous.reason());
        assertEquals(55, previous.currentProgram());
        assertEquals(2, previous.attribIndex(), "the failing attribute's index is recorded");
        assertEquals(9, previous.attribBuffer(), "the failing attribute's buffer is recorded");
    }

    @Test
    void ringIsBoundedAndEvictsTheOldestContexts() {
        int vao = 515151;
        long recordedBefore = DirectGlDropCensus.contextsRecorded();
        int written = DirectGlDropCensus.CONTEXT_RING_CAPACITY + 5;
        for (int i = 0; i < written; i++) {
            DirectGlDropCensus.note(Reason.NO_PROGRAM, vao, 1000 + i, -1, -1);
        }

        assertEquals(recordedBefore + written, DirectGlDropCensus.contextsRecorded(),
                "the recorded total keeps counting past the ring's bound");
        List<DropContext> ring = DirectGlDropCensus.contextRing();
        assertEquals(DirectGlDropCensus.CONTEXT_RING_CAPACITY, ring.size(),
                "the ring retains exactly its capacity, no more");
        assertEquals(1005, ring.get(0).currentProgram(),
                "the five oldest contexts were evicted; the sixth note is the oldest retained");
        assertEquals(1000 + written - 1, ring.get(ring.size() - 1).currentProgram(),
                "the newest context is always retained");
        for (DropContext entry : ring) {
            assertEquals(vao, entry.vertexArray(), "a full ring of one writer holds only its entries");
        }
    }

    @Test
    void summaryAggregatesTheRingByReasonAndVertexArray() {
        int vao = 424243;
        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, vao, 12, 0, 0);
        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, vao, 12, 1, 7);
        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, vao, 12, 2, 7);

        String summary = DirectGlDropCensus.dropSummary();
        assertTrue(summary.contains("directGlDropContextByReasonVao["),
                "the summary carries the reason-by-VAO bracket: " + summary);
        assertTrue(summary.contains("attrib_buffer_unready@" + vao + "=3"),
                "the three drops aggregate under their reason and VAO: " + summary);
        assertTrue(summary.contains("directGlDropContexts="),
                "the summary states how many contexts were recorded in all: " + summary);
    }

    @Test
    void summaryTailPrintsTheFullContextOfTheLatestDrops() {
        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, 616161, 777001, 1, 4);
        DirectGlDropCensus.note(Reason.ATTRIB_BUFFER_UNREADY, 616161, 777002, 3, 9);

        String summary = DirectGlDropCensus.dropSummary();
        assertTrue(summary.contains("directGlDropContextTail["),
                "the summary carries the tail bracket: " + summary);
        assertTrue(summary.contains("attrib_buffer_unready vao=616161 prog=777002 attrib=3 buf=9"),
                "the tail prints the newest drop's full context - program and failing attribute: "
                        + summary);
    }

    @Test
    void assemblerDropRecordsItsContextEndToEnd() {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(new DirectGlExecutorTest.FakeSink());
        long recordedBefore = DirectGlDropCensus.contextsRecorded();

        executor.drawArrays(GL_TRIANGLES, 0, 3);

        assertEquals(recordedBefore + 1, DirectGlDropCensus.contextsRecorded(),
                "an assembler drop records exactly one context");
        List<DropContext> ring = DirectGlDropCensus.contextRing();
        DropContext last = ring.get(ring.size() - 1);
        assertEquals(Reason.NO_PROGRAM, last.reason());
        assertEquals(0, last.vertexArray(), "the default vertex array is bound on a fresh executor");
        assertEquals(0, last.currentProgram(),
                "the store named no program - the id the mechanism split turns on is in the context");
        assertEquals(-1, last.attribIndex());
        assertEquals(-1, last.attribBuffer());
    }

    @Test
    void attributeSeatsCarryTheirContextInSource() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java"));
        assertTrue(source.contains(
                        "noteDrop(DirectGlDropCensus.Reason.ATTRIB_BUFFER_UNREADY, attrib.index(), attrib.buffer())"),
                "the unready gate names the first failing attribute and its buffer");
        assertTrue(source.contains("this.lastRepackAttribIndex = attrib.index();")
                        && source.contains("this.lastRepackAttribBuffer = attrib.buffer();"),
                "repack records the attribute its bounds check failed on");
        assertTrue(source.contains("noteDrop(DirectGlDropCensus.Reason.REPACK_FAILED,"),
                "the repack drop carries the recorded attribute context");
    }

    @Test
    void lane3SinkCumulativeCountsSinceBoot() {
        long callsBefore = BackendCallCounters.lane3SinkCalls();
        long drawsBefore = BackendCallCounters.lane3Draws();

        BackendCallCounters.noteLane3SinkCall(BackendCallCounters.Lane3Op.DRAW);
        BackendCallCounters.noteLane3Draw();

        assertEquals(callsBefore + 1, BackendCallCounters.lane3SinkCalls(),
                "the cumulative sink-call total only grows - it is not a window delta");
        assertEquals(drawsBefore + 1, BackendCallCounters.lane3Draws(),
                "the cumulative submitted-draw total only grows");
    }

    @Test
    void terminalVerifyCarriesTheSinkCumulativeBesideTheDropSummary() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java"));
        assertTrue(source.contains("DirectGlDropCensus.dropSummary()"),
                "the terminal verify still carries the drop summary");
        assertTrue(source.contains("lane3SinkCallsTotal=\" + BackendCallCounters.lane3SinkCalls()"),
                "the terminal verify carries the since-boot sink-call cumulative, "
                        + "so a probe period after the counter windows closed is still measured");
        assertTrue(source.contains("lane3DrawsTotal=\" + BackendCallCounters.lane3Draws()"),
                "the terminal verify carries the since-boot submitted-draw cumulative beside it");
    }

    // -- helpers ----------------------------------------------------------------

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
