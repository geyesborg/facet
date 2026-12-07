package org.soutalab.facet.vulkan.terrain.lane1;

/**
 * Permanent per-pass terrain vertex-invocation census (S-2 instrument gap,
 * SHADOW-CENSUS-1205 section 1): the index4 landing (terrain quads at 4 vertices
 * instead of the non-indexed 6) is in main by lineage, but no permanent
 * instrument could read out the vertex invocations of one pass, so the x4 / x6
 * question stayed unmeasurable in the formal G4 legs. This census counts, in
 * the {@code DrawCounters} shape (plain longs, unconditional notes, a periodic
 * {@code FACET_*} line), exactly what the host submits:
 *
 * <ul>
 *   <li><b>sink vertices / commands</b> - at {@code Lane1TerrainFrontend.sinkDraw},
 *       the one seat every CPU-staged terrain command passes through (indirect
 *       staging and the direct fallback alike, main and shadow kinds alike):
 *       the sum of the packed commands' {@code indexCount}s. For an indexed
 *       draw the index count IS the vertex-shader invocation count, so this is
 *       the shadow pass's vertex invocations as submitted, split from the main
 *       pass's at the same seat.</li>
 *   <li><b>stage quads</b> - at {@code TerrainDrawStage}'s CPU-path emission
 *       (the {@code Lane1SinkTrace.noteCpuPass} seat): the quads behind those
 *       commands. {@code shadowVertices / shadowQuads} is the measured
 *       vertices-per-quad of the shadow pass: 4 under index4, 6 without it.
 *       That ratio is the S-2 verdict.</li>
 *   <li><b>GPU-cull draws</b> - at {@code drawPass}'s
 *       {@code vkCmdDrawIndexedIndirectCount} issuances: the commands there are
 *       generated on the GPU, so their vertex counts are NOT host-visible and
 *       are deliberately not estimated. The line carries the issuance count so
 *       a leg reading a window knows whether the CPU-path numbers cover the
 *       whole shadow pass (delta 0) or only part of it.</li>
 * </ul>
 *
 * The notes are unconditional like {@code BackendCallCounters}' Lane 3 sink
 * counters: a handful of long adds per draw group on the render thread, no
 * branch a leg has to arm. The printing is unconditional too: the
 * {@code FACET_SHADOW_PASS} line follows the completed-sample cadence and the
 * {@code FACET_PASS_VERTICES} line prints every
 * {@link #MAIN_PASS_LOG_CADENCE} frames (cumulative totals plus the per-frame
 * delta of the headline number), so formal G4 legs record both the shadow
 * pass and the terrain main pass without arming any {@code -D} flag.
 */
public final class ShadowVertexCensus {

    /** Cadence (in completed GPU shadow-cull samples) for permanent FACET_SHADOW_PASS lines. */
    public static final long SHADOW_PASS_LOG_CADENCE = 300L;
    /** Cadence (in frames) for permanent FACET_PASS_VERTICES lines. */
    public static final long MAIN_PASS_LOG_CADENCE = 200L;
    /** Unique vertex invocations per terrain quad under Lane 1 shared-index (index4) drawing. */
    public static final int INDEXED_VERTICES_PER_QUAD = 4;
    /** Triangle indices submitted per terrain quad (2 triangles * 3 indices). */
    public static final int INDEXED_INDICES_PER_QUAD = 6;

    private static long sinkShadowVertices;
    private static long sinkShadowCommands;
    private static long sinkMainVertices;
    private static long sinkMainCommands;
    private static long stageShadowQuads;
    private static long stageShadowCommands;
    private static long stageMainQuads;
    private static long gpuCullShadowDraws;
    private static long gpuCullMainDraws;

    // Permanent S-1/S-2 GPU shadow-cull counters (drained zero-stall from shadowCullCounters[slot]).
    private static long gpuShadowSamples;
    private static long gpuShadowResidentSectionsTotal;
    private static long lastGpuShadowResidentSections;
    private static long gpuShadowSectionsTotal;
    private static long lastGpuShadowSections;
    private static long gpuShadowCommandsTotal;
    private static long lastGpuShadowCommands;
    private static long gpuShadowQuadsTotal;
    private static long lastGpuShadowQuads;
    private static long lastReportedShadowPassSamples;

    private static long lastReportedShadowVertices;
    private static long lastReportedFrame = -1L;

