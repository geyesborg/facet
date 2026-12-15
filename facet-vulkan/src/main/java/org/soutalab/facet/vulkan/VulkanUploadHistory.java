package org.soutalab.facet.vulkan;

/**
 * The upload history census split out of {@link VulkanGlTexture} (issue #449): the counters and one-line
 * summaries for full GL uploads, GL-less captured fills and per-level patch coverage.
 * <p>
 * Pure split: every counter, log line and summary string is the one the texture class used to produce, and
 * {@code VulkanGlTexture}'s public summary entry points delegate here unchanged. The one internal change is
 * the monitor: the blocks that used to synchronize on {@code VulkanGlTexture.class} now synchronize on this
 * class, and every reader and writer of the counters below moved together, so the exclusion they had against
 * each other is unchanged.
 */
final class VulkanUploadHistory {

    private VulkanUploadHistory() {
    }

    /** Full-image uploads from GL: how often, how many bytes, how long, and which GL textures they came from. */
    private static long fullUploads;
    private static long fullUploadBytes;
    private static long fullUploadNanos;
    /**
     * Calls that got past the serial check and then found the captured bytes identical to what the image already
     * holds, so no copy was recorded. Counted apart from {@link #fullUploads} because the two answer different
     * questions: the call count is what the accept path pays for the check, and this is how much of that check was
     * spent proving there was nothing to do.
     */
    private static long fullUploadSkips;
    /** Upload calls the filed-hash gate answered without reading the level. */
    private static long lightmapGateSkips;
    /**
     * Backlog applications skipped because the filed content hash matched the hash of what the image already
     * holds, so neither the queue drain nor the patch copies were paid. Counted apart from
     * {@link #fullUploadSkips}: that one is the whole-record path's skip, this is the atlas backlog's - the
     * F3+T re-stitch is the population, and the two numbers answer for different code.
     */
    private static long backlogUploadSkips;
    /**
     * Where a full upload's wall time goes, so the 3.85 ms a call the census reports can be attributed.
     * <p>
     * The three parts are the only ones that can plausibly own it and they have different owners: {@code read} is the
     * stub's captured level (a copy out of the stub's own buffer), {@code hash} is this class's content digest, and
     * {@code copy} is the staging write plus the recorded copy and mip chain. The digest was a byte-at-a-time FNV loop
     * over the whole level - 1.05 million dependent multiplies for a 512x512 - and the census's {@code skips=0} says it
     * has never once paid for itself on the measured scene, so the split is what decides whether it stays.
     */
    private static long fullUploadReadNanos;
    private static long fullUploadHashNanos;
    private static long fullUploadCopyNanos;
    // Int-keyed: this is written once per full upload and read by the census summary. Writes already happen under the
    // class lock, so the maps need no concurrency of their own.
    private static final it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap fullUploadsByGlId =
            new it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap();
    private static final it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap fullUploadBytesByGlId =
            new it.unimi.dsi.fastutil.ints.Int2LongOpenHashMap();

    /**
     * GL-less fills, split so a run can tell a mirror that was filled from the upload the game itself made apart from
     * one that was left empty because the stub had captured nothing.
     * <p>
     * Kept apart from {@link #fullUploads} on purpose: that one counts calls, and a call that ends in the miss below
     * still lands there, so it cannot answer "were the pixels in the image real". These two can.
     */
    private static long capturedUploads;
    private static long capturedUploadBytes;
    private static long capturedUploadMisses;

    /** The GL names each capture diagnostic has already named, so a per-frame light map cannot flood the log. */
    private static final java.util.Set<Integer> capturedUploadIdsLogged = new java.util.HashSet<Integer>();
    private static final java.util.Set<Integer> capturedUploadMissIdsLogged = new java.util.HashSet<Integer>();
    /** How many distinct GL names each capture diagnostic prints before it stays quiet. */
    private static final int CAPTURE_LOG_IDS = 8;

    /**
     * Levels a patch left unwritten because the producer supplied no data for them, counted only where the producer's
     * own chain ended - see {@link #mirrorLevelSummary()}.
     */
    private static long patchLevelsBeyondProducerChain;
    private static long patchLevelsWritten;
    private static final long[] PATCH_LEVEL_HISTOGRAM = new long[12];

