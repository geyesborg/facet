package org.soutalab.facet.glcompat.debug;

import java.util.StringJoiner;

import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.glcompat.profiling.DebugCounters;

/** Collects render-thread timing and event counts in a rolling report window. */
public final class PerfSampler {
    private static final Logger LOGGER = LogManager.getLogger("GLSMPerfDebug");
    private static final int SAMPLE_MASK = 255;
    private static final long REPORT_INTERVAL_NANOS = 1_000_000_000L;
    private static final int TOP_ENTRIES = 12;
    private static final String OVERRIDE = selectOverride(
        System.getProperty("facet.debug.perfSampler"),
        org.soutalab.facet.core.FacetDebugFlags.probeString("facet.debug.perfSampler", null),
        System.getProperty("facet.glsmPerfDebug"));
    private static volatile boolean enabled = resolveEnabled(OVERRIDE, false);

    private static final Stage[] STAGES = Stage.values();
    private static final Source[] SOURCES = Source.values();
    private static final Object2IntOpenHashMap<String> BUFFER_SOURCES = new Object2IntOpenHashMap<>();
    private static final Object2IntOpenHashMap<String> BUFFER_CALLERS = new Object2IntOpenHashMap<>();
    private static final Object2IntOpenHashMap<String> CLIENT_ARRAY_CALLERS = new Object2IntOpenHashMap<>();
    private static int reclaimedRegions;
    private static long reclaimedBytes;
    private static int queuePeak;
    private static long windowStart;

    private PerfSampler() {}

    /** Timed spans with stable labels for report readers. */
    public enum Stage {
        STREAM_DRAW("stream.draw"),
        STREAM_DRAW_DIRECT("stream.drawDirect"),
        STREAM_UPLOAD_AND_DRAW("stream.uploadAndDraw"),
        STREAM_PERSISTENT_UPLOAD("stream.persistentUpload"),
        STREAM_ORPHAN_UPLOAD("stream.orphanUpload"),
        STREAM_FENCE_CREATE("stream.fenceCreate", true),
        STREAM_FENCE_POLL("stream.fencePoll", true),
        STREAM_FENCE_POLL_TESSELLATOR("stream.fencePoll.tessellator", true),
        STREAM_FENCE_POLL_BUFFER_BUILDER("stream.fencePoll.bufferBuilder", true),
        STREAM_FENCE_POLL_ENTITY_INSTANCES("stream.fencePoll.entityInstances", true),
        STREAM_FENCE_WAIT("stream.fenceWait", true),
        STREAM_SHADER_PREDRAW("stream.shaderPreDraw"),
        STREAM_DRAW_CALL("stream.drawCall"),
        FFP_PREDRAW("ffp.preDraw"),
        FFP_UNIFORMS("ffp.uniforms"),
        GL_PREPARE_CLIENT_ARRAYS("gl.prepareClientArrays"),
        GL_CLIENT_ARRAY_UPLOAD("gl.clientArrayUpload"),
        QUAD_ARRAYS("quad.arrays"),
        QUAD_ELEMENTS("quad.elements"),
        QUAD_SCRATCH_UPLOAD_DRAW("quad.scratchUploadDraw"),
        BUFFERBUILDER_STREAM_DRAW("bufferbuilder.streamDraw"),
        BUFFERBUILDER_PERSISTENT_UPLOAD("bufferbuilder.persistentUpload"),
        BUFFERBUILDER_ORPHAN_UPLOAD("bufferbuilder.orphanUpload"),
        BUFFERBUILDER_DRAW_CALL("bufferbuilder.drawCall"),
        BUFFERBUILDER_INITIAL_VAO_BIND("bufferbuilder.initialVaoBind"),
        BUFFERBUILDER_PREPARE_DRAW("bufferbuilder.prepareDraw"),
        BUFFERBUILDER_CHECK_DRAW_ERRORS("bufferbuilder.checkDrawErrors"),
        BUFFERBUILDER_RESTORE_BINDINGS("bufferbuilder.restoreBindings"),
        SHADOW_RENDER("shadow.renderShadows", true),
        SHADOW_SETUP_TERRAIN("shadow.setupShadowTerrain", true),
        SHADOW_OPAQUE_TERRAIN("shadow.opaqueTerrain", true),
        SHADOW_ENTITIES("shadow.entities", true),
        SHADOW_TRANSLUCENT_TERRAIN("shadow.translucentTerrain", true),
        SHADOW_COMPOSITE("shadow.composite", true),
        CHUNK_UPLOAD("chunk.upload"),
        CHUNK_UPDATE_CHUNKS("chunk.updateChunks", true),
        CHUNK_OCCLUSION_SEARCH("chunk.occlusionSearch", true);

