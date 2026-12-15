package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Source pins for the slow-frame println cap (facet-perftail-1215): the three
 * unbounded &gt;50 ms slow-frame lines (FACET_SLOT_WAIT, FACET_BOUNDARY_SLOW,
 * FACET_PRESENT_SLOW) used to print on every slow frame, so during a sustained
 * GPU stall the synchronized stdout write amplified exactly the frames that
 * define p95/p99. Each site is now gated by a per-instance counter against the
 * shared {@code FrameCoordinator.SLOW_FRAME_PRINT_LIMIT} budget, in the same
 * bounded style as VulkanSwapchain's presentTraces / unconfirmedDrains caps.
 * The waits and presents themselves stay measured (slotWaitNanos,
 * FrameBudgetTimings, present timing summaries); only the repeated println is
 * capped. The code's shape is itself the contract here (a bounded number of
 * print sites, each counter-gated), which is the AGENTS.md exception for
 * source pins; the sites also sit on device-bound frame paths a headless
 * test cannot execute.
 */
class SlowFramePrintCapContractTest {

    private static final String FRAME_COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";
    private static final String PRESENT_SWAPCHAIN =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/PresentSwapchain.java";

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + 1)) {
            count++;
        }
        return count;
    }

    @Test
    void slowFramePrintLimitIsDeclaredOnce() throws IOException {
        String coordinator = read(FRAME_COORDINATOR);
        assertEquals(1, occurrences(coordinator, "static final int SLOW_FRAME_PRINT_LIMIT = 12;"),
                "the shared slow-frame print budget is declared exactly once");
    }

    @Test
    void slotWaitPrintIsCounterGated() throws IOException {
        String coordinator = read(FRAME_COORDINATOR);
        assertTrue(coordinator.contains(
                "waitNanos > 50_000_000L && this.slotWaitSlowPrints < SLOW_FRAME_PRINT_LIMIT"),
                "FACET_SLOT_WAIT only prints inside its counter budget");
        assertTrue(coordinator.contains("this.slotWaitSlowPrints++;"),
                "each FACET_SLOT_WAIT print consumes budget");
        assertEquals(1, occurrences(coordinator, "\"[Facet] FACET_SLOT_WAIT millis=\""),
                "exactly one FACET_SLOT_WAIT print site");
    }

    @Test
    void boundarySlowPrintIsCounterGated() throws IOException {
        String coordinator = read(FRAME_COORDINATOR);
        assertTrue(coordinator.contains(
                "boundaryNanos > 50_000_000L && this.boundarySlowPrints < SLOW_FRAME_PRINT_LIMIT"),
                "FACET_BOUNDARY_SLOW only prints inside its counter budget");
        assertTrue(coordinator.contains("this.boundarySlowPrints++;"),
                "each FACET_BOUNDARY_SLOW print consumes budget");
        assertEquals(1, occurrences(coordinator, "\"[Facet] FACET_BOUNDARY_SLOW millis=\""),
                "exactly one FACET_BOUNDARY_SLOW print site");
    }

    @Test
    void presentSlowPrintIsCounterGated() throws IOException {
        String present = read(PRESENT_SWAPCHAIN);
        assertTrue(present.contains(
                "presentNanos > 50_000_000L && this.presentSlowPrints < FrameCoordinator.SLOW_FRAME_PRINT_LIMIT"),
                "FACET_PRESENT_SLOW only prints inside the shared counter budget");
        assertTrue(present.contains("this.presentSlowPrints++;"),
                "each FACET_PRESENT_SLOW print consumes budget");
        assertEquals(1, occurrences(present, "\"[Facet] FACET_PRESENT_SLOW millis=\""),
                "exactly one FACET_PRESENT_SLOW print site");
    }
}
