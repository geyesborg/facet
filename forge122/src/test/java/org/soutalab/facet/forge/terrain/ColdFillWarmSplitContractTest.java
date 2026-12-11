package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 21 cold-fill warm split (q-facet-v040-1321): the join leg's stAsync
 * worst was 917 ms because the snapshot wall budget checks only after an
 * issue, so the first fill of a frame paid every cold lazy face-table row of
 * its 27-section neighbourhood at once. The contract pinned here:
 *
 * <ul>
 *   <li>{@code scheduleBuilds} warms the neighbourhood palettes' rows under a
 *       per-frame warm budget before it captures, inside the stAsync span;</li>
 *   <li>a section whose rows are not all warm is deferred (stays dirty, ends
 *       the frame's scheduling) instead of capturing cold;</li>
 *   <li>the palette scan prices rows through a dense-id lookup that does not
 *       itself populate, and cached slices are skipped without a hold;</li>
 *   <li>the warm budgets are bounded well below the spike they replace, with
 *       the wider slice during load-in.</li>
 * </ul>
 *
 * <p>The ordering pins are source-shape contracts: the seat (warm before
 * capture, defer instead of capture) is itself the contract, and driving it
 * needs a live world the unit tests cannot stand up. The budget bounds are
 * judged by return value.
 */
class ColdFillWarmSplitContractTest {

    private static String read(String name) throws Exception {
        Path path = Path.of("forge122/src/main/java/org/soutalab/facet/forge/terrain", name);
        if (!Files.exists(path)) {
            path = Path.of("src/main/java/org/soutalab/facet/forge/terrain", name);
        }
        return Files.readString(path);
    }

    @Test
    void warmBudgetsAreBoundedAndWiderDuringLoadIn() {
        long load = FacetTerrainDriver.warmBudgetNanos(0);
        long flight = FacetTerrainDriver.warmBudgetNanos(256);
        assertTrue(flight > 0, "flight warm budget must admit progress");
        assertTrue(load > flight, "load-in warm budget is the wider slice");
        assertTrue(load <= 16_000_000L,
                "load-in warm budget stays far below the 917 ms cold fill: " + load);
    }

    @Test
    void scheduleBuildsWarmsBeforeCaptureAndDefersColdSections() throws Exception {
        String driver = read("FacetTerrainDriver.java");
        int schedule = driver.indexOf("private void scheduleBuilds(");
        int warm = driver.indexOf("warmNeighbourhoodStates(", schedule);
        int capture = driver.indexOf("ForgeSectionScanner.captureRaw(", schedule);
        assertTrue(schedule >= 0 && warm > schedule && capture > warm,
                "the warm split runs before the capture it protects");
        String warmSeat = driver.substring(warm, capture);
        assertTrue(warmSeat.contains("warmBudgetNanos(resident.size())"),
                "warming is bounded by the per-frame warm budget");
        assertTrue(warmSeat.contains("deferred = !warmFailed;")
                        && driver.indexOf("if (deferred) {", capture) > capture,
                "a section whose rows are not all warm defers to a later frame");
        int frameCounter = driver.indexOf("int[] frameWarmed = new int[1];", schedule);
        int pickLoop = driver.indexOf("for (int i = 0; i < picks; i++)", schedule);
        assertTrue(frameCounter > schedule && frameCounter < pickLoop,
                "the warm progress counter is allocated once per frame, before the pick loop");
        assertTrue(warmSeat.contains("frameWarmed)"),
                "every pick shares the frame warm counter");
        int unmark = driver.indexOf("unmarkDirty(k);", schedule);
        assertTrue(unmark > warm,
                "a deferred section was never un-dirtied, so its dirty age survives");
    }

    @Test
    void paletteScanPricesRowsWithoutPopulatingThem() throws Exception {
        String table = read("ForgeBlockFaceData.java");
        int dense = table.indexOf("int denseIdOfState(");
        assertTrue(dense >= 0, "dense-id lookup exists");
        String denseBody = table.substring(dense, table.indexOf("\n    }", dense));
        assertTrue(!denseBody.contains("ensurePopulated"),
                "pricing a row must not populate it: " + denseBody);

        String scanner = read("ForgeSectionScanner.java");
        int warm = scanner.indexOf("static boolean warmNeighbourhoodStates(");
        assertTrue(warm >= 0, "warm split exists");
        String warmBody = scanner.substring(warm,
                scanner.indexOf("captureStaticBlockEntities", warm));
        assertTrue(warmBody.contains("peekSection("),
                "cached slices are skipped: their rows warmed at install");
        assertTrue(warmBody.contains("warmShouldDefer(frameWarmed[0], System.nanoTime(), deadlineNanos)"),
                "the one-row minimum is frame-scoped (q-facet-v040-1357), not per pick");
        assertTrue(warmBody.contains("frameWarmed[0]++;"),
                "populated rows count against the shared frame counter");
        assertTrue(warmBody.contains("table.populateRow(id)"),
                "warming populates through the table's one-row unit");
    }

    @Test
    void warmMinimumRowGuaranteeIsFrameScoped() {
        // q-facet-v040-1357: the guarantee is one row per frame. Before any
        // row populated this frame, warming proceeds past the deadline (the
        // queue always advances); once one row has populated, every later
        // pick defers at the deadline instead of re-arming the minimum.
        long deadline = 1_000_000L;
        assertFalse(ForgeSectionScanner.warmShouldDefer(0, deadline + 1, deadline),
                "no row yet this frame: the minimum row still populates");
        assertTrue(ForgeSectionScanner.warmShouldDefer(1, deadline + 1, deadline),
                "one row already populated this frame: later picks defer");
        assertTrue(ForgeSectionScanner.warmShouldDefer(12, deadline, deadline),
                "at the deadline with rows populated, warming defers");
        assertFalse(ForgeSectionScanner.warmShouldDefer(12, deadline - 1, deadline),
                "before the deadline warming continues regardless of count");
    }
}