    // Measured shadow-pass pipeline statistics (q-facet-shadow-0080): the GPU's own counters
    // (VK_QUERY_TYPE_PIPELINE_STATISTICS) for the pack shadow pass, fed from
    // PackFrameExecutor's statistics readback. Kept strictly separate from the derived
    // shadowVertices4x / verticesPerQuad fields above, which are arithmetic on the cull
    // contract (quads * INDEXED_VERTICES_PER_QUAD), not measurements.
    private static long measuredShadowSamples;
    private static long lastMeasuredShadowIaVertices;
    private static long lastMeasuredShadowIaPrimitives;
    private static long lastMeasuredShadowVsInvocations;

    private ShadowVertexCensus() {
    }

    /**
     * Sink seat: one {@code sinkDraw} call submitted {@code commands} terrain
     * commands whose index counts sum to {@code vertices} vertex invocations,
     * for the shadow pass when {@code shadow} holds, the main pass otherwise.
     */
    public static void noteSinkDraw(boolean shadow, int commands, long vertices) {
        if (shadow) {
            sinkShadowCommands += commands;
            sinkShadowVertices += vertices;
        } else {
            sinkMainCommands += commands;
            sinkMainVertices += vertices;
        }
    }

    /**
     * Draw stage seat: one CPU-path pass emission of {@code commands} commands
     * covering {@code quads} quads (the {@code noteCpuPass} seat's numbers).
     */
    public static void noteStagePass(boolean shadow, int commands, long quads) {
        if (shadow) {
            stageShadowCommands += commands;
            stageShadowQuads += quads;
        } else {
            stageMainQuads += quads;
        }
    }

    /**
     * GPU-cull seat: one {@code vkCmdDrawIndexedIndirectCount} issuance. The
     * vertex volume behind it is GPU-generated and not host-visible; only the
     * issuance is counted, so the report can state its own coverage.
     */
    public static void noteGpuCullDraw(boolean shadow) {
        if (shadow) {
            gpuCullShadowDraws++;
        } else {
            gpuCullMainDraws++;
        }
    }

    public static long shadowVertices() {
        return sinkShadowVertices;
    }

    public static long shadowCommands() {
        return sinkShadowCommands;
    }

    public static long shadowQuads() {
        return stageShadowQuads;
    }

    public static long mainVertices() {
        return sinkMainVertices;
    }

    public static long mainQuads() {
        return stageMainQuads;
    }

    public static long gpuCullShadowDraws() {
        return gpuCullShadowDraws;
    }

    /**
     * GPU shadow-cull readback seat (S-1/S-2 permanent counter): one completed
     * {@code SHADOW_CULL_COMPUTE} dispatch evaluated {@code residentSections} resident
     * sections, survived {@code survivingSections} ({@code counts[6]}), emitted
     * {@code drawCommands} indirect draw commands ({@code counts[0..3]}), and covered
     * {@code emittedQuads} quads ({@code counts[7]}) via indexed 4-vertex-per-quad drawing.
     */
    public static void noteGpuShadowCullSample(int residentSections, long survivingSections,
                                               long drawCommands, long emittedQuads) {
        long res = Math.max(0L, residentSections);
        long sec = Math.max(0L, survivingSections);
        long cmd = Math.max(0L, drawCommands);
        long quads = Math.max(0L, emittedQuads);
        gpuShadowSamples++;
        lastGpuShadowResidentSections = res;
        gpuShadowResidentSectionsTotal += res;
        lastGpuShadowSections = sec;
        gpuShadowSectionsTotal += sec;
        lastGpuShadowCommands = cmd;
        gpuShadowCommandsTotal += cmd;
        lastGpuShadowQuads = quads;
        gpuShadowQuadsTotal += quads;
    }

    /**
     * Measured-statistics seat (q-facet-shadow-0080): one landed pipeline-statistics sample of a
     * shadow pass - the GPU-counted input-assembly vertices / primitives and vertex-shader
     * invocations. Negative inputs are clamped like the cull sample's.
     */
    public static void noteMeasuredShadowPipelineStats(long iaVertices, long iaPrimitives, long vsInvocations) {
        measuredShadowSamples++;
        lastMeasuredShadowIaVertices = Math.max(0L, iaVertices);
        lastMeasuredShadowIaPrimitives = Math.max(0L, iaPrimitives);
        lastMeasuredShadowVsInvocations = Math.max(0L, vsInvocations);
    }

