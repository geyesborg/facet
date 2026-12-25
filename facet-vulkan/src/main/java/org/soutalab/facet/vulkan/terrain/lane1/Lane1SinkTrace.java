package org.soutalab.facet.vulkan.terrain.lane1;

import java.util.List;
import java.util.function.Consumer;
import org.soutalab.facet.core.DebugProps;

/**
 * Layer-split sink trace for the Lane 1 terrain record path (GLPROBE-LANE1-LOSS-DIAG-2026-11-30):
 * counts, per frame and per layer (SOLID / CUTOUT / TRANSLUCENT), how many terrain commands
 * each seat of the record path sees, so one leg can localise where a layer's draws stop
 * reaching the frame target. The seats, in record order:
 *
 * <ol>
 *   <li><b>adapter entry</b> - {@code VulkanBackendAdapter.facet$lane1DrawLayer}: entries,
 *       the pack-window suppression and the Lane 2 capture hold (both counted ahead of the
 *       guard family), each guard outcome (the pre-existing guard counters are frame-global;
 *       these are their per-layer counterparts), and the record seat itself, with the frame
 *       target's colour image and the color view the pass bracket opened on.</li>
 *   <li><b>draw stage issuance</b> - {@link TerrainDrawStage}: CPU-path passes with their
 *       command and quad counts, and GPU-cull (indirect) passes.</li>
 *   <li><b>sink staging</b> - {@code Lane1TerrainFrontend.sinkDraw}: runs and commands staged
 *       into the host indirect buffer with their {@code vkCmdDrawIndexedIndirect} issuances, and the
 *       direct-draw fallback's runs, commands and {@code vkCmdDrawIndexed} issuances; plus
 *       {@code drawPass}'s {@code vkCmdDrawIndexedIndirectCount} issuances on the GPU-cull path.</li>
 * </ol>
 *
 * Arming: {@code -Dfacet.debug.lane1SinkTrace=1} (default OFF). When disarmed every note
 * returns on the static-final flag before touching any state, and {@link #summary()} is the
 * empty string, so the production path and its diagnostics text are byte-identical to the
 * uninstrumented tree. When armed, one {@code FACET_LANE1_SINK} line per active layer is
 * printed as the frame advances (flushed by the first note of the next frame), and the
 * cumulative totals ride the adapter's Lane 1 diagnostics summary.
 * <p>
 * Frame attribution: every note carries the noting seat's frame id (the coordinator's for
 * the adapter, the frontend's / world's for the stage and sink seats - the same number in
 * the shell flow, where the adapter prepares the frontend and the world from it). A note
 * whose frame id differs from the current one flushes the finished frame. A note with a
 * negative frame id (a view not yet prepared) is attributed to the current frame without
 * advancing it.
 */
public final class Lane1SinkTrace {

    /** The arming property: {@code -Dfacet.debug.lane1SinkTrace=1}. */
    public static final String PROPERTY = "facet.debug.lane1SinkTrace";

    /** Guard outcome indices for {@link #noteGuard(int, int)}, in adapter entry order. */
    public static final int GUARD_CMD = 0;
    public static final int GUARD_STALL = 1;
    public static final int GUARD_TARGET = 2;
    public static final int GUARD_PASS = 3;
    public static final int GUARD_NOT_RECORDING = 4;
    public static final int GUARD_VIEWS = 5;

    private static final List<String> GUARD_NAMES = List.of(
            "guardCmd", "guardStall", "guardTarget", "guardPass", "guardNotRecording", "guardViews");
    private static final List<String> LAYER_NAMES = List.of("SOLID", "CUTOUT", "TRANSLUCENT");
    private static final int LAYERS = 3;
    private static final int GUARDS = 6;

    private static boolean armed = parseArmed(System.getProperty(PROPERTY));

    private static final Object LOCK = new Object();