        private final String label;
        private final boolean alwaysSample;
        private int observed;
        private int sampled;
        private long total;
        private long peak;

        Stage(String label) {
            this(label, false);
        }

        Stage(String label, boolean alwaysSample) {
            this.label = label;
            this.alwaysSample = alwaysSample;
        }

        private void addDuration(long nanos) {
            sampled++;
            total += nanos;
            peak = Math.max(peak, nanos);
        }

        private void clearWindow() {
            observed = 0;
            sampled = 0;
            total = 0;
            peak = 0;
        }

        private String reportEntry() {
            String avg = sampled == 0 ? "n/a" : micros(total / sampled);
            return label + "[count=" + observed + ",samples=" + sampled + ",avgUs=" + avg
                + ",maxUs=" + micros(peak) + ",totalMs=" + String.format("%.3f", total / 1_000_000.0) + "]";
        }
    }

    /** Draw origins counted independently of the timer samples. */
    public enum Source {
        STREAM_TESSELLATOR("source.streamTessellator"),
        DIRECT_LIVE_IMMEDIATE("source.directLiveImmediate"),
        DIRECT_COMPILE_EXECUTE("source.directCompileExecute"),
        DIRECT_EXTERNAL("source.directExternal");

        private final String label;
        private int count;

        Source(String label) {
            this.label = label;
        }
    }

    /** Maps a streaming buffer owner to its fence timing span. */
    public enum FenceSource {
        TESSELLATOR(Stage.STREAM_FENCE_POLL_TESSELLATOR),
        BUFFER_BUILDER(Stage.STREAM_FENCE_POLL_BUFFER_BUILDER),
        ENTITY_INSTANCES(Stage.STREAM_FENCE_POLL_ENTITY_INSTANCES),
        UNATTRIBUTED(Stage.STREAM_FENCE_POLL);

        private final Stage stage;

        FenceSource(Stage stage) {
            this.stage = stage;
        }
    }

    public static boolean isEnabled() {
        return enabled;
    }

    static String selectOverride(String primary, String legacy) {
        return primary == null ? legacy : primary;
    }

    /**
     * Direct-or-probe selection for the explicit switch. The key is
     * registered in {@code FacetDebugFlags.REGISTERED_PROPERTIES} as a
     * direct property, but it was read only through
     * {@code FacetDebugFlags.probeString}, which searches the
     * {@code facet.debug.probes} token list and never the direct
     * property - so {@code -Dfacet.debug.perfSampler=true} never
     * enabled the sampler and {@code =false} could not override a
     * legacy {@code facet.glsmPerfDebug=true}. A non-blank direct
     * value now wins, an ASCII-blank direct value falls through to
     * the probe token and then the legacy value (the shadow-cache
     * {@code propertyOrProbe} precedent), and probe-only and legacy
     * configurations select exactly as before, resolving through the
     * same {@code DebugProps.parse} grammar. Pure and package-visible
     * so the contract test can drive it.
     */
    static String selectOverride(String direct, String probe, String legacy) {
        return direct != null && !asciiTrim(direct).isEmpty()
            ? direct : selectOverride(probe, legacy);
    }

