package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.core.FacetDebugFlags;

import java.nio.ByteBuffer;
import java.util.List;
import java.util.Locale;

/**
 * Pure, device-free helpers for the #1178 native panorama per-stage readback
 * instrument in {@link PanoramaVulkanSink}.
 *
 * <p>Enabled only when {@code -Dfacet.debug.panoramaStageReadback=true} (or the
 * same token inside {@code -Dfacet.debug.probes}) is set. When off, the sink
 * allocates no readback staging buffer, records no extra barriers or copies,
 * and emits no log lines.
 *
 * <p>The three captured stages match the sink's internal pipeline:
 * <ol>
 *   <li>{@code faces} — {@code workImageA} immediately after {@code renderFaces()};</li>
 *   <li>{@code blur} — {@code workImageA} immediately after the final blur iteration;</li>
 *   <li>{@code composite} — {@code compositeImage} immediately after {@code composite()}.</li>
 * </ol>
 *
 * <p>By default capture stops after {@link #DEFAULT_LIMIT} frames so long legs
 * do not flood stdout; override with
 * {@code -Dfacet.debug.probes=facet.debug.panoramaStageReadbackLimit=N}
 * ({@code <= 0} for unlimited).
 */
public final class PanoramaStageReadback {

    /** Direct property gate (registered in {@link FacetDebugFlags}). */
    public static final String PROPERTY = "facet.debug.panoramaStageReadback";

    /** Optional frame cap token inside {@code -Dfacet.debug.probes}. */
    public static final String LIMIT_PROBE = "facet.debug.panoramaStageReadbackLimit";

    /** Default number of native panorama frames logged when enabled. */
    public static final int DEFAULT_LIMIT = 8;

    public static final int STAGE_FACES = 0;
    public static final int STAGE_BLUR = 1;
    public static final int STAGE_COMPOSITE = 2;
    public static final int STAGE_COUNT = 3;

    static final List<String> STAGE_NAMES = List.of("faces", "blur", "composite");

    /** Faces copied back by the K2 upload readback (the two faces with flat-diag legs). */
    public static final List<Integer> UPLOAD_READBACK_FACES = List.of(0, 2);

    /** Faces copied back by the K4 descriptor readback (same faces as K2, for direct comparison). */
    public static final List<Integer> DESCRIPTOR_READBACK_FACES = List.of(0, 2);

    /** Diag push mode (push.data.z): sampled {@code texture()} identity arm. */
    public static final int DIAG_MODE_TEXTURE = 1;

    /** Diag push mode (push.data.z): {@code texelFetch} identity arm (K3). */
    public static final int DIAG_MODE_TEXEL_FETCH = 2;

    /** Probes token selecting the diag arm: {@code facet.debug.panoramaFacesDiagMode=2}. */
    public static final String DIAG_MODE_PROBE = "facet.debug.panoramaFacesDiagMode";

    private PanoramaStageReadback() {
    }

    /** Mean RGBA of one R8G8B8A8_UNORM stage image, on both 0..255 and 0..1 scales. */
    public static final class MeanRgba {
        private final double meanR;
        private final double meanG;
        private final double meanB;
        private final double meanA;
        private final int pixels;

        public MeanRgba(double meanR, double meanG, double meanB, double meanA, int pixels) {
            this.meanR = meanR;
            this.meanG = meanG;
            this.meanB = meanB;
            this.meanA = meanA;
            this.pixels = pixels;
        }

        public double meanR() {
            return meanR;
        }

        public double meanG() {
            return meanG;
        }

        public double meanB() {
            return meanB;
        }

        public double meanA() {
            return meanA;
        }

        public double normR() {
            return meanR / 255.0;
        }

        public double normG() {
            return meanG / 255.0;
        }

        public double normB() {
            return meanB / 255.0;
        }

        public double normA() {
            return meanA / 255.0;
        }

        public int pixels() {
            return pixels;
        }
    }

    /** Returns true iff the readback instrument is armed via direct property or probes token. */
    public static boolean isEnabled() {
        return DebugProps.bool(PROPERTY, false) || FacetDebugFlags.probeBool(PROPERTY);
    }

    /** Returns the configured per-sink frame capture limit ({@code <= 0} means unlimited). */
    public static int frameLimit() {
        return FacetDebugFlags.probeInt(LIMIT_PROBE, DEFAULT_LIMIT);
    }

    /** Decides whether the next frame should record stage readback copies. */
    public static boolean shouldCapture(boolean enabled, int framesLogged, int limit) {
        return enabled && (limit <= 0 || framesLogged < limit);
    }