    // Per-frame counters, indexed [layer] (guards [layer][guard]).
    private static long currentFrame = -1L;
    private static final long[] entry = new long[LAYERS];
    private static final long[] packSuppressed = new long[LAYERS];
    private static final long[] captureHeld = new long[LAYERS];
    private static final long[][] guards = new long[LAYERS][GUARDS];
    private static final long[] record = new long[LAYERS];
    private static final long[] cpuPasses = new long[LAYERS];
    private static final long[] cpuCommands = new long[LAYERS];
    private static final long[] cpuQuads = new long[LAYERS];
    private static final long[] indirectPasses = new long[LAYERS];
    private static final long[] stagedRuns = new long[LAYERS];
    private static final long[] stagedCommands = new long[LAYERS];
    private static final long[] drawIndirectCalls = new long[LAYERS];
    private static final long[] directRuns = new long[LAYERS];
    private static final long[] directCommands = new long[LAYERS];
    private static final long[] drawCalls = new long[LAYERS];
    private static final long[] countDraws = new long[LAYERS];
    private static long frameTargetImage;
    private static long frameFramebuffer;

    // Cumulative counters for the terminal summary.
    private static long framesFlushed;
    private static long targetSwitches;
    private static long lastTargetImage;
    private static boolean targetSeen;
    private static final long[] totalEntry = new long[LAYERS];
    private static final long[] totalRecord = new long[LAYERS];
    private static final long[] totalCpuCommands = new long[LAYERS];
    private static final long[] totalStagedCommands = new long[LAYERS];
    private static final long[] totalDirectCommands = new long[LAYERS];
    private static final long[] totalCountDraws = new long[LAYERS];

    /** Where flushed frame lines go; a test seam, production is {@code System.out}. */
    private static Consumer<String> lineSink = System.out::println;

    private Lane1SinkTrace() {
    }

    /** Whether the instrument is armed (read once, at class initialisation). */
    public static boolean armed() {
        return armed;
    }

    /** The arming parse: {@code 1} or {@code true} (any case) arm; everything else is off. */
    public static boolean parseArmed(String raw) {
        return DebugProps.parse(raw, false);
    }

    // ------------------------------------------------------------------
    // Notes. Every note returns immediately when disarmed.
    // ------------------------------------------------------------------

