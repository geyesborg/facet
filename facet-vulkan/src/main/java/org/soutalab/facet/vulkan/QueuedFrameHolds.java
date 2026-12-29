package org.soutalab.facet.vulkan;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

/**
 * Which frames are queued for the full-frame worker but not recorded yet, and what has to wait for them.
 * <p>
 * Every other lifetime rule counts submissions. A queued frame has none yet, so "the GPU finished everything it was
 * given" is true while that frame can still name a texture the game has just deleted. A retirement made meanwhile
 * therefore enters the ordinary rules only after the last frame that can name the resource was submitted or dropped
 * ({@link RecordedFrameHolds}). Nothing here waits, and without a queued frame everything runs at once.
 */
public final class QueuedFrameHolds {
    private static final class Held {
        final long newestFrame;
        final Runnable action;

        Held(long newestFrame, Runnable action) {
            this.newestFrame = newestFrame;
            this.action = action;
        }
    }

    /** Frames opened and not closed, oldest first. A texture patch packet may close before an older frame does. */
    private static final ArrayDeque<Long> OPEN = new ArrayDeque<>();
    private static final ArrayDeque<Held> HELD = new ArrayDeque<>();
    private static long newest;
    private static volatile boolean anyOpen;

    private QueuedFrameHolds() {
    }

    /** Opens a frame. Every open needs one {@link #close}, whether the frame is submitted, fails or is dropped. */
    static synchronized long open() {
        long frame = ++newest;
        OPEN.addLast(frame);
        anyOpen = true;
        return frame;
    }

    /** Ends a frame and runs what waited only for it. The actions run without this class's lock. */
    static void close(long frame) {
        List<Runnable> ready = null;
        synchronized (QueuedFrameHolds.class) {
            if (!OPEN.remove(frame)) {
                return;
            }
            anyOpen = !OPEN.isEmpty();
            long oldestOpen = anyOpen ? OPEN.peekFirst() : Long.MAX_VALUE;
            while (!HELD.isEmpty() && HELD.peekFirst().newestFrame < oldestOpen) {
                if (ready == null) {
                    ready = new ArrayList<>();
                }
                ready.add(HELD.pollFirst().action);
            }
        }
        if (ready == null) {
            return;
        }
        for (Runnable action : ready) {
            try {
                action.run();
            } catch (RuntimeException | LinkageError failure) {
                // A leaked resource is better than losing the frame worker. The line is admitted
                // under its own bounded tag: a retirement that fails for every frame would
                // otherwise write a copy of itself into the log for each one.
                if (FacetLogLimiter.admitTag("FACET_HELD_RETIREMENT_FAILED")) {
                    System.err.println("[Facet] FACET_HELD_RETIREMENT_FAILED: a retirement held for a queued frame failed: "
                            + failure);
                }
            }
        }
    }

    /** {@return whether a queued frame could still name a resource}. */
    public static boolean anyOpen() {
        return anyOpen;
    }

    /**
     * Runs {@code action} once every frame open now is submitted; at once when there is none. Always asks under the
     * lock: {@link #anyOpen} may still answer no while another thread is opening a frame.
     */
    public static void afterQueuedFrames(Runnable action) {
        synchronized (QueuedFrameHolds.class) {
            if (!OPEN.isEmpty()) {
                HELD.addLast(new Held(newest, action));
                return;
            }
        }
        action.run();
    }

    /** {@return the newest open frame, or 0 when none is open}. For {@link #recorded}. */
    public static synchronized long newestOpen() {
        return OPEN.isEmpty() ? 0L : OPEN.peekLast();
    }

    /** {@return whether every frame up to {@code frame} is submitted or dropped}. */
    public static synchronized boolean recorded(long frame) {
        return OPEN.isEmpty() || OPEN.peekFirst() > frame;
    }
}
