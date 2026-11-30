package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The pre-draw flush gate keeps queued groups reachable when nothing is open
 * (rewrite-regression audit pre-0.2 item A7, from the 0.2.1..0.2.2-rc1 fix
 * {@code 1ded9bf10}).
 *
 * <p>The original failure: a flush that ran while no group was open returned
 * without flushing the groups already closed and queued, so those groups were
 * never drawn. The descendant seat is {@code Lane2ImmediateRecorder}'s
 * {@code flushPendingBeforeGlDraw}: its early return is the conjunction
 * "no open work <em>and</em> an empty queue", where "open work" is the open
 * mesh, the geometry lease and the font batch only - the queue is deliberately
 * not part of it, so a non-empty queue alone carries the call past the gate
 * into the group flush. The regression form is the bare
 * {@code if (!hasOpenWork) return;} (or the queue folded into the open-work
 * test), which re-seals the queued groups behind "nothing is open".
 *
 * <p>The recorder needs a live recording context, so the gate is pinned in the
 * source shape this codebase uses for recorder seats (the evicted-descriptor
 * rebuild pin is the same form).
 */
class FlushGateQueuedGroupsContractTest {

    @Test
    void theEarlyReturnNeedsAnEmptyQueueAsWellAsNoOpenWork() throws IOException {
        String gate = flushGate(source());
        assertTrue(gate.contains("if (!hasOpenWork && this.immediateGroups.isEmpty()) {"),
                "the flush returns early only when nothing is open AND nothing is queued");
        assertFalse(gate.contains("if (!hasOpenWork) return"),
                "A7's regression form: the bare open-work test seals queued groups");
        assertFalse(gate.contains("if (!hasOpenWork) {"),
                "the same seal in block form is still the regression");
        assertTrue(gate.contains("still need flushing even when nothing is currently open"),
                "the seat keeps the rule's reason: pre-closed groups flush with nothing open");
    }

    @Test
    void openWorkIsTheOpenShapesOnlyNeverTheQueue() throws IOException {
        String gate = flushGate(source());
        int start = gate.indexOf("boolean hasOpenWork =");
        assertTrue(start >= 0, "the gate computes its open-work test");
        int end = gate.indexOf(";", start);
        String openWork = gate.substring(start, end);
        assertTrue(openWork.contains("this.currentImmediateMesh != null"),
                "an open mesh is open work");
        assertTrue(openWork.contains("this.currentGeometryLease != null"),
                "an open geometry lease is open work");
        assertTrue(openWork.contains("this.fontBatch.facet$hasPendingWork()"),
                "a held glyph run is open work");
        assertFalse(openWork.contains("immediateGroups"),
                "the queue must not be folded into the open-work test: queued groups"
                        + " are the thing the gate exists to let through");
    }

    @Test
    void aQueuedGroupReachesTheFlushWithoutAnythingOpening() throws IOException {
        String gate = flushGate(source());
        int gateAt = gate.indexOf("if (!hasOpenWork && this.immediateGroups.isEmpty()) {");
        int closeAt = gate.indexOf("closeCurrentImmediateGroup();");
        int countedAt = gate.indexOf("this.flushBeforeGlDrawWithGroups++;");
        assertTrue(gateAt >= 0, "the conjunction gate exists");
        assertTrue(closeAt > gateAt,
                "past the gate, an open group is closed into the queue");
        assertTrue(countedAt > closeAt,
                "and the call then reaches the group flush proper - the path a queue-only"
                        + " call takes, with no group ever opened");
    }

    /** The flush entry's head: from its signature through the group-flush counter. */
    private static String flushGate(String source) {
        String counter = "this.flushBeforeGlDrawWithGroups++;";
        int start = source.indexOf("void flushPendingBeforeGlDraw() {");
        assertTrue(start >= 0, "flushPendingBeforeGlDraw exists");
        int end = source.indexOf(counter, start);
        assertTrue(end > start, "the gate's head reaches the group-flush counter");
        return source.substring(start, end + counter.length());
    }

    private static String source() throws IOException {
        return Files.readString(sourcePath(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java"));
    }

    private static Path sourcePath(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException(
                "cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
