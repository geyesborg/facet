package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The fixture-end final split (q-facet-v040-1071): a short leg never reaches the 200-frame
 * periodic cadence, so {@link FramePassTimings#printFinalSummary()} must print the split
 * whenever frames were measured, however few.
 */
class FramePassTimingsFinalSummaryTest {

    @Test
    void finalSummaryPrintsBelowThe200FrameFloor() throws Exception {
        String previousSplit = System.getProperty("facet.vulkan.passSplit");
        String previousMaster = System.getProperty("facet.validation");
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            setInt("written", 0);
            setLong("lastReportedFrames", 0L);
            System.setProperty("facet.vulkan.passSplit", "true");
            System.setProperty("facet.validation", "true");
            for (int i = 0; i < 10; i++) {
                FramePassTimings.beginFrame();
                FramePassTimings.endFrame();
            }
            System.setOut(new PrintStream(captured));
            FramePassTimings.printFinalSummary();
            String out = captured.toString();
            assertTrue(out.contains("FACET_FRAME_PASS_SPLIT "),
                    "a 10-frame run must still print the final split, got: " + out);
            assertTrue(out.contains("FACET_FRAME_PASS_SPLIT_INSIDE "),
                    "the final split must include the inside line, got: " + out);
            assertTrue(out.contains("frames=10"),
                    "the final split must cover the measured frames, got: " + out);
            assertTrue(out.contains(" insideMean["),
                    "the inside line must carry the additive insideMean block, got: " + out);
            assertTrue(out.contains("flush="),
                    "insideMean must name the flush bracket, got: " + out);
            assertTrue(out.contains("setupTerrain="),
                    "insideMean must name the setupTerrain bracket, got: " + out);
        } finally {
            System.setOut(previousOut);
            restore("facet.vulkan.passSplit", previousSplit);
            restore("facet.validation", previousMaster);
            FramePassTimings.beginFrame();
            FramePassTimings.endFrame();
        }
    }

    @Test
    void finalSummaryPrintsNothingWhenNothingWasMeasured() throws Exception {
        PrintStream previousOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        try {
            setInt("written", 0);
            setLong("lastReportedFrames", 0L);
            System.setOut(new PrintStream(captured));
            FramePassTimings.printFinalSummary();
            assertTrue(captured.toString().isEmpty(),
                    "no frames measured must mean no final split, got: " + captured);
        } finally {
            System.setOut(previousOut);
        }
    }

    private static void setInt(String name, int value) throws Exception {
        Field field = FramePassTimings.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setInt(null, value);
    }

    private static void setLong(String name, long value) throws Exception {
        Field field = FramePassTimings.class.getDeclaredField(name);
        field.setAccessible(true);
        field.setLong(null, value);
    }

    private static void restore(String name, String previous) {
        if (previous == null) System.clearProperty(name);
        else System.setProperty(name, previous);
    }
}
