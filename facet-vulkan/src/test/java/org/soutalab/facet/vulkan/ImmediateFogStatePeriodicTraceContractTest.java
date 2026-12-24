package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The periodic {@code FACET_FOG_STATE} trace sits behind the opt-in {@link PeriodicLog} gate
 * (default off), like the other periodic repeats: a normal session must not get a fog-state line
 * every five seconds. The gate covers only the print - the cadence/line counters advance exactly
 * as before - and the bounded feed/state lines stay ungated. The execution tests drive the
 * production seat; the one source pin exists because the gate's placement ahead of the print is
 * itself the contract (the {@code ShadowPassMetricsContractTest} pattern), so a refactor cannot
 * quietly move the print back outside it.
 */
class ImmediateFogStatePeriodicTraceContractTest {

    private static final String FOG_STATE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/ImmediateFogState.java";

    private final ByteArrayOutputStream capturedOut = new ByteArrayOutputStream();
    private PrintStream savedOut;

    @BeforeEach
    void captureStdout() {
        this.savedOut = System.out;
        System.setOut(new PrintStream(this.capturedOut, true, StandardCharsets.UTF_8));
    }

    @AfterEach
    void restoreStdout() {
        System.setOut(this.savedOut);
        PeriodicLog.setEnabledOverride(null);
    }

    private String output() {
        System.out.flush();
        return this.capturedOut.toString(StandardCharsets.UTF_8);
    }

    private static ImmediateFogState fresh() {
        return new ImmediateFogState(NativeRasterState.current());
    }

    /** Arms the trace so the next call is past the five-second cadence. */
    private static void armTrace(ImmediateFogState state) throws ReflectiveOperationException {
        Field nanos = ImmediateFogState.class.getDeclaredField("periodicNanos");
        nanos.setAccessible(true);
        nanos.setLong(state, System.nanoTime() - 6_000_000_000L);
    }

    private static int periodicLines(ImmediateFogState state) throws ReflectiveOperationException {
        Field lines = ImmediateFogState.class.getDeclaredField("periodicLines");
        lines.setAccessible(true);
        return lines.getInt(state);
    }

    private static void setPeriodicLines(ImmediateFogState state, int value)
            throws ReflectiveOperationException {
        Field lines = ImmediateFogState.class.getDeclaredField("periodicLines");
        lines.setAccessible(true);
        lines.setInt(state, value);
    }

    @Test
    void periodicTraceIsSilentByDefaultButCountersAdvance() throws ReflectiveOperationException {
        PeriodicLog.setEnabledOverride(Boolean.FALSE);
        ImmediateFogState state = fresh();
        armTrace(state);
        state.tracePeriodically(1L);
        assertFalse(output().contains("FACET_FOG_STATE"),
                "the periodic trace must not print without the PeriodicLog opt-in: " + output());
        assertEquals(1, periodicLines(state),
                "the cadence/line counters advance exactly as before; only the print is gated");
    }

    @Test
    void periodicTracePrintsWhenPeriodicLogsAreOptedIn() throws ReflectiveOperationException {
        PeriodicLog.setEnabledOverride(Boolean.TRUE);
        ImmediateFogState state = fresh();
        armTrace(state);
        state.tracePeriodically(7L);
        String line = output();
        assertTrue(line.contains("[Facet] FACET_FOG_STATE frame=7"),
                "an opted-in run still gets the periodic trace: " + line);
        assertTrue(line.contains("parametersFed=") && line.contains("stateId="),
                "the trace keeps its census fields: " + line);
        assertEquals(1, periodicLines(state));
    }

    @Test
    void cappedTraceNeverPrintsOrAdvances() throws ReflectiveOperationException {
        PeriodicLog.setEnabledOverride(Boolean.TRUE);
        ImmediateFogState state = fresh();
        armTrace(state);
        setPeriodicLines(state, 24);
        state.tracePeriodically(9L);
        assertFalse(output().contains("FACET_FOG_STATE"),
                "the 24-line cap is terminal; a capped trace must not print: " + output());
        assertEquals(24, periodicLines(state), "a capped trace must not advance the counter");
    }

    @Test
    void nonPositiveFrameNeverAdvances() throws ReflectiveOperationException {
        PeriodicLog.setEnabledOverride(Boolean.TRUE);
        ImmediateFogState state = fresh();
        armTrace(state);
        state.tracePeriodically(0L);
        assertFalse(output().contains("FACET_FOG_STATE"),
                "no presented frame yet, no periodic trace: " + output());
        assertEquals(0, periodicLines(state));
    }

    @Test
    void boundedStateLineStaysUngated() {
        PeriodicLog.setEnabledOverride(Boolean.FALSE);
        ImmediateFogState state = fresh();
        state.log("test", 3L);
        assertTrue(output().contains("FACET_IMMEDIATE_FOG frame=3"),
                "the bounded first lines stay as they are; only periodic repeats are gated: " + output());
    }

    @Test
    void tracePeriodicallyPrintSitsBehindThePeriodicLogGate() throws IOException {
        String source = Files.readString(findRepoFile(FOG_STATE)).replace("\r\n", "\n");
        int method = source.indexOf("void tracePeriodically(long frameId)");
        assertTrue(method > 0, "tracePeriodically must exist");
        String body = source.substring(method);
        int gate = body.indexOf("PeriodicLog.enabled()");
        int print = body.indexOf("\"[Facet] FACET_FOG_STATE frame=\"");
        assertTrue(gate >= 0, "the periodic trace must consult the PeriodicLog gate");
        assertTrue(print > gate, "the FACET_FOG_STATE print must sit behind the PeriodicLog gate");
        int capGuard = body.indexOf("this.periodicLines >= 24");
        int clock = body.indexOf("System.nanoTime()");
        assertTrue(capGuard >= 0, "the 24-line cap must early-out");
        assertTrue(clock > capGuard,
                "the cadence clock read must sit behind the cap early-out, so a capped trace "
                        + "pays no per-frame nanoTime for the rest of the session");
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