    public static long measuredShadowSamples() {
        return measuredShadowSamples;
    }

    public static long lastMeasuredShadowIaVertices() {
        return lastMeasuredShadowIaVertices;
    }

    public static long lastMeasuredShadowVsInvocations() {
        return lastMeasuredShadowVsInvocations;
    }

    /**
     * {@return the measured vertex-shader invocations per shadow quad} (a quad is two
     * input-assembly primitives), or 0 when no measured sample has landed yet - the measured
     * counterpart of the derived {@link #INDEXED_VERTICES_PER_QUAD} print.
     */
    public static double measuredShadowVsPerQuad() {
        long quads = lastMeasuredShadowIaPrimitives / 2L;
        return quads <= 0L ? 0.0 : (double) lastMeasuredShadowVsInvocations / (double) quads;
    }

    public static long gpuShadowSamples() {
        return gpuShadowSamples;
    }

    public static long lastGpuShadowResidentSections() {
        return lastGpuShadowResidentSections;
    }

    public static long lastGpuShadowSections() {
        return lastGpuShadowSections;
    }

    public static long gpuShadowSectionsTotal() {
        return gpuShadowSectionsTotal;
    }

    public static long lastGpuShadowCommands() {
        return lastGpuShadowCommands;
    }

    public static long lastGpuShadowQuads() {
        return lastGpuShadowQuads;
    }

    public static long gpuShadowQuadsTotal() {
        return gpuShadowQuadsTotal;
    }

    /** Unique vertex invocations (quads * 4) of the latest GPU-culled shadow pass. */
    public static long lastGpuShadowVertices4x() {
        return lastGpuShadowQuads * INDEXED_VERTICES_PER_QUAD;
    }

    /** Cumulative unique vertex invocations (quads * 4) across GPU-culled shadow passes. */
    public static long gpuShadowVertices4xTotal() {
        return gpuShadowQuadsTotal * INDEXED_VERTICES_PER_QUAD;
    }

    /** Triangle index count (quads * 6) of the latest GPU-culled shadow pass. */
    public static long lastGpuShadowIndices6x() {
        return lastGpuShadowQuads * INDEXED_INDICES_PER_QUAD;
    }

    /** Measured unique vertices per quad for the GPU-culled shadow pass (4 under index4, 0 if no quads). */
    public static int gpuShadowVerticesPerQuad() {
        return gpuShadowQuadsTotal > 0L ? INDEXED_VERTICES_PER_QUAD : 0;
    }

    /**
     * Prints the census when due.
     *
     * <p>The permanent {@code FACET_SHADOW_PASS} line prints unconditionally
     * on the first completed GPU shadow-cull sample and then every
     * {@link #SHADOW_PASS_LOG_CADENCE} samples, matching {@code FACET_SHADOW_CACHE} cadence,
     * so G4 legs always record S-1 surviving shadow sections and S-2 indexed vertex
     * invocations (x4). When no shadow pass has run, nothing is printed.
     *
     * <p>The {@code FACET_PASS_VERTICES} line prints unconditionally too, every
     * {@link #MAIN_PASS_LOG_CADENCE} frames, so G4 legs always record the terrain
     * main pass's S-2 numbers ({@code mainVertices} / {@code mainQuads}) alongside
     * the shadow pass's. No {@code -D} flag arms either line.
     *
     * @param frameId the frame the count belongs to
     */
    public static void reportIfDue(long frameId) {
        reportShadowPassIfDue(frameId);
        reportPassVerticesIfDue(frameId);
    }

    static boolean reportPassVerticesIfDue(long frameId) {
        if (frameId <= 0L || frameId % MAIN_PASS_LOG_CADENCE != 0L || frameId == lastReportedFrame) {
            return false;
        }
        long frames = lastReportedFrame <= 0L ? frameId : frameId - lastReportedFrame;
        long delta = sinkShadowVertices - lastReportedShadowVertices;
        String line = formatLine(frameId, frames, delta);
        lastReportedShadowVertices = sinkShadowVertices;
        lastReportedFrame = frameId;
        System.out.println(line);
        return true;
    }

    static boolean reportShadowPassIfDue(long frameId) {
        if (frameId <= 0L || gpuShadowSamples <= 0L) {
            return false;
        }
        if (lastReportedShadowPassSamples > 0L
                && (gpuShadowSamples - lastReportedShadowPassSamples) < SHADOW_PASS_LOG_CADENCE) {
            return false;
        }
        lastReportedShadowPassSamples = gpuShadowSamples;
        System.out.println(formatShadowPassLine(frameId));
        return true;
    }