    /** Trims ASCII whitespace only; a control pad is not switch whitespace. */
    private static String asciiTrim(String s) {
        int start = 0;
        int end = s.length();
        while (start < end && isAsciiWhitespace(s.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(s.charAt(end - 1))) {
            end--;
        }
        return s.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\f';
    }

    /**
     * The explicit override resolved through the {@link DebugProps} switch
     * grammar - {@code 1}/{@code true} on, {@code 0}/{@code false} off,
     * surrounding ASCII whitespace ignored, unset or unrecognised resolving
     * to the configured state. {@code Boolean.parseBoolean} read {@code "1"}
     * and a padded {@code " true "} as off and let any unrecognised value
     * force the sampler off over a configured-on, the silent shape
     * {@code DebugProps} exists to repair. A control or Unicode pad is not
     * switch whitespace and stays unrecognised.
     */
    static boolean resolveEnabled(String explicitOverride, boolean configuredEnabled) {
        return DebugProps.parse(explicitOverride, configuredEnabled);
    }

    static boolean setConfiguredEnabled(boolean configuredEnabled) {
        boolean next = resolveEnabled(OVERRIDE, configuredEnabled);
        if (next == enabled) {
            return false;
        }
        enabled = false;
        clearWindow();
        windowStart = 0L;
        DebugCounters.advanceReportBaseline();
        enabled = next;
        return true;
    }

    /** Counts a span visit and returns a timestamp when this visit is selected. */
    public static long begin(Stage stage) {
        int visit = ++stage.observed;
        return stage.alwaysSample || (visit & SAMPLE_MASK) == 0 ? now() : 0L;
    }

    /** Completes a span selected by {@link #begin}. */
    public static void end(Stage stage, long startNanos) {
        if (startNanos != 0L) {
            finishSample(stage, startNanos, now());
        }
    }

    public static long now() {
        return System.nanoTime();
    }

    /** Records a span timed by the caller, including its observed visit. */
    public static void record(Stage stage, long startNanos, long endNanos) {
        if (startNanos != 0L) {
            stage.observed++;
            finishSample(stage, startNanos, endNanos);
        }
    }

    private static void finishSample(Stage stage, long startNanos, long endNanos) {
        stage.addDuration(endNanos - startNanos);
        if (windowStart == 0L) {
            windowStart = endNanos;
        } else if (endNanos - windowStart >= REPORT_INTERVAL_NANOS) {
            publish(endNanos);
        }
    }

    public static void count(Source source) {
        source.count++;
    }

    /** Counts uploads by format and mode and samples the originating stack. */
    public static void countBufferBuilder(String source, int drawMode, int vertexCount) {
        if (!enabled) return;

        String key = source + "/mode=" + drawMode;
        BUFFER_SOURCES.addTo(key, 1);
        if ((Stage.BUFFERBUILDER_STREAM_DRAW.observed & SAMPLE_MASK) == 0) {
            // Presized so the sampled key never grows (and copies) mid-build:
            // the batch benchmark measured the seeded builder at 0.61x of the
            // concat it replaced, and this shape faster than both.
            StringBuilder sampled = new StringBuilder(key.length() + 64).append(key).append('/');
            appendCaller(sampled, false);
            BUFFER_CALLERS.addTo(sampled.append("/vertices~").append(sizeBucket(vertexCount)).toString(), 1);
        }
    }

    /** Samples client-array uploads by external caller and byte size. */
    public static void countClientArrayUpload(int totalBytes) {
        if (!enabled) return;

        if ((Stage.GL_CLIENT_ARRAY_UPLOAD.observed & SAMPLE_MASK) == 0) {
            StringBuilder sampled = new StringBuilder(64);
            appendCaller(sampled, true);
            CLIENT_ARRAY_CALLERS.addTo(sampled.append("/bytes~").append(sizeBucket(totalBytes)).toString(), 1);
        }
    }

    private static void appendCaller(StringBuilder out, boolean clientArray) {
        String internalPrefix = clientArray ? "org.soutalab.facet.glcompat." : "org.soutalab.facet.glcompat.debug.";
        for (StackTraceElement frame : Thread.currentThread().getStackTrace()) {
            String owner = frame.getClassName();
            String method = frame.getMethodName();
            if (owner.equals("java.lang.Thread") || owner.startsWith(internalPrefix)) continue;
            if (!clientArray && isUploaderBridge(owner, method)) continue;
            appendCallerName(out, owner, method);
            return;
        }
        out.append("unknown");
    }

    /**
     * Appends {@code owner}'s simple name and {@code #method} to {@code out}
     * from bounds, instead of copying the simple name with
     * {@code substring(lastIndexOf('.') + 1)} and concatenating it into a
     * throwaway caller string the sampled key then concatenated again. The
     * grammar is exactly what the substring ruled: everything after the last
     * dot, the whole name when it has none, and nothing after a trailing dot.
     * Package-visible so the contract test can drive it.
     */
    static void appendCallerName(StringBuilder out, String owner, String method) {
        out.append(owner, owner.lastIndexOf('.') + 1, owner.length()).append('#').append(method);
    }

    private static boolean isUploaderBridge(String owner, String method) {
        return (method.equals("draw") || method.startsWith("handler$"))
            && (owner.equals("net.minecraft.client.renderer.Tessellator")
                || owner.equals("net.minecraft.client.renderer.WorldVertexBufferUploader"));
    }

    private static int sizeBucket(int size) {
        return size <= 0 ? 0 : Integer.highestOneBit(Math.min(size, 16384) * 2 - 1);
    }

    /** Adds poll time to the aggregate span and, when known, the owner's span. */
    public static void recordFencePoll(FenceSource source, long startNanos, long endNanos) {
        if (startNanos == 0L) return;

        if (source != FenceSource.UNATTRIBUTED) {
            source.stage.observed++;
            source.stage.addDuration(endNanos - startNanos);
        }
        record(Stage.STREAM_FENCE_POLL, startNanos, endNanos);
    }

    public static void recordFenceReclaim(int bytes) {
        reclaimedRegions++;
        reclaimedBytes += bytes;
    }

    public static void recordFenceQueueDepth(int depth) {
        queuePeak = Math.max(queuePeak, depth);
    }

    static int getFenceReclaimedRegions() {
        return reclaimedRegions;
    }

    static long getFenceReclaimedBytes() {
        return reclaimedBytes;
    }

    static int getFenceQueuePeak() {
        return queuePeak;
    }

    static int getSampledCount(Stage stage) {
        return stage.sampled;
    }

    /** Checks the report cadence so counters alone can produce a report. */
    public static void pollCounters() {
        pollCountersAt(now());
    }

    static String pollCountersAt(long nowNanos) {
        if (windowStart == 0L) {
            windowStart = nowNanos;
        } else if (nowNanos - windowStart >= REPORT_INTERVAL_NANOS && hasActivity()) {
            return publish(nowNanos);
        }
        return "";
    }

    private static boolean hasActivity() {
        for (Stage stage : STAGES) {
            if (stage.observed != 0) return true;
        }
        for (Source source : SOURCES) {
            if (source.count != 0) return true;
        }
        return reclaimedRegions != 0 || queuePeak != 0 || !BUFFER_SOURCES.isEmpty()
            || !BUFFER_CALLERS.isEmpty() || !CLIENT_ARRAY_CALLERS.isEmpty()
            || DebugCounters.hasDeltaSinceLastReport();
    }

    private static String publish(long nowNanos) {
        windowStart = nowNanos;
        String report = drainReport();
        if (!report.isEmpty()) {
            LOGGER.info(report);
        }
        return report;
    }

    /** Formats and consumes the current timing and counter window. */
    static String drainReport() {
        StringJoiner entries = new StringJoiner(" ", "GLSM perf: ", "").setEmptyValue("");
        for (Stage stage : STAGES) {
            if (stage.observed != 0) entries.add(stage.reportEntry());
        }
        for (Source source : SOURCES) {
            if (source.count != 0) entries.add(source.label + "[count=" + source.count + "]");
        }
        appendLeaders(entries, BUFFER_SOURCES, "bufferbuilder.source");
        appendLeaders(entries, BUFFER_CALLERS, "bufferbuilder.stackSample");
        appendLeaders(entries, CLIENT_ARRAY_CALLERS, "clientArray.stackSample");
        if (reclaimedRegions != 0 || queuePeak != 0) {
            entries.add("stream.fence[reclaimedRegions=" + reclaimedRegions + ",reclaimedBytes=" + reclaimedBytes
                + ",queuePeak=" + queuePeak + "]");
        }
        clearWindow();
        String extra = PerfSamplerHooks.getExtraStats();
        if (!extra.isEmpty()) entries.add(extra);
        String counters = DebugCounters.dumpDeltaAndAdvance();
        if (!counters.isEmpty()) entries.add(counters);
        return entries.toString();
    }

    private static void appendLeaders(StringJoiner report, Object2IntOpenHashMap<String> counts, String label) {
        for (int row = 0; row < TOP_ENTRIES && !counts.isEmpty(); row++) {
            String leader = null;
            int tally = 0;
            var entries = counts.object2IntEntrySet().fastIterator();
            while (entries.hasNext()) {
                var entry = entries.next();
                if (entry.getIntValue() > tally) {
                    tally = entry.getIntValue();
                    leader = entry.getKey();
                }
            }
            if (leader == null) return;
            report.add(label + "[" + leader + ",count=" + tally + "]");
            counts.removeInt(leader);
        }
    }

    private static void clearWindow() {
        for (Stage stage : STAGES) stage.clearWindow();
        for (Source source : SOURCES) source.count = 0;
        BUFFER_SOURCES.clear();
        BUFFER_CALLERS.clear();
        CLIENT_ARRAY_CALLERS.clear();
        reclaimedRegions = 0;
        reclaimedBytes = 0;
        queuePeak = 0;
    }

    private static String micros(long nanos) {
        return String.format("%.2f", nanos / 1_000.0);
    }
}