    /** The highest reach any sampler in this process was created with, so the census reports what was built. */
    private static int samplerReachObserved = VulkanGlTexture.SAMPLER_MAX_LOD_DEFAULT;

    private static int patchBeyondMirrorLogs;

    /**
     * Patches that left a level inside the sampler's reach unwritten.
     * <p>
     * Zero is the N07 guarantee: the sampler blends level 0 with level 1, so a producer that patched level 0 and not
     * level 1 would leave the frame reading last frame's blur. Counted per patch rather than derived, so it cannot be
     * hidden by another patch of the same texture having supplied more levels.
     */
    private static long patchReachUnwritten;

    private static long patchRefusals;
    private static final java.util.Set<String> patchRefusalReasons = new java.util.HashSet<String>();

    /**
     * {@return a one-line summary of the full GL uploads, so the cost of mirroring can be read next to the frames}.
     * <p>
     * A sprite patch that ends up triggering a whole-image readback is the case worth seeing: the count, the bytes and
     * the wall time together say whether the mirror path is CPU-bound on copies or waiting on the GPU.
     */
    static String fullUploadSummary() {
        StringBuilder text = new StringBuilder();
        text.append("count=").append(fullUploads)
                .append(" bytes=").append(fullUploadBytes)
                .append(" millis=").append(fullUploadNanos / 1000000L)
                .append(" skips=").append(fullUploadSkips)
                .append(" lightmapGateSkips=").append(lightmapGateSkips)
                .append(" backlogSkips=").append(backlogUploadSkips)
                .append(" parts[read=").append(fullUploadReadNanos / 1000000L)
                .append(" hash=").append(fullUploadHashNanos / 1000000L)
                .append(" copy=").append(fullUploadCopyNanos / 1000000L).append(']')
                .append(" byGlId=[");
        // Largest first and bounded: the question is which textures dominate, and a run with a hundred mirrored
        // names would otherwise put a hundred entries on a line printed every 120 frames.
        java.util.List<it.unimi.dsi.fastutil.ints.Int2IntMap.Entry> rows =
                new java.util.ArrayList<it.unimi.dsi.fastutil.ints.Int2IntMap.Entry>(
                        fullUploadsByGlId.int2IntEntrySet());
        rows.sort((a, b) -> Integer.compare(b.getIntValue(), a.getIntValue()));
        boolean first = true;
        for (int i = 0; i < rows.size() && i < 8; i++) {
            it.unimi.dsi.fastutil.ints.Int2IntMap.Entry entry = rows.get(i);
            if (!first) {
                text.append(' ');
            }
            first = false;
            text.append(entry.getIntKey()).append(':').append(entry.getIntValue())
                    .append('/').append(fullUploadBytesByGlId.get(entry.getIntKey()));
        }
        return text.append(']').toString();
    }

    /**
     * {@return one line with the GL-less capture counters}, so a run log distinguishes "this mirror was filled from the
     * upload the game made" from "the stub had nothing and the mirror was deliberately left empty".
     * <p>
     * {@code filled} counts the images that actually received the captured pixels, {@code skippedNoCapture} the calls
     * that threw instead of uploading a buffer nothing had written. A run in which the block atlas renders has
     * {@code filled} at least one; a GL-less run with {@code skippedNoCapture} rising is a run in which the stub did
     * not see the game's upload, which is the one thing to check before looking at the frame.
     */
    static String capturedUploadSummary() {
        synchronized (VulkanUploadHistory.class) {
            return "filled=" + capturedUploads + " bytes=" + capturedUploadBytes
                    + " skippedNoCapture=" + capturedUploadMisses;
        }
    }

