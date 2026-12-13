package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Contract test for the C-03 ordering seat: a main-target direct-GL draw
 * records synchronously at issue time, while Lane 2 immediate groups offered
 * earlier in program order are only queued until a serve boundary. Without
 * this seat the queued groups are served at the frame boundary, AFTER the
 * direct-GL draw, and paint over it - in the C-03 scene a screen's queued
 * background gradient and markers covered every raw-GL shape the same
 * drawScreen had drawn, even though the draws were issued, targeted the
 * published main target and matched the presented image's draw stream.
 * <p>
 * Execution form: the seat's dispatch is driven directly on an unconstructed
 * sink - an installed serve runs once per call (the seat is per-draw, not
 * one-shot), a replaced serve supersedes the previous one, and with no serve
 * installed the seat is inert. The full submitDraw path to the seat needs a
 * live device (program and geometry resolution, pipeline creation), and the
 * two structural halves of the contract - CopyReadSide installs the funnel's
 * {@code flushPendingBeforeGlDraw} on the sink at its birth, and submitDraw's
 * main-target branch calls this seat before {@code ensureMainRendering},
 * past the capture-hold split so held draws keep the capture contract - are
 * documented here per AGENTS.md, the same split DirectGlFrameOpenContractTest
 * uses for the frame opener's funnel seat.
 */
class DirectGlPendingFlushOrderContractTest {

    @Test
    void installedServeRunsOncePerSeatCall() throws Exception {
        VulkanDirectGlSink sink = TestInstances.allocate(VulkanDirectGlSink.class);
        AtomicInteger serves = new AtomicInteger();
        sink.setPendingImmediateFlush(serves::incrementAndGet);

        sink.flushPendingImmediateBeforeMainDraw();
        assertEquals(1, serves.get(),
                "a main-target draw must serve the groups queued before it");
        sink.flushPendingImmediateBeforeMainDraw();
        assertEquals(2, serves.get(),
                "the seat is per-draw: every main-target draw serves, not just the first");
    }

    @Test
    void withoutAnInstalledServeTheSeatIsInert() throws Exception {
        VulkanDirectGlSink sink = TestInstances.allocate(VulkanDirectGlSink.class);
        assertDoesNotThrow(sink::flushPendingImmediateBeforeMainDraw,
                "a sink with no funnel installed (tests, early boot) must not fail a draw");
    }

    @Test
    void installingAServeReplacesThePreviousOne() throws Exception {
        VulkanDirectGlSink sink = TestInstances.allocate(VulkanDirectGlSink.class);
        AtomicInteger first = new AtomicInteger();
        AtomicInteger second = new AtomicInteger();
        sink.setPendingImmediateFlush(first::incrementAndGet);
        sink.setPendingImmediateFlush(second::incrementAndGet);

        sink.flushPendingImmediateBeforeMainDraw();
        assertEquals(0, first.get(), "a replaced serve must not run");
        assertEquals(1, second.get(), "the newest installed serve is the one that runs");
    }
}
