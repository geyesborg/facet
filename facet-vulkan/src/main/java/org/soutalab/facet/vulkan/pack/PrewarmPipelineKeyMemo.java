package org.soutalab.facet.vulkan.pack;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-executor memo for the fullscreen-pass prewarm cache key (#1822).
 *
 * <p>{@link PackFrameExecutor#prewarmFullscreenPipeline} runs once per
 * fullscreen pass per frame (begin / shadowcomp / prepare / deferred /
 * composite, ~5 calls), and each call used to rebuild the pass'
 * {@link PackAttachments.FormatShape} (an {@code ArrayList} plus the record)
 * and its cache-key string before the {@code isGraphicsPipelineCached}
 * check - roughly 200 B of garbage per call even on frames where nothing
 * changed. The shape lookup reads attachment specs only and consumes no
 * per-frame state (see {@code PackAttachments#formatShapeOf}), and the
 * pass output lists are the execution plan's own immutable
 * {@code List.copyOf} instances, stable for the lifetime of the plan. The
 * only remaining key inputs are the state-spec flag and the per-frame
 * state bucket. Keying the memo on (pass key, output-list identity, flag,
 * bucket) is therefore exact: a hit returns precisely the shape and key
 * the unmemoized computation would have produced for that frame.
 *
 * <p>The memo is bound to one executor's attachments via the shape lookup
 * passed to the constructor (the executor's {@code attachments} field is
 * final), so no attachments-identity guard is needed. Entries live for
 * the executor's lifetime; the map holds at most one entry per distinct
 * fullscreen pass key of the loaded pack.
 */
final class PrewarmPipelineKeyMemo {

    /** Supplies the format shape for a pass' output target names. */
    @FunctionalInterface
    interface ShapeLookup {
        PackAttachments.FormatShape shapeOf(List<String> outputNames);
    }

    /** A resolved prewarm shape together with its pipeline cache key. */
    record KeyedShape(PackAttachments.FormatShape shape, String cacheKey) {
    }

    private record Entry(List<String> outputs, boolean stateSpecEnabled, int bucket,
                         KeyedShape keyed) {
    }

    private final ShapeLookup shapeLookup;
    private final Map<String, Entry> entries = new HashMap<>();

    PrewarmPipelineKeyMemo(ShapeLookup shapeLookup) {
        this.shapeLookup = shapeLookup;
    }

    /**
     * Resolves the shape and cache key for one prewarm call, recomputing
     * only when the pass' output list instance, the state-spec flag or
     * the frame's state bucket changed since the last call for that pass.
     */
    KeyedShape resolve(String passKey, List<String> outputs,
                       boolean stateSpecEnabled, int bucket) {
        Entry entry = entries.get(passKey);
        if (entry != null && entry.outputs() == outputs
                && entry.stateSpecEnabled() == stateSpecEnabled
                && entry.bucket() == bucket) {
            return entry.keyed();
        }
        PackAttachments.FormatShape shape = shapeLookup.shapeOf(outputs);
        String cacheKey = passKey + "@" + shape.colorFormats() + "/" + shape.depthFormat()
                + PackFrameExecutor.stateBucketKeySuffix(stateSpecEnabled, bucket);
        KeyedShape keyed = new KeyedShape(shape, cacheKey);
        entries.put(passKey, new Entry(outputs, stateSpecEnabled, bucket, keyed));
        return keyed;
    }
}