    /**
     * Counts one image that was given the pixels the game uploaded, and names the first few GL textures they came from.
     * <p>
     * Called after the copy, not when the capture was read: a byte count recorded before the transfer would claim
     * content a failed transfer never delivered, which is the mistake audit A07 records for the pixel hash.
     */
    static void recordCapturedFill(int glTextureId, long bytes, int width, int height) {
        synchronized (VulkanUploadHistory.class) {
            capturedUploads++;
            capturedUploadBytes += bytes;
            if (capturedUploadIdsLogged.size() < CAPTURE_LOG_IDS
                    && capturedUploadIdsLogged.add(Integer.valueOf(glTextureId))) {
                System.out.println("[Facet] FACET_CAPTURED_UPLOAD glTexture=" + glTextureId + " size="
                        + width + "x" + height + " bytes=" + bytes + " filled=" + capturedUploads
                        + " (from the game's own upload; no readback and no GL context)");
            }
        }
    }

    /**
     * Counts and describes one GL-less upload that could not be filled, and returns the exception that carries the
     * reason to the caller's existing failure field.
     * <p>
     * The exception is the mechanism on purpose: every caller of {@code VulkanGlTexture.uploadFromGlTexture} already
     * catches it and records it, and it is also what keeps "fully initialized" from being marked afterwards - the
     * descriptor decision then refuses the mirror instead of sampling an image with no content.
     */
    static IllegalStateException captureMiss(int glTextureId, int level, String reason) {
        synchronized (VulkanUploadHistory.class) {
            capturedUploadMisses++;
            if (capturedUploadMissIdsLogged.size() < CAPTURE_LOG_IDS
                    && capturedUploadMissIdsLogged.add(Integer.valueOf(glTextureId))
                    && !VulkanTextureRegistry.captureStore().textureLevelAllocatedWithoutPixels(glTextureId, level)) {
                System.out.println("[Facet] FACET_CAPTURE_MISS glTexture=" + glTextureId + " level=" + level
                        + " misses=" + capturedUploadMisses + " reason=" + reason);
            }
        }
        return new IllegalStateException("GL-less mirror of GL texture " + glTextureId + " level " + level + ": "
                + reason + "; the mirror is left without content rather than filled with uninitialized memory");
    }

    /**
     * {@return one line with the per-level patch census}, so a run says which mip levels the animated writes reached
     * and whether any level the sampler can read was left behind (audit N07).
     * <p>
     * {@code levels=[0:12 1:12 2:12 3:12 4:12]} is a producer that supplies its whole chain - Minecraft's
     * {@code TextureAtlasSprite} generates one per animated frame, and {@code TextureUtil.uploadTextureMipmap} hands
     * every level of it over. {@code levels=[0:12]} alone, with {@code beyondProducerChain} rising, is a producer that
     * supplies level 0 only; its higher levels then hold what the last whole upload or patch put there, which is the
     * same content OpenGL holds for that texture after the same {@code glTexSubImage2D}.
     * <p>
     * {@code samplerReach} is the highest level any sampler in this process was created with (the per-mirror
     * {@code samplerMaxLod}, whose default is {@code SAMPLER_MAX_LOD_DEFAULT}) and
     * {@code reachUnwritten} counts the patches that left a level inside that reach unwritten. That number being zero
     * is the guarantee audit N07 asks for: the levels the sampler can reach are the levels the producer patched. The
     * levels above the reach are counted separately and are not a staleness claim - the sampler never reads them, and
     * for a sprite inside the atlas they are other sprites' regions.
     */
    static String mirrorLevelSummary() {
        synchronized (VulkanUploadHistory.class) {
            StringBuilder text = new StringBuilder("levels=[");
            for (int level = 0; level < PATCH_LEVEL_HISTOGRAM.length; level++) {
                if (PATCH_LEVEL_HISTOGRAM[level] > 0) {
                    text.append(level).append(':').append(PATCH_LEVEL_HISTOGRAM[level]).append(' ');
                }
            }
            return text.append("] written=").append(patchLevelsWritten)
                    .append(" beyondProducerChain=").append(patchLevelsBeyondProducerChain)
                    .append(" samplerReach=").append(samplerReachObserved)
                    .append(" reachUnwritten=").append(patchReachUnwritten)
                    .append(" refusals=").append(patchRefusals).toString();
        }
    }

    /** Counts a patch refused before any copy, and prints the reason once so a run says why the mirror did not move. */
    static void refusePatch(String reason) {
        synchronized (VulkanUploadHistory.class) {
            patchRefusals++;
            if (patchRefusalReasons.size() < 8 && patchRefusalReasons.add(reason)) {
                System.out.println("[Facet] FACET_MIRROR_PATCH_REFUSED " + reason
                        + " refusals=" + patchRefusals);
            }
        }
    }

