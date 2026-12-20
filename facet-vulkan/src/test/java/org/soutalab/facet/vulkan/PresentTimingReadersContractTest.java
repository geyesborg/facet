package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * D1 L4 follow-up: the reader wiring for two present counters, executed. The L4 leg's pass shape
 * asked for two readings the run could not produce: the pre-recorded transition re-record count
 * ({@code preRecordedTransitionPresents}) and the abandoned acquisition count
 * ({@code abandonedAcquisitions}). Both ride {@code presentTimingSummary()}, which is pure
 * arithmetic over the swapchain's counters, so the original source pins are replaced by
 * executions: the summary prints live counter values in key=value form, and
 * {@code facet$notePresentTime} - the one print site - emits the
 * {@code FACET_PRESENT_TIMING} line built from that summary on its 300-call cadence. The counter
 * increment seats live inside device-bound present paths, so they remain a documented structural
 * exception.
 */
class PresentTimingReadersContractTest {

    private final ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
    private PrintStream savedOut;

    @BeforeEach
    void captureStdout() {
        this.savedOut = System.out;
        System.setOut(new PrintStream(this.capturedOut));
    }

    @AfterEach
    void restoreStdout() {
        System.setOut(this.savedOut);
        PeriodicLog.setEnabledOverride(null);
    }

    private String output() {
        System.out.flush();
        return this.capturedOut.toString();
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static long longField(Object target, String name) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(target);
    }

    private static VulkanSwapchain swapchainShell() throws ReflectiveOperationException {
        VulkanSwapchain swapchain = TestInstances.allocate(VulkanSwapchain.class);
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        setField(swapchain, "context", context);
        return swapchain;
    }

    // ---- Execution tests --------------------------------------------------------

    /** The summary prints the transition re-record count live, in key=value form. */
    @Test
    void theTimingSummaryPrintsTheTransitionReRecordCount() throws ReflectiveOperationException {
        VulkanSwapchain swapchain = swapchainShell();
        assertTrue(swapchain.presentTimingSummary().contains("preRecordedTransitionPresents=0"),
                "an untouched census reads zero");
        setField(swapchain, "preRecordedTransitionPresents", 17L);
        assertTrue(swapchain.presentTimingSummary().contains("preRecordedTransitionPresents=17"),
                "the summary reads the counter live, so a leg can read the delta"
                        + " across a generation change: " + swapchain.presentTimingSummary());
    }

    /** The summary prints the abandoned acquisition count live, in key=value form. */
    @Test
    void theTimingSummaryPrintsTheAbandonedAcquisitionCount() throws ReflectiveOperationException {
        VulkanSwapchain swapchain = swapchainShell();
        setField(swapchain, "abandonedAcquisitions", 5L);
        assertTrue(swapchain.presentTimingSummary().contains("abandonedAcquisitions=5"),
                "the abandoned census rides the summary, so both arms of a leg compare as counts: "
                        + swapchain.presentTimingSummary());
    }

    /** The summary's arithmetic: per-call micros divide by the call count, guarding zero. */
    @Test
    void theSummaryArithmeticDividesPerCallAndGuardsZero() throws ReflectiveOperationException {
        VulkanSwapchain swapchain = swapchainShell();
        assertTrue(swapchain.presentTimingSummary().contains("presentPerCallMicros=0"),
                "no presents is zero micros per call, not a division fault");
        setField(swapchain, "presentCalls", 4L);
        setField(swapchain, "presentNanos", 8_000_000L);
        setField(swapchain, "presentWorstNanos", 3_000_000L);
        String summary = swapchain.presentTimingSummary();
        assertTrue(summary.contains("presentCalls=4"), summary);
        assertTrue(summary.contains("presentMillis=8"), summary);
        assertTrue(summary.contains("presentWorstMillis=3"), summary);
        assertTrue(summary.contains("presentPerCallMicros=2000"),
                "8ms over 4 calls is 2000 micros per call: " + summary);
    }

    /** The print seat: with periodic logs opted in, the 300th note emits the line from the summary. */
    @Test
    void theTimingLineCarriesTheSummaryAtTheCadence() throws ReflectiveOperationException {
        PeriodicLog.setEnabledOverride(Boolean.TRUE);
        VulkanSwapchain swapchain = swapchainShell();
        setField(swapchain, "preRecordedTransitionPresents", 9L);
        setField(swapchain, "abandonedAcquisitions", 2L);
        Method note = VulkanSwapchain.class.getDeclaredMethod("facet$notePresentTime", long.class);
        note.setAccessible(true);

        setField(swapchain, "presentCalls", 298L);
        note.invoke(swapchain, 1_000_000L);
        assertEquals(299L, longField(swapchain, "presentCalls"), "every note counts the present");
        assertTrue(output().isEmpty(),
                "the line is bounded to one in 300 presents - 299 is silent: " + output());

        note.invoke(swapchain, 5_000_000L);
        assertEquals(300L, longField(swapchain, "presentCalls"));
        assertEquals(6_000_000L, longField(swapchain, "presentNanos"), "the nanos accumulate");
        assertEquals(5_000_000L, longField(swapchain, "presentWorstNanos"), "the worst tracks the slowest present");
        String line = output();
        assertTrue(line.contains("FACET_PRESENT_TIMING"),
                "the 300th present prints the timing line: " + line);
        assertTrue(line.contains("preRecordedTransitionPresents=9")
                        && line.contains("abandonedAcquisitions=2"),
                "the printed line is built from the summary the counters were added to: " + line);
        assertTrue(line.contains("presentCalls=300"), line);

        this.capturedOut.reset();
        note.invoke(swapchain, 1_000_000L);
        assertTrue(output().isEmpty(),
                "the cadence re-arms: 301 is silent again: " + output());
    }

    // ---- Documented structural exception ---------------

    /**
     * Structural exception: the counter increments seat inside device-bound present paths
     * (generation-change re-records, abandoned acquisitions), so they cannot execute on a
     * CPU-only harness. The readers are executed above; this pin certifies the increments
     * still exist so the printed counts can never read as permanent zeros.
     */
    @Test
    void theCountersAreIncrementedAtTheirPresentPathSeats() throws IOException {
        String source = Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanSwapchain.java"));
        assertTrue(source.contains("this.preRecordedTransitionPresents++;"),
                "the re-record census is incremented where a pre-recorded transition set"
                        + " is re-recorded across a generation change");
        assertTrue(source.contains("this.abandonedAcquisitions++;"),
                "the abandoned census is incremented where an acquisition is abandoned");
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
}
