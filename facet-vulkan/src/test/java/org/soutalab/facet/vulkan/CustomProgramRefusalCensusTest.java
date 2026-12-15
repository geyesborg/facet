package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The custom-program refusal census ({@link Lane2ImmediateRecorder#facet$recordCustomProgramRefusal}),
 * executed on a device-free recorder. The seat runs once per batch offered under a mod's bound
 * program; its key for a repeated (program, format) pair is now built once and reused, and the
 * per-program count is one {@code addTo} instead of get + put. These tests pin that the census the
 * diagnostics print is the same as the concatenating form produced: the same keys, in first-refusal
 * order, with the same counts.
 */
class CustomProgramRefusalCensusTest {

    @Test
    void theCensusCountsEachPairAndEachProgramInFirstRefusalOrder() {
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(null, null, null);

        recorder.facet$recordCustomProgramRefusal(7, 2, 0);
        recorder.facet$recordCustomProgramRefusal(7, 2, 0);
        recorder.facet$recordCustomProgramRefusal(12, 6, 0);
        recorder.facet$recordCustomProgramRefusal(7, 4, 0);
        recorder.facet$recordCustomProgramRefusal(7, 2, 0);
        recorder.facet$recordCustomProgramRefusal(12, 6, 0);

        assertEquals("{7/fmt2=3, 12/fmt6=2, 7/fmt4=1}", recorder.shaderProgramRefusedIds.toString(),
                "the pair census keeps the concatenated key text, first-refusal order and counts");
        assertEquals("{7=4, 12=2}", recorder.programRefusalsText(),
                "the per-program census counts every refusal and keeps first-refusal order");
        assertEquals(6L, recorder.immediateStatistics.shaderProgramRefusals(),
                "every call is still one counted refusal");
        assertEquals("no shader program could be prepared for this batch", recorder.immediateLastRefusal);
        assertTrue(recorder.lastRefusalCustomProgram, "the refusal stays typed as a custom-program one");
    }

    @Test
    void aRepeatedPairReusesItsKeyAndADifferentPairGetsItsOwn() {
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(null, null, null);

        String first = recorder.facet$programRefusalKey(7, 2);
        String again = recorder.facet$programRefusalKey(7, 2);
        String otherFormat = recorder.facet$programRefusalKey(7, 3);
        String otherProgram = recorder.facet$programRefusalKey(8, 2);

        assertEquals("7/fmt2", first);
        assertSame(first, again, "a repeated pair answers the key built on its first refusal, without a new String");
        assertEquals("7/fmt3", otherFormat);
        assertEquals("8/fmt2", otherProgram);
        assertNotSame(first, otherFormat);
    }

    @Test
    void theKeyMatchesTheConcatenationForEdgeValues() {
        Lane2ImmediateRecorder recorder = new Lane2ImmediateRecorder(null, null, null);
        int[][] pairs = {
                {Integer.MAX_VALUE, 0}, {Integer.MIN_VALUE, 0}, {-1, -1}, {0, -1}, {-1, 0}, {1, Integer.MIN_VALUE},
        };
        for (int[] pair : pairs) {
            assertEquals(pair[0] + "/fmt" + pair[1], recorder.facet$programRefusalKey(pair[0], pair[1]),
                    "the packed pair must not alias: program " + pair[0] + ", format " + pair[1]);
        }
        // The six pairs above are distinct, so none may have answered another's key.
        assertEquals(pairs.length, recorder.shaderProgramRefusedKeys.size());
    }
}