    /** Adapter seat: one layer entry arrived (ahead of the pack window and capture hold). */
    public static void noteEntry(long frameId, int layer) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            advance(frameId);
            entry[layer]++;
            totalEntry[layer]++;
        }
    }

    /** Adapter seat: the layer was refused by the pack window's terrain suppression. */
    public static void notePackSuppressed(int layer) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            packSuppressed[layer]++;
        }
    }

    /** Adapter seat: the layer was diverted into the capture hold queue. */
    public static void noteCaptureHeld(int layer) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            captureHeld[layer]++;
        }
    }

    /** Adapter seat: the layer was refused by one of the entry guards. */
    public static void noteGuard(int layer, int guard) {
        if (!armed || !validLayer(layer) || guard < 0 || guard >= GUARDS) {
            return;
        }
        synchronized (LOCK) {
            guards[layer][guard]++;
        }
    }

    /**
     * Adapter seat: the layer reached the record bracket. {@code targetColorImage} is the
     * frame target's colour image and {@code colorView} is the attachment view
     * the terrain pass opened with. The same-frame pair
     * helps identify a record-target mix-up.
     */
    public static void noteRecord(int layer, long targetColorImage, long colorView) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            record[layer]++;
            totalRecord[layer]++;
            frameTargetImage = targetColorImage;
            frameFramebuffer = colorView;
            if (targetSeen && targetColorImage != lastTargetImage) {
                targetSwitches++;
            }
            targetSeen = true;
            lastTargetImage = targetColorImage;
        }
    }

    /** Draw stage seat: one CPU-path pass issued {@code commands} commands / {@code quads}. */
    public static void noteCpuPass(long frameId, int layer, int commands, long quads) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            advance(frameId);
            cpuPasses[layer]++;
            cpuCommands[layer] += commands;
            cpuQuads[layer] += quads;
            totalCpuCommands[layer] += commands;
        }
    }

    /** Draw stage seat: one GPU-cull (indirect) pass was taken for the layer. */
    public static void noteIndirectPass(long frameId, int layer) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            advance(frameId);
            indirectPasses[layer]++;
        }
    }

    /** Sink seat: one {@code sinkDraw} call's staging outcome for the layer. */
    public static void noteSink(long frameId, int layer, int stagedRunCount, int stagedCommandCount,
                                int drawIndirectCallCount, int directRunCount, int directCommandCount,
                                int drawCallCount) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            advance(frameId);
            stagedRuns[layer] += stagedRunCount;
            stagedCommands[layer] += stagedCommandCount;
            drawIndirectCalls[layer] += drawIndirectCallCount;
            directRuns[layer] += directRunCount;
            directCommands[layer] += directCommandCount;
            drawCalls[layer] += drawCallCount;
            totalStagedCommands[layer] += stagedCommandCount;
            totalDirectCommands[layer] += directCommandCount;
        }
    }

    /** Sink seat: one {@code vkCmdDrawIndexedIndirectCount} issuance (GPU-cull path). */
    public static void noteCountDraw(long frameId, int layer) {
        if (!armed || !validLayer(layer)) {
            return;
        }
        synchronized (LOCK) {
            advance(frameId);
            countDraws[layer]++;
            totalCountDraws[layer]++;
        }
    }

    // ------------------------------------------------------------------
    // Frame advance / flush / summary.
    // ------------------------------------------------------------------

    private static boolean validLayer(int layer) {
        return layer >= 0 && layer < LAYERS;
    }

    /** Caller holds LOCK. A differing non-negative frame id flushes the finished frame. */
    private static void advance(long frameId) {
        if (frameId < 0) {
            return;
        }
        if (currentFrame < 0) {
            currentFrame = frameId;
            return;
        }
        if (frameId != currentFrame) {
            flushFrame();
            resetFrame();
            currentFrame = frameId;
        }
    }

    /** Caller holds LOCK. Prints one line per layer that saw any seat this frame. */
    private static void flushFrame() {
        for (int layer = 0; layer < LAYERS; layer++) {
            if (!layerActive(layer)) {
                continue;
            }
            lineSink.accept(formatFrameLine(currentFrame, layer));
        }
        framesFlushed++;
    }

    private static boolean layerActive(int layer) {
        if (entry[layer] != 0 || packSuppressed[layer] != 0 || captureHeld[layer] != 0
                || record[layer] != 0 || cpuPasses[layer] != 0 || indirectPasses[layer] != 0
                || stagedRuns[layer] != 0 || directRuns[layer] != 0 || countDraws[layer] != 0) {
            return true;
        }
        for (int guard = 0; guard < GUARDS; guard++) {
            if (guards[layer][guard] != 0) {
                return true;
            }
        }
        return false;
    }

    /** The per-frame, per-layer line. Pure in its arguments and the frame's counters. */
    static String formatFrameLine(long frame, int layer) {
        StringBuilder line = new StringBuilder(256);
        line.append("[Facet] FACET_LANE1_SINK frame=").append(frame)
                .append(" layer=").append(LAYER_NAMES.get(layer))
                .append(" entry=").append(entry[layer])
                .append(" pack=").append(packSuppressed[layer])
                .append(" hold=").append(captureHeld[layer]);
        for (int guard = 0; guard < GUARDS; guard++) {
            line.append(' ').append(GUARD_NAMES.get(guard)).append('=').append(guards[layer][guard]);
        }
        line.append(" record=").append(record[layer])
                .append(" cpuPass=").append(cpuPasses[layer])
                .append(" cpuCmd=").append(cpuCommands[layer])
                .append(" cpuQuad=").append(cpuQuads[layer])
                .append(" indPass=").append(indirectPasses[layer])
                .append(" stagedRuns=").append(stagedRuns[layer])
                .append(" stagedCmd=").append(stagedCommands[layer])
                .append(" drawIndirect=").append(drawIndirectCalls[layer])
                .append(" directRuns=").append(directRuns[layer])
                .append(" directCmd=").append(directCommands[layer])
                .append(" draw=").append(drawCalls[layer])
                .append(" countDraw=").append(countDraws[layer])
                .append(" target=0x").append(Long.toHexString(frameTargetImage))
                .append(" fb=0x").append(Long.toHexString(frameFramebuffer));
        return line.toString();
    }

    private static void resetFrame() {
        java.util.Arrays.fill(entry, 0);
        java.util.Arrays.fill(packSuppressed, 0);
        java.util.Arrays.fill(captureHeld, 0);
        for (int layer = 0; layer < LAYERS; layer++) {
            java.util.Arrays.fill(guards[layer], 0);
        }
        java.util.Arrays.fill(record, 0);
        java.util.Arrays.fill(cpuPasses, 0);
        java.util.Arrays.fill(cpuCommands, 0);
        java.util.Arrays.fill(cpuQuads, 0);
        java.util.Arrays.fill(indirectPasses, 0);
        java.util.Arrays.fill(stagedRuns, 0);
        java.util.Arrays.fill(stagedCommands, 0);
        java.util.Arrays.fill(drawIndirectCalls, 0);
        java.util.Arrays.fill(directRuns, 0);
        java.util.Arrays.fill(directCommands, 0);
        java.util.Arrays.fill(drawCalls, 0);
        java.util.Arrays.fill(countDraws, 0);
        frameTargetImage = 0L;
        frameFramebuffer = 0L;
    }

    /**
     * The cumulative fragment for the adapter's Lane 1 diagnostics summary; the empty
     * string when disarmed, so the summary's text is unchanged in production.
     */
    public static String summary() {
        if (!armed) {
            return "";
        }
        synchronized (LOCK) {
            StringBuilder out = new StringBuilder(192);
            out.append(" sinkTraceFrames=").append(framesFlushed)
                    .append(" sinkTargetSwitches=").append(targetSwitches);
            for (int layer = 0; layer < LAYERS; layer++) {
                out.append(" sink").append(LAYER_NAMES.get(layer))
                        .append("Entry=").append(totalEntry[layer])
                        .append(" sink").append(LAYER_NAMES.get(layer))
                        .append("Record=").append(totalRecord[layer])
                        .append(" sink").append(LAYER_NAMES.get(layer))
                        .append("CpuCmd=").append(totalCpuCommands[layer])
                        .append(" sink").append(LAYER_NAMES.get(layer))
                        .append("StagedCmd=").append(totalStagedCommands[layer])
                        .append(" sink").append(LAYER_NAMES.get(layer))
                        .append("DirectCmd=").append(totalDirectCommands[layer])
                        .append(" sink").append(LAYER_NAMES.get(layer))
                        .append("CountDraw=").append(totalCountDraws[layer]);
            }
            return out.toString();
        }
    }

    // ------------------------------------------------------------------
    // Test seams (package-private).
    // ------------------------------------------------------------------

    /** Test seam only: production code never calls this (pinned by the wiring test). */
    static void setArmedForTest(boolean value) {
        armed = value;
    }

    static void setLineSinkForTest(Consumer<String> sink) {
        synchronized (LOCK) {
            lineSink = sink;
        }
    }

    static void resetForTest() {
        armed = parseArmed(System.getProperty(PROPERTY));
        synchronized (LOCK) {
            resetFrame();
            currentFrame = -1L;
            framesFlushed = 0L;
            targetSwitches = 0L;
            lastTargetImage = 0L;
            targetSeen = false;
            java.util.Arrays.fill(totalEntry, 0);
            java.util.Arrays.fill(totalRecord, 0);
            java.util.Arrays.fill(totalCpuCommands, 0);
            java.util.Arrays.fill(totalStagedCommands, 0);
            java.util.Arrays.fill(totalDirectCommands, 0);
            java.util.Arrays.fill(totalCountDraws, 0);
            lineSink = System.out::println;
        }
    }
}
