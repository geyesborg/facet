package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Item 21 cold-fill warm split (q-facet-v040-1321; background form
 * q-facet-v040-1362). The first form populated lazy face-table rows on the
 * render thread under a per-frame warm budget, but the agera join leg
 * measured a single cold row at ~90 ms of render-thread CPU (stWarmRow p95
 * 93.9 ms / worst 107.8 ms in the frames=200 window, with stCapture p95
 * 0.6 ms and stFill 0 beside it), so stAsync p95 stayed at 95-99 ms after
 * PR #1167: the deadline check runs before the row and can never bound the
 * row itself. The contract pinned here:
 *
 * <ul>
 *   <li>{@code scheduleBuilds} prices the neighbourhood palettes' rows
 *       before it captures, inside the stAsync span;</li>
 *   <li>a section whose rows are not all warm is deferred (stays dirty)
 *       and the next pick still schedules;</li>
 *   <li>the palette scan queues cold rows for the background row warmer
 *       and never populates on the render thread;</li>
 *   <li>row publication is atomic, so the warmer's table writes are
 *       visible to the render thread that observes the row as warm.</li>
 * </ul>
 *
 * <p>The ordering pins are source-shape contracts: the seat (price before
 * capture, defer instead of capture, populate off the render thread) is
 * itself the contract, and driving it needs a live world the unit tests
 * cannot stand up.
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
    void scheduleBuildsPricesBeforeCaptureAndDefersColdSections() throws Exception {
        String driver = read("FacetTerrainDriver.java");
        int schedule = driver.indexOf("private void scheduleBuilds(");
        int warm = driver.indexOf("warmNeighbourhoodStates(", schedule);
        int capture = driver.indexOf("ForgeSectionScanner.captureRaw(", schedule);
        assertTrue(schedule >= 0 && warm > schedule && capture > warm,
                "the warm split runs before the capture it protects");
        assertTrue(driver.indexOf("if (deferred) {", capture) > capture,
                "a section whose rows are not all warm defers to a later frame");
        assertFalse(driver.contains("warmBudgetNanos"),
                "no render-thread warm budget remains: a single row outran it");
        int unmark = driver.indexOf("unmarkDirty(k);", schedule);
        assertTrue(unmark > warm,
                "a deferred section was never un-dirtied, so its dirty age survives");
    }

    @Test
    void paletteScanQueuesRowsWithoutPopulatingThem() throws Exception {
        String table = read("ForgeBlockFaceData.java");
        int dense = table.indexOf("int denseIdOfState(");
        assertTrue(dense >= 0, "dense-id lookup exists");
        String denseBody = table.substring(dense, table.indexOf("\n    }", dense));
        assertFalse(denseBody.contains("ensurePopulated"),
                "pricing a row must not populate it: " + denseBody);
        assertTrue(table.contains("void requestPopulate(int id)"),
                "the table owns the background row warmer queue");
        assertTrue(table.contains("AtomicIntegerArray rowPopulated"),
                "row publication is atomic across the warmer/render threads");

        String scanner = read("ForgeSectionScanner.java");
        int warm = scanner.indexOf("static boolean warmNeighbourhoodStates(");
        assertTrue(warm >= 0, "warm split exists");
        String warmBody = scanner.substring(warm,
                scanner.indexOf("captureStaticBlockEntities", warm));
        assertTrue(warmBody.contains("peekSection("),
                "cached slices are skipped: their rows warmed at install");
        assertTrue(warmBody.contains("table.requestPopulate(id)"),
                "cold rows queue for the background warmer");
        assertFalse(warmBody.contains("populateRow"),
                "the render thread never populates a row inside the scan");
    }
}
