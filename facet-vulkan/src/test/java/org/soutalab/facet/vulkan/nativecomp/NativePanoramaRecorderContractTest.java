package org.soutalab.facet.vulkan.nativecomp;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.nativecomp.NativePanoramaPlan;
import org.soutalab.facet.vulkan.nativecomp.NativePanoramaRecorder.RecordResult;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1609 step-2 panorama recorder. These tests execute the
 * production recorder against a recording fake sink (no device, no source
 * grepping) and judge by the recorded event sequence: the plan's ordering and
 * single-submit invariants must hold at execution time, and a failing step
 * must never produce a submission.
 */
class NativePanoramaRecorderContractTest {

    private static final class FakeSink implements PanoramaCommandSink {
        final List<String> events = new ArrayList<>();
        int submits;
        int failAtBlur = -1;

        @Override public void beginFrame() { events.add("begin"); }
        @Override public void renderFaces() { events.add("faces"); }
        @Override public void copyBlurInput(int iteration) { events.add("copy" + iteration); }
        @Override public void drawBlur(int iteration) {
            if (iteration == failAtBlur) {
                throw new IllegalStateException("simulated record failure");
            }
            events.add("blur" + iteration);
        }
        @Override public void composite() { events.add("composite"); }
        @Override public void submitFrame() { submits++; events.add("submit"); }
    }

    @Test
    void canonicalPlanExecutesInOrderWithExactlyOneSubmit() {
        FakeSink sink = new FakeSink();
        RecordResult result = new NativePanoramaRecorder().execute(NativePanoramaPlan.canonical(), sink);

        List<String> expected = new ArrayList<>();
        expected.add("begin");
        expected.add("faces");
        for (int i = 0; i < NativePanoramaPlan.BLUR_ITERATIONS; i++) {
            expected.add("copy" + i);
            expected.add("blur" + i);
        }
        expected.add("composite");
        expected.add("submit");
        assertEquals(expected, sink.events);
        assertEquals(1, sink.submits);
        assertEquals(1, result.submits());
        assertEquals(2 + 2 * NativePanoramaPlan.BLUR_ITERATIONS, result.stepsExecuted());
    }

    @Test
    void compositeIsLastRecordedStepBeforeTheSingleSubmit() {
        FakeSink sink = new FakeSink();
        new NativePanoramaRecorder().execute(NativePanoramaPlan.canonical(), sink);
        int n = sink.events.size();
        assertEquals("composite", sink.events.get(n - 2));
        assertEquals("submit", sink.events.get(n - 1));
    }

    @Test
    void failingStepSubmitsNothing() {
        FakeSink sink = new FakeSink();
        sink.failAtBlur = 3;
        assertThrows(IllegalStateException.class,
                () -> new NativePanoramaRecorder().execute(NativePanoramaPlan.canonical(), sink));
        assertEquals(0, sink.submits);
        assertTrue(sink.events.stream().noneMatch("submit"::equals));
    }

    @Test
    void nullArgumentsAreRefused() {
        FakeSink sink = new FakeSink();
        NativePanoramaRecorder recorder = new NativePanoramaRecorder();
        assertThrows(NullPointerException.class, () -> recorder.execute(null, sink));
        assertThrows(NullPointerException.class,
                () -> recorder.execute(NativePanoramaPlan.canonical(), null));
        assertEquals(0, sink.submits);
    }
}
