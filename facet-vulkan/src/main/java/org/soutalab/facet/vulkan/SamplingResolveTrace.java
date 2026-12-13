package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;

/**
 * Draw-time sampling-resolution trace for the bare-name doors of
 * {@link VulkanTextureRegistry} (#1646): the panorama title screen presented
 * font-atlas glyphs on its faces while every fill-side instrument
 * ({@code FACET_MIRROR_SOURCE}, {@code MirrorSourceWatch}) showed the
 * DynamicTexture mirror filled faithfully from {@code capture}. The fill side
 * is closed; the one door no instrument observed is the sampling side, where a
 * face draw resolves the image it samples from the bare bound GL name through
 * {@code existing} / the {@code get} entries hit / {@code imageFor} /
 * {@code blitInto} - none of which carries a lease or content check, so the
 * answer is exactly as good as the binding ledger at draw time. This trace is
 * that missing readout: one line per resolution through those doors, carrying
 * the bare name asked, the door that answered, the identity of the entry it
 * hit, and the source kind filed for that name.
 *
 * <p>The identity fields are the ones {@code TextureCopyService}'s
 * {@code facet$textureIdentity(name)} returns for the same name
 * ({@code image}, {@code view}, {@code sampler}, {@code instanceSerial},
 * {@code width}, {@code height} - it reads them off the very record
 * {@code existing} returns), so a leg can cross-check a draw-time line against
 * the mirror dump's identity for the panorama name and against the atlas's:
 * {@code door} lines whose {@code serial} is the atlas's serial on a face draw
 * are the substitution, seen at the moment it happens.
 *
 * <p>Armed by {@code -Dfacet.debug.samplingResolveTrace=true}, default off,
 * and bounded to {@link #MAX_LINES} lines per process so a leg can leave it on
 * for a whole title-to-world-to-title run. The bound is the probe token
 * {@code -Dfacet.debug.probes=facet.debug.samplingResolveTraceLimit=<n>} when
 * set (values below 1 fall back to {@value #DEFAULT_MAX_LINES}), and the first
 * line the bound suppresses prints one {@code FACET_SAMPLING_RESOLVE_CAP}
 * marker, so a readout whose total equals the bound reads as "capped", never
 * as "exactly that many resolutions". The lines print straight to
 * {@code System.out} under a tag that is not in {@code FacetLogLimiter}'s
 * bounded set, so the per-tag {@code facet.debug.logLinesPerTag} bound cannot
 * cut them - the same shape as the {@code FACET_MIRROR_SOURCE} census, whose
 * own cap is this class's bound instead.
 *
 * <p>When disarmed, the only cost on the resolution paths is one static
 * boolean read per door; no string is built and no map is touched.
 */
final class SamplingResolveTrace {

    /** The line bound a run with the limit token unset is capped by. */
    static final int DEFAULT_MAX_LINES = 512;

    static final int MAX_LINES = boundedLimit(
            org.soutalab.facet.core.FacetDebugFlags.probeInt(
                    "facet.debug.samplingResolveTraceLimit", DEFAULT_MAX_LINES),
            DEFAULT_MAX_LINES);

    private static volatile boolean enabled = DebugProps.bool("facet.debug.samplingResolveTrace");
    private static int lines;
    private static int suppressed;
    private static boolean capMarked;

    private SamplingResolveTrace() {}

    private static int boundedLimit(int value, int defaultValue) {
        return value >= 1 ? value : defaultValue;
    }

    static boolean enabled() {
        return enabled;
    }

    /**
     * Emits one resolution line. {@code resolved} is the texture the door
     * answered with, or {@code null} for a miss; {@code filedSource} is the
     * source kind filed for the name (the {@code facet$noteMirrorSource}
     * vocabulary: {@code capture}, {@code announcement},
     * {@code announced-int[]}, {@code published-image}), or {@code null} when
     * nothing was ever filed under it.
     */
    static synchronized void trace(String door, int textureName, VulkanGlTexture resolved, String filedSource) {
        if (!enabled) {
            return;
        }
        if (lines >= MAX_LINES) {
            suppressed++;
            if (!capMarked) {
                capMarked = true;
                System.out.println("[Facet] FACET_SAMPLING_RESOLVE_CAP limit=" + MAX_LINES);
            }
            return;
        }
        lines++;
        System.out.println("[Facet] FACET_SAMPLING_RESOLVE door=" + door
                + " name=" + textureName
                + " img=" + (resolved == null ? "none" : "0x" + Long.toHexString(resolved.image()))
                + " view=" + (resolved == null ? "none" : "0x" + Long.toHexString(resolved.view()))
                + " sampler=" + (resolved == null ? "none" : "0x" + Long.toHexString(resolved.sampler()))
                + " serial=" + (resolved == null ? -1L : resolved.instanceSerial())
                + " size=" + (resolved == null ? "none" : resolved.width() + "x" + resolved.height())
                + " source=" + (filedSource == null ? "unfiled" : filedSource));
    }

    // -- test seams (the flag is a process property; tests drive the state directly) --

    static synchronized void setEnabledForTest(boolean value) {
        enabled = value;
    }

    static synchronized void resetForTest() {
        lines = 0;
        suppressed = 0;
        capMarked = false;
    }

    static synchronized int linesForTest() {
        return lines;
    }

    static synchronized int suppressedForTest() {
        return suppressed;
    }

    static synchronized boolean capMarkedForTest() {
        return capMarked;
    }
}