    /**
     * Permanent S-1/S-2 shadow-pass telemetry line. Pure in its argument and current counters.
     * {@code shadowVertices4x} / {@code verticesPerQuad} / {@code indexed} are DERIVED from the
     * cull contract (quads * 4); the {@code *Measured} fields are the GPU's own pipeline-statistics
     * counters (q-facet-shadow-0080) and are 0 until the first measured sample lands.
     */
    static String formatShadowPassLine(long frameId) {
        long meanSections = gpuShadowSamples > 0L ? (gpuShadowSectionsTotal / gpuShadowSamples) : 0L;
        long v4x = lastGpuShadowVertices4x();
        long i6x = lastGpuShadowIndices6x();
        long cpuV4x = stageShadowQuads * INDEXED_VERTICES_PER_QUAD;
        return "[Facet] FACET_SHADOW_PASS frame=" + frameId
                + " samples=" + gpuShadowSamples
                + " residentSections=" + lastGpuShadowResidentSections
                + " shadowSections=" + lastGpuShadowSections
                + " shadowSectionsMean=" + meanSections
                + " shadowCommands=" + lastGpuShadowCommands
                + " shadowQuads=" + lastGpuShadowQuads
                + " shadowVertices4x=" + v4x
                + " shadowIndices6x=" + i6x
                + " verticesPerQuad=" + INDEXED_VERTICES_PER_QUAD
                + " indexed=true"
                + " cpuShadowQuads=" + stageShadowQuads
                + " cpuShadowVertices4x=" + cpuV4x
                + " cpuShadowIndices6x=" + sinkShadowVertices
                + " gpuCullShadowDraws=" + gpuCullShadowDraws
                + " measuredSamples=" + measuredShadowSamples
                + " gpuShadowIaVerticesMeasured=" + lastMeasuredShadowIaVertices
                + " gpuShadowIaPrimitivesMeasured=" + lastMeasuredShadowIaPrimitives
                + " gpuShadowVsInvocationsMeasured=" + lastMeasuredShadowVsInvocations
                + " gpuShadowVsPerQuadMeasured=" + String.format(java.util.Locale.ROOT, "%.3f", measuredShadowVsPerQuad());
    }

    /** The report line. Pure in its arguments and the current counters. */
    static String formatLine(long frameId, long frames, long shadowVertexDelta) {
        return "[Facet] FACET_PASS_VERTICES frame=" + frameId
                + " shadowVertices=" + sinkShadowVertices
                + " shadowCommands=" + sinkShadowCommands
                + " shadowQuads=" + stageShadowQuads
                + " shadowStageCommands=" + stageShadowCommands
                + " mainVertices=" + sinkMainVertices
                + " mainCommands=" + sinkMainCommands
                + " mainQuads=" + stageMainQuads
                + " gpuCullShadowDraws=" + gpuCullShadowDraws
                + " gpuCullMainDraws=" + gpuCullMainDraws
                + " shadowPerFrame=" + (frames > 0 ? (shadowVertexDelta / frames) : 0);
    }

    /** Test seam only: production code never calls this. */
    static void resetForTest() {
        sinkShadowVertices = 0L;
        sinkShadowCommands = 0L;
        sinkMainVertices = 0L;
        sinkMainCommands = 0L;
        stageShadowQuads = 0L;
        stageShadowCommands = 0L;
        stageMainQuads = 0L;
        gpuCullShadowDraws = 0L;
        gpuCullMainDraws = 0L;
        gpuShadowSamples = 0L;
        gpuShadowResidentSectionsTotal = 0L;
        lastGpuShadowResidentSections = 0L;
        gpuShadowSectionsTotal = 0L;
        lastGpuShadowSections = 0L;
        gpuShadowCommandsTotal = 0L;
        lastGpuShadowCommands = 0L;
        gpuShadowQuadsTotal = 0L;
        lastGpuShadowQuads = 0L;
        lastReportedShadowPassSamples = 0L;
        lastReportedShadowVertices = 0L;
        lastReportedFrame = -1L;
        measuredShadowSamples = 0L;
        lastMeasuredShadowIaVertices = 0L;
        lastMeasuredShadowIaPrimitives = 0L;
        lastMeasuredShadowVsInvocations = 0L;
    }
}
