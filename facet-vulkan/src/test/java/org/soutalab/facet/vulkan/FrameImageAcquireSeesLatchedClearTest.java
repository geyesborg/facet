package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The acquire decision and the clear it protects (#1822). {@code applyGameClears} records the main clear latched in
 * the GLSM clear table (or, on the replay worker, the installed override) in the frame image's attachment layout, but
 * {@code frameImageAcquireNeeded()} only asked the stub - which a latch at a framebuffer change leaves empty. A window
 * could then skip the acquire, reuse the coalesced pass, and still carry the latched clear. The acquire decision has
 * to see every clear {@code mainClearWaiting()} sees, without dropping the stub's whole pending mask it already kept.
 */
class FrameImageAcquireSeesLatchedClearTest {

    private static final int COLOUR = 0x4000;
    private static final long MAIN = 7L;
    private static final long OTHER = 11L;

    private final FramebufferClearState clears = FramebufferClearState.current();

    @BeforeEach
    @AfterEach
    void nothingPending() {
        this.clears.consumePending();
    }

    @Test
    void nothingWaitingSkipsTheAcquire() throws ReflectiveOperationException {
        GllessFrameTarget target = attached(new GlsmFrameState());
        assertFalse(target.frameImageAcquireNeeded());
        assertWaitingClearKeepsTheAcquire(target);
    }

    @Test
    void theStubsClearKeepsTheAcquireWhoeverOwnsIt() throws ReflectiveOperationException {
        GllessFrameTarget target = attached(new GlsmFrameState());

        this.clears.issue(COLOUR, 15, true);
        assertTrue(target.frameImageAcquireNeeded(), "a main clear in the stub");
        assertWaitingClearKeepsTheAcquire(target);
        this.clears.consumePending();

        this.clears.issue(COLOUR, 3, false);
        assertTrue(target.frameImageAcquireNeeded(),
                "another framebuffer's clear in the stub still keeps the acquire, as before");
        assertWaitingClearKeepsTheAcquire(target);
    }

    @Test
    void aMainClearLatchedInTheTableKeepsTheAcquire() throws ReflectiveOperationException {
        GlsmFrameState frameState = new GlsmFrameState();
        GllessFrameTarget target = attached(frameState);

        frameState.clearState().latch(MAIN, COLOUR, 0F, 0F, 0F, 1F, 1.0D, 15, 0xF);
        assertFalse(this.clears.hasPending(), "the latch leaves the stub empty");
        assertTrue(target.frameImageAcquireNeeded(), "the latched main clear is recorded in the attachment layout");
        assertWaitingClearKeepsTheAcquire(target);
    }

    @Test
    void anotherIdentitysLatchDoesNotKeepTheAcquire() throws ReflectiveOperationException {
        GlsmFrameState frameState = new GlsmFrameState();
        GllessFrameTarget target = attached(frameState);

        frameState.clearState().latch(OTHER, COLOUR, 0F, 0F, 0F, 1F, 1.0D, 3, 0xF);
        assertFalse(target.frameImageAcquireNeeded(), "a clear latched for another framebuffer is not this image's");
        assertWaitingClearKeepsTheAcquire(target);
    }

    @Test
    void theReplayOverrideKeepsTheAcquireOnTheThreadThatInstalledIt() throws Exception {
        GlsmFrameState frameState = new GlsmFrameState();
        GllessFrameTarget target = attached(frameState);

        // The production snapshot path: the latch is taken off the table on the game thread and handed to replay.
        frameState.clearState().latch(MAIN, COLOUR, 0F, 0F, 0F, 1F, 1.0D, 15, 0xF);
        GlsmFrameState.PendingClear snapshot = target.consumeGlsmClearOnMainThread();
        assertNotNull(snapshot);
        assertFalse(target.frameImageAcquireNeeded(), "the table and the stub are both empty now");

        target.installReplayGlsmClear(snapshot);
        try {
            assertTrue(target.frameImageAcquireNeeded(), "the replayed clear is recorded in the attachment layout");
            assertWaitingClearKeepsTheAcquire(target);

            // Another thread reads the table, not this thread's override.
            AtomicBoolean elsewhere = new AtomicBoolean(true);
            Thread reader = new Thread(() -> elsewhere.set(target.frameImageAcquireNeeded()));
            reader.start();
            reader.join();
            assertFalse(elsewhere.get(), "the override belongs to the thread that installed it");
        } finally {
            target.clearReplayGlsmClear();
        }
        assertFalse(target.frameImageAcquireNeeded(), "nothing waits once the replay is over");
    }

    private static GllessFrameTarget attached(GlsmFrameState frameState) throws ReflectiveOperationException {
        GllessFrameTarget target = TestInstances.allocate(GllessFrameTarget.class);
        target.facet$attachGlsmFrameState(frameState, () -> MAIN);
        return target;
    }

    /** A main clear that is waiting is applied in the attachment layout, so it must never let the acquire go. */
    private static void assertWaitingClearKeepsTheAcquire(GllessFrameTarget target) {
        assertTrue(!target.mainClearWaiting() || target.frameImageAcquireNeeded(),
                "mainClearWaiting() implies frameImageAcquireNeeded()");
    }
}