    /**
     * Computes exact unsigned-byte mean RGBA for {@code pixelCount} tightly packed
     * {@code R8G8B8A8_UNORM} pixels starting at {@code byteOffset} in {@code rgbaBytes}.
     */
    public static MeanRgba computeMeanRgba(ByteBuffer rgbaBytes, int byteOffset, int pixelCount) {
        if (rgbaBytes == null) {
            throw new IllegalArgumentException("rgbaBytes must not be null");
        }
        if (pixelCount <= 0) {
            throw new IllegalArgumentException("pixelCount must be positive: " + pixelCount);
        }
        if (byteOffset < 0) {
            throw new IllegalArgumentException("byteOffset must be non-negative: " + byteOffset);
        }
        long byteLen = (long) pixelCount * 4L;
        if (byteOffset + byteLen > rgbaBytes.limit()) {
            throw new IllegalArgumentException("buffer too small: need " + (byteOffset + byteLen)
                    + " bytes, limit=" + rgbaBytes.limit());
        }
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        long sumA = 0L;
        int end = byteOffset + pixelCount * 4;
        for (int i = byteOffset; i < end; i += 4) {
            sumR += rgbaBytes.get(i) & 0xFF;
            sumG += rgbaBytes.get(i + 1) & 0xFF;
            sumB += rgbaBytes.get(i + 2) & 0xFF;
            sumA += rgbaBytes.get(i + 3) & 0xFF;
        }
        double denom = pixelCount;
        return new MeanRgba(sumR / denom, sumG / denom, sumB / denom, sumA / denom, pixelCount);
    }

    /**
     * Computes exact mean RGBA for packed ARGB pixels (the host-side decoded
     * face form handed to the sink), in the same channel order the upload
     * writes to staging: R=(px>>16), G=(px>>8), B=px, A=(px>>>24). K1.
     */
    public static MeanRgba computeMeanArgb(int[] argb) {
        if (argb == null || argb.length == 0) {
            throw new IllegalArgumentException("argb must be non-empty");
        }
        long sumR = 0L;
        long sumG = 0L;
        long sumB = 0L;
        long sumA = 0L;
        for (int px : argb) {
            sumR += (px >> 16) & 0xFF;
            sumG += (px >> 8) & 0xFF;
            sumB += px & 0xFF;
            sumA += (px >>> 24) & 0xFF;
        }
        double denom = argb.length;
        return new MeanRgba(sumR / denom, sumG / denom, sumB / denom, sumA / denom, argb.length);
    }

    /** Formats one {@code FACET_PANORAMA_DECODED} log line (K1 host decode mean). */
    public static String formatDecodedLine(int face, long generation, MeanRgba mean) {
        return String.format(Locale.ROOT,
                "[Facet] FACET_PANORAMA_DECODED face=%d gen=%d pixels=%d"
                        + " meanR=%.3f meanG=%.3f meanB=%.3f meanA=%.3f",
                face, generation, mean.pixels(),
                mean.meanR(), mean.meanG(), mean.meanB(), mean.meanA());
    }

    /** Formats one {@code FACET_PANORAMA_UPLOAD} log line (K2 device-side upload readback mean). */
    public static String formatUploadLine(int face, long generation, MeanRgba mean) {
        return String.format(Locale.ROOT,
                "[Facet] FACET_PANORAMA_UPLOAD face=%d gen=%d pixels=%d"
                        + " meanR=%.3f meanG=%.3f meanB=%.3f meanA=%.3f",
                face, generation, mean.pixels(),
                mean.meanR(), mean.meanG(), mean.meanB(), mean.meanA());
    }

    /**
     * Resolves the image a descriptor-bound view was created from, using the
     * sink's parallel view/image handle tables (K4). Returns 0 when the view
     * is unknown, so the caller can skip the descriptor readback instead of
     * guessing an image.
     */
    public static long imageForView(long view, long[] views, long[] images) {
        if (views == null || images == null || views.length != images.length) {
            throw new IllegalArgumentException("view/image tables must be non-null and equal length");
        }
        for (int i = 0; i < views.length; i++) {
            if (views[i] == view) {
                return images[i];
            }
        }
        return 0L;
    }

    /** True iff the descriptor-bound image is the very image the K2 upload copy read (K4 verdict input). */
    public static boolean descriptorMatchesUpload(long boundImage, long uploadImage) {
        return boundImage != 0L && boundImage == uploadImage;
    }

    /** Formats one {@code FACET_PANORAMA_DESCRIPTOR} log line (K4 descriptor-bound image readback mean). */
    public static String formatDescriptorLine(int frame, long generation, int face,
                                              long view, long image, boolean uploadImageMatch,
                                              MeanRgba mean) {
        return String.format(Locale.ROOT,
                "[Facet] FACET_PANORAMA_DESCRIPTOR frame=%d gen=%d face=%d view=0x%x image=0x%x"
                        + " uploadImageMatch=%b pixels=%d"
                        + " meanR=%.3f meanG=%.3f meanB=%.3f meanA=%.3f",
                frame, generation, face, view, image, uploadImageMatch, mean.pixels(),
                mean.meanR(), mean.meanG(), mean.meanB(), mean.meanA());
    }

    /** Formats one {@code FACET_PANORAMA_STAGE} log line with root-locale decimals. */
    public static String formatLine(int frame, long generation, String stage,
                                    int width, int height, MeanRgba mean) {
        return String.format(Locale.ROOT,
                "[Facet] FACET_PANORAMA_STAGE frame=%d gen=%d stage=%s size=%dx%d pixels=%d"
                        + " meanR=%.3f meanG=%.3f meanB=%.3f meanA=%.3f"
                        + " meanNorm=%.6f,%.6f,%.6f,%.6f",
                frame, generation, stage, width, height, mean.pixels(),
                mean.meanR(), mean.meanG(), mean.meanB(), mean.meanA(),
                mean.normR(), mean.normG(), mean.normB(), mean.normA());
    }
}
