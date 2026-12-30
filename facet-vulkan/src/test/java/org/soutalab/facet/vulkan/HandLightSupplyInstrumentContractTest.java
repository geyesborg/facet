package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

/**
 * #2761 acceptance-leg instrument: the supply bridge emits one
 * FACET_HAND_LIGHT_SUPPLY line per distinct supplied tuple through
 * FacetLogLimiter, carrying the levels, the effective directive flags and
 * the pure core's contribution, so the leg's preregistered bars
 * (dynamic off / empty hands read 0, a lit hand reads &gt; 0, removing the
 * item returns to 0) are checkable from the run log alone. Executes the
 * production supply path and judges by the captured output.
 */
final class HandLightSupplyInstrumentContractTest {

    private static String captureSupplies(Runnable supplies) {
        PrintStream original = System.out;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        System.setOut(new PrintStream(buffer, true, StandardCharsets.UTF_8));
        try {
            supplies.run();
        } finally {
            System.setOut(original);
        }
        return buffer.toString(StandardCharsets.UTF_8);
    }

    private static long supplyLines(String captured) {
        return captured.lines().filter(line -> line.contains("FACET_HAND_LIGHT_SUPPLY")).count();
    }

    @Test
    void aLitMainHandSupplyReportsItsContribution() {
        String captured = captureSupplies(() -> HandLightSupply.supply(14, 0, null));

        assertTrue(captured.contains("[Facet] FACET_HAND_LIGHT_SUPPLY main=14 off=0"
                + " dynamic=true old=true contribution=14"), captured);
    }

    @Test
    void anEmptySupplyReportsZeroAndARepeatSupplyIsNotRepeated() {
        String captured = captureSupplies(() -> {
            HandLightSupply.supply(0, 0, null);
            HandLightSupply.supply(0, 0, null);
        });

        assertTrue(captured.contains("FACET_HAND_LIGHT_SUPPLY main=0 off=0"
                + " dynamic=true old=true contribution=0"), captured);
        assertEquals(1, supplyLines(captured),
                "the same tuple supplied again must not spend another bounded line");
    }

    @Test
    void theReportLineCarriesEveryFieldTheLegReads() {
        assertEquals("[Facet] FACET_HAND_LIGHT_SUPPLY main=3 off=15 dynamic=true old=false contribution=15",
                HandLightSupply.supplyReportLine(3, 15, true, false, 15));
        assertEquals("[Facet] FACET_HAND_LIGHT_SUPPLY main=15 off=15 dynamic=false old=false contribution=0",
                HandLightSupply.supplyReportLine(15, 15, false, false, 0));
    }
}
