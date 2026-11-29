package org.soutalab.celtium.glcompat.backend;

import org.soutalab.celtium.core.DebugProps;

/**
 * Bounded diagnostic log for the glprobe residual seats (R-117, seat A): a display-list
 * scene's draw dies at the assembler's attribute gate because the buffer the compiled
 * list's VAO references has no shadow in the resource store, and the static reading
 * cannot split the two remaining branches - (alpha) the compile-time data calls never
 * reached the store in the recording context they were issued in, or (beta) the id the
 * builder allocated under and the id the playback VAO references live in different
 * namespaces. The split needs exactly two observations, and this log is those two:
 * one line per VBO allocate a list compile performs (a list containing line draws
 * allocates two VBOs, one for its quads and one for its lines; each line carries the
 * buffer id {@code glGenBuffers} returned, the allocate branch the VBO was
 * constructed for, and the store's record / shadow state for that id read immediately
 * after the allocate), and one line per vertex array's first playback (its
 * attribute -&gt; buffer map with each buffer's record / shadow state, read before
 * the readiness gate syncs anything).
 *
 * <p>Armed by {@code -Dceltium.debug.glprobeDiscriminator=true} and bounded on both
 * sides (at most {@link #MAX_COMPILE_LINES} compile lines and {@link
 * #MAX_PLAYBACK_VAOS} distinct vertex arrays per process), so a leg can leave it on
 * for a whole run. The lines pass through {@code CeltiumLogLimiter}'s per-tag bound
 * (16 by default), so an armed leg must also raise
 * {@code -Dceltium.debug.logLinesPerTag} for the full budget to reach the log. This
 * is a diagnostic log, not a permanent census: once the branch is split and the fix
 * slice lands, the log's reason to exist is gone.
 */
public final class GlProbeDiscriminatorLog {

    static final int MAX_COMPILE_LINES = 32;
    static final int MAX_PLAYBACK_VAOS = 32;

    private static volatile boolean enabled = DebugProps.bool("celtium.debug.glprobeDiscriminator");
    private static int compileLines;
    private static final java.util.Set<Integer> PLAYBACK_SEEN = new java.util.HashSet<>();

    private GlProbeDiscriminatorLog() {}

    public static boolean enabled() {
        return enabled;
    }

    /**
     * One list compile: {@code buffer} is the id the builder's VBO was allocated under,
     * {@code storageBranch} is the allocate branch that VBO was constructed for (its
     * storage form is chosen by {@code GLCaps.bufferStorageSupported()} at creation),
     * and {@code recordPresent} / {@code shadowCapacity} are the store's state for the
     * id read immediately after the allocate returned (-1 capacity = no shadow).
     */
    public static synchronized void noteListCompile(int buffer, boolean storageBranch,
                                                    boolean recordPresent, int shadowCapacity) {
        if (!enabled || compileLines >= MAX_COMPILE_LINES) {
            return;
        }
        compileLines++;
        System.out.println("[Celtium] CELTIUM_GLPROBE_LIST_COMPILE buf=" + buffer
                + " branch=" + (storageBranch ? "storage" : "upload")
                + " record=" + (recordPresent ? "present" : "absent")
                + " shadowCap=" + shadowCapacity);
    }

    /**
     * {@return whether this vertex array's first playback should be logged}: true once
     * per distinct array while armed, until the playback bound is reached.
     */
    public static synchronized boolean firstPlayback(int vertexArray) {
        if (!enabled || PLAYBACK_SEEN.size() >= MAX_PLAYBACK_VAOS) {
            return false;
        }
        return PLAYBACK_SEEN.add(vertexArray);
    }

    /** Prints one first-playback line whose payload the caller assembled. */
    public static synchronized void playbackLine(String payload) {
        if (!enabled) {
            return;
        }
        System.out.println("[Celtium] CELTIUM_GLPROBE_LIST_PLAYBACK " + payload);
    }

    // -- test seams (the flag is a process property; tests drive the state directly) --

    static synchronized void setEnabledForTest(boolean value) {
        enabled = value;
    }

    static synchronized void resetForTest() {
        compileLines = 0;
        PLAYBACK_SEEN.clear();
    }

    static synchronized int compileLinesForTest() {
        return compileLines;
    }

    static synchronized int playbackSeenForTest() {
        return PLAYBACK_SEEN.size();
    }
}
