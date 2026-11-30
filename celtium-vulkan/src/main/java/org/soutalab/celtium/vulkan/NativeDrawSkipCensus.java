package org.soutalab.celtium.vulkan;

/**
 * Native {@code VertexBuffer} draws the Vulkan backend refused, counted at the entry that decided
 * their fate (drawpath audit DP-02/DP-03): {@code CeltiumNativeDraw.vertexBuffer}.
 * <p>
 * The populations are kept apart because they mean different things:
 * <ul>
 * <li>{@link #noteStalledSkip()} - the stall latch is up (issue #425): the device is gone or stopped and the
 * renderer is rebuilt by the reload path. This population is <em>not</em> {@code stalledGeometryDrops}:
 * that counter sits in {@code SubmissionStatistics} and counts batches that were accepted into the
 * immediate groups and dropped at flush time. A native draw refused at submission never enters a group,
 * so before this census it was counted nowhere.</li>
 * <li>{@link #noteRefusedSkip()} - a live, unstalled backend refused the retained geometry. Before DP-02
 * this case threw out of the draw entry into whichever renderer called it, with no catch around it - the
 * same propagation shape that killed the client in the stall case's history. It now degrades to the
 * skipped draw the stall case already promised, and this counter is its record.</li>
 * <li>{@link #noteExcursion()} - not a skip: the shutter refused the geometry because a guest program
 * is bound, a frame recording was open, and the draw left through DP-02's exit instead - the caller
 * lets the vanilla body run and the Lane 3 converter draws the retained geometry with that program.
 * Counted here, beside the skips it was previously indistinguishable from, so a leg can tell
 * "refused and dropped" from "refused and drawn by the excursion". A shutter refusal with no frame
 * open stays a refused skip: opening a recording for it is the frame owner's design question, not
 * this entry's. Since ruling #19233 both populations are the program owner's own buffers only -
 * the shutter does not refuse the game's own or unclassified buffers at all.</li>
 * </ul>
 * Always on; read through {@link #summary()} in the verification summary beside
 * {@code stalledGeometryDrops}.
 */
public final class NativeDrawSkipCensus {
    private static long stalledSkips;
    private static long refusedSkips;
    private static long excursions;

    private NativeDrawSkipCensus() {
    }

    /** One native draw skipped because the stall latch is up. */
    public static void noteStalledSkip() {
        stalledSkips++;
    }

    /** One native draw skipped because a live backend refused the retained geometry. */
    public static void noteRefusedSkip() {
        refusedSkips++;
    }

    /** One native draw the shutter refused but the Lane 3 excursion took (DP-02's exit). */
    public static void noteExcursion() {
        excursions++;
    }

    public static long stalledSkips() {
        return stalledSkips;
    }

    public static long refusedSkips() {
        return refusedSkips;
    }

    public static long excursions() {
        return excursions;
    }

    /** {@return the one-line reading for the verification summary}. */
    public static String summary() {
        return "stalled=" + stalledSkips + " refused=" + refusedSkips + " excursions=" + excursions;
    }
}
