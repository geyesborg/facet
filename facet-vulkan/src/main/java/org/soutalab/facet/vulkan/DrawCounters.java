package org.soutalab.facet.vulkan;

/**
 * Counts the draws actually recorded, which is the number the batching work is judged by.
 *
 * <p>Batch counts and group counts were both being read as "draws", and neither is: a group is what the renderer keeps,
 * a draw is what the command buffer receives. Reducing 1:1 translation means fewer commands, so the command is what is
 * counted here - one increment where {@code vkCmdDrawIndexed} or {@code vkCmdDrawIndirect} is actually issued, and one
 * line per 200 frames so a leg reports it without any new switch.
 */
public final class DrawCounters {

    // Plain longs: every writer and every reader of these counters runs on the render thread (note* from the
    // recording path, report from the same thread's frame boundary), so the atomics only added a locked instruction to
    // counters that are incremented once per group, pipeline bind and descriptor bind.
    private static long INDEXED;
    private static long INDIRECT;
    private static long NON_INDEXED;
    private static long UPLOADS;
    private static long UPLOAD_BYTES;
    private static long lastReportedUploads;
    private static long lastReportedUploadBytes;

    // #1494 K9b: per-seat recorded-draw census. The K9 snapshot source (totalDraws)
    // only ever saw VulkanDynamicMesh's indexed note, so the borrow pass's real
    // content (Lane 1 indirect, Lane 2 immediate, pack executor) read as zero.
    // These three counters are noted at the actual vkCmdDraw* issuance seats of
    // each path, and their sum is the K9b snapshot source.
    private static long LANE1_DRAWS;
    private static long LANE2_DRAWS;
    private static long PACK_DRAWS;

    private static long lastReportedIndexed;
    private static long lastReportedFrame = -1L;

    /** Per-frame work counters for the KPI: what the flush records and how often state is rebound. */
    private static long IMMEDIATE_GROUPS;
    private static long PIPELINE_BINDS;
    private static long DESCRIPTOR_BINDS;

    /** One group of the immediate window's draw list was recorded. */
    public static void noteImmediateGroup() {
        IMMEDIATE_GROUPS++;
    }

    /** One graphics pipeline was bound while recording. */
    public static void notePipelineBind() {
        PIPELINE_BINDS++;
    }

    /** One descriptor set was bound while recording. */
    public static void noteDescriptorBind() {
        DESCRIPTOR_BINDS++;
    }

    public static long immediateGroups() {
        return IMMEDIATE_GROUPS;
    }

    public static long pipelineBinds() {
        return PIPELINE_BINDS;
    }

    public static long descriptorBinds() {
        return DESCRIPTOR_BINDS;
    }

    private DrawCounters() {
    }

    /** {@return every draw recorded so far, all forms summed (the #1494 K9 snapshot source)}. */
    public static long totalDraws() {
        return INDEXED + INDIRECT + NON_INDEXED;
    }

    /** One {@code vkCmdDrawIndexed} was recorded. */
    public static void noteIndexed() {
        INDEXED++;
    }

    /** One {@code vkCmdDrawIndirect} / {@code vkCmdDrawIndexedIndirect} was recorded. */
    public static void noteIndirect() {
        INDIRECT++;
    }

    /** One terrain mesh upload (vertex or index range written into its arena). */
    public static void noteUpload(long bytes) {
        UPLOADS++;
        UPLOAD_BYTES += bytes;
    }

    /** One Lane 1 terrain draw command (indirect, indirect-count, or the direct fallback) was issued. */
    public static void noteLane1Draw() {
        LANE1_DRAWS++;
    }

    /** One Lane 2 immediate draw command was issued. */
    public static void noteLane2Draw() {
        LANE2_DRAWS++;
    }

    /** One pack executor draw command was issued. */
    public static void notePackDraw() {
        PACK_DRAWS++;
    }

    /** {@return the K9b recorded-draw total: Lane 1 + Lane 2 + pack issuance seats summed}. */
    public static long recordedDraws() {
        return LANE1_DRAWS + LANE2_DRAWS + PACK_DRAWS;
    }

    public static long lane1Draws() {
        return LANE1_DRAWS;
    }

    public static long lane2Draws() {
        return LANE2_DRAWS;
    }

    public static long packDraws() {
        return PACK_DRAWS;
    }

    /** One non-indexed {@code vkCmdDraw} was recorded. */
    public static void noteNonIndexed() {
        NON_INDEXED++;
    }

    /**
     * Prints the draw rate when due.
     *
     * @param frameId the frame the count belongs to
     */
    public static void reportIfDue(long frameId) {
        if (!PeriodicLog.enabled() || frameId <= 0L || frameId % 200L != 0L || frameId == lastReportedFrame) {
            return;
        }
        long indexed = INDEXED;
        long frames = lastReportedFrame <= 0L ? frameId : frameId - lastReportedFrame;
        long delta = indexed - lastReportedIndexed;
        lastReportedIndexed = indexed;
        lastReportedFrame = frameId;
        long uploads = UPLOADS;
        long uploadBytes = UPLOAD_BYTES;
        long uploadDelta = uploads - lastReportedUploads;
        long bytesDelta = uploadBytes - lastReportedUploadBytes;
        lastReportedUploads = uploads;
        lastReportedUploadBytes = uploadBytes;
        System.out.println("[Facet] FACET_DRAWS frame=" + frameId
                + " indexed=" + indexed + " indirect=" + INDIRECT + " nonIndexed=" + NON_INDEXED
                + " perFrame=" + (frames > 0 ? (delta / frames) : 0)
                + " uploadsPerFrame=" + (frames > 0 ? (uploadDelta / frames) : 0)
                + " uploadKBPerFrame=" + (frames > 0 ? (bytesDelta / frames / 1024L) : 0));
    }
}