    /**
     * The class-lock half of {@code VulkanGlTexture.recordPatchWrite}: folds one patch's level coverage into the
     * process-wide census the mirror summary reports.
     */
    static void notePatchWrite(int depth, int producerDepth, int mirrorLevels, int beyondMirror,
            int samplerMaxLod, long image) {
        synchronized (VulkanUploadHistory.class) {
            for (int level = 0; level < depth; level++) {
                if (level < PATCH_LEVEL_HISTOGRAM.length) {
                    PATCH_LEVEL_HISTOGRAM[level]++;
                }
            }
            patchLevelsWritten += depth;
            // Levels inside the producer's chain that this write did not reach, plus levels the producer supplied
            // that this image has no room for. Both are levels the producer believes it patched and the image did not.
            patchLevelsBeyondProducerChain += Math.max(0, producerDepth - depth) + beyondMirror;
            if (depth <= samplerMaxLod) {
                // The sampler can read a level this patch did not write. For a producer that supplies its own chain
                // this cannot happen; it is the case N07 names, and it is counted rather than inferred.
                patchReachUnwritten++;
            }
            if (beyondMirror > 0 && patchBeyondMirrorLogs < 4) {
                patchBeyondMirrorLogs++;
                System.out.println("[Facet] FACET_MIRROR_PATCH_BEYOND_MIRROR image=0x"
                        + Long.toHexString(image) + " supplied=" + (depth + beyondMirror) + " mirrorLevels="
                        + mirrorLevels + " (the producer patched " + beyondMirror + " level(s) this image does not"
                        + " have; they were not written) logs=" + patchBeyondMirrorLogs);
            }
        }
    }

    /** Raises the observed sampler reach, as sampler creation in {@code VulkanGlTexture} reports it. */
    static void noteSamplerReach(int samplerMaxLod) {
        if (samplerMaxLod > samplerReachObserved) {
            samplerReachObserved = samplerMaxLod;
        }
    }

    /** Counts one upload the filed-hash gate answered without reading the level. */
    static void noteLightmapGateSkip() {
        synchronized (VulkanUploadHistory.class) {
            lightmapGateSkips++;
        }
    }

    /** Adds one captured level's read time, measured from {@code readStart}. */
    static void noteFullUploadReadNanos(long readStart) {
        synchronized (VulkanUploadHistory.class) {
            fullUploadReadNanos += System.nanoTime() - readStart;
        }
    }

    /** Counts one backlog application the filed-hash check skipped. */
    static void noteBacklogUploadSkip() {
        synchronized (VulkanUploadHistory.class) {
            backlogUploadSkips++;
        }
    }

    /** Adds one level's content-digest time, measured from {@code hashStart}. */
    static void noteFullUploadHashNanos(long hashStart) {
        synchronized (VulkanUploadHistory.class) {
            fullUploadHashNanos += System.nanoTime() - hashStart;
        }
    }

    /** Counts one upload skipped because the captured bytes already matched the image. */
    static void noteFullUploadSkip() {
        synchronized (VulkanUploadHistory.class) {
            fullUploadSkips++;
        }
    }

    /** Adds one copy's staging-and-record time, measured from {@code copyStart}. */
    static void noteFullUploadCopyNanos(long copyStart) {
        synchronized (VulkanUploadHistory.class) {
            fullUploadCopyNanos += System.nanoTime() - copyStart;
        }
    }

    /** Folds one finished full upload into the totals and the per-GL-name maps. */
    static void noteCompletedFullUpload(long elapsedNanos, long bytes, int glTextureId) {
        synchronized (VulkanUploadHistory.class) {
            fullUploads++;
            fullUploadNanos += elapsedNanos;
            fullUploadBytes += bytes;
            fullUploadsByGlId.put(glTextureId, fullUploadsByGlId.get(glTextureId) + 1);
            fullUploadBytesByGlId.put(glTextureId,
                    fullUploadBytesByGlId.get(glTextureId) + bytes);
        }
    }
}
