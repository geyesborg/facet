package org.soutalab.facet.vulkan;

import java.util.Locale;

/**
 * q-facet-v040-2460: the per-stream census for the Lane 1 cutout pass, built after the
 * q-2459 depth-prepass A/B came back REJECT (+62.6% cutout GPU): the surviving
 * fragments pay the fetch+discard twice under a prepass, so the next question is not
 * "how do we hide cutout behind depth" but "which stream and which variant actually
 * carry the 1461us the val-off arm A of q-2459 measured on the E2EE census scene".
 *
 * <p>The existing instruments cannot answer that on their own: FACET_PASS_GPU brackets
 * the whole cutout pass (axis and general streams together) and FACET_TERRAIN_STATS
 * does the same for its pipeline-statistics window. This census therefore pairs two
 * readings:
 *
 * <ul>
 *   <li><b>Workload split.</b> The resident cutout quad counts per stream (from the
 *       section store's layer ranges, read at the print seat in
 *       {@code Lane1TerrainFrontend}) plus, on the CPU emission path, the emitted
 *       (visible) quad counts per stream that {@code TerrainDrawStage}'s walk
 *       accumulates. The variant reading is the program the frontend selected for
 *       the frame: lit vs NO_DYNLIGHT is a per-frame decision
 *       ({@code noDynLightSelected}, keyed on the prepared light count), so a scene
 *       runs exactly one variant and the other variant's in-scene share is zero by
 *       construction - the census prints which one, with the light count.</li>
 *   <li><b>GPU split by differential suppression.</b> The diagnostic property
 *       {@code facet.debug.cutoutSuppress} ({@code axis} / {@code general}, default
 *       unset = no suppression, production behaviour unchanged) drops one stream's
 *       MAIN_CUTOUT draws at both emission seats (the GPU-cull indirect
 *       {@code drawPass} and the CPU group dispatch). Three same-jar legs
 *       (base / no-axis / no-general) then attribute the pass GPU time by
 *       difference: base - no-axis is the axis stream's cost including its
 *       interaction with the rest of the pass, and likewise for general. The
 *       suppressed draws are counted here so every leg carries its own positive
 *       control that the suppression actually fired.</li>
 * </ul>
 *
 * <p>The property is read directly (like {@code facet.debug.quadCensusSections}):
 * its value is a bare word, and it is registered in
 * {@code FacetDebugFlags.REGISTERED_PROPERTIES}. It is a measurement instrument,
 * not a production switch: with the property unset every counter below stays at
 * its no-op cost (two comparisons per cutout draw group).
 */
public final class CutoutStreamCensus {

    /** Stream index of the axis stream, matching the frontend's streamIndex 0. */
    public static final int STREAM_AXIS = 0;
    /** Stream index of the general stream, matching the frontend's streamIndex 1. */
    public static final int STREAM_GENERAL = 1;

    private static final int SUPPRESSED = streamIndexToSuppress(
            System.getProperty("facet.debug.cutoutSuppress", ""));

    private static final String FRAG_DIAG = fragDiagMode(
            System.getProperty("facet.debug.cutoutFragDiag", ""));

    // Window accumulators (reset at every print). Written on the render thread only.
    private static long gpuDrawsAxis;
    private static long gpuDrawsGeneral;
    private static long gpuSuppressedAxis;
    private static long gpuSuppressedGeneral;
    private static long cpuEmittedAxisQuads;
    private static long cpuEmittedGeneralQuads;
    private static long cpuSuppressedAxisQuads;
    private static long cpuSuppressedGeneralQuads;

    private CutoutStreamCensus() {
    }

    /**
     * Parses the suppression property: {@code axis} suppresses stream 0,
     * {@code general} suppresses stream 1, anything else (including unset)
     * suppresses nothing.
     *
     * @return the stream index to suppress, or -1 for no suppression
     */
    public static int streamIndexToSuppress(String value) {
        if (value == null) {
            return -1;
        }
        // Probe whitespace is ASCII: String.trim also removes every
        // control at or below space, so a control-padded value landed
        // as canonical even though an em-space pad already misses.
        // Trim ASCII whitespace only.
        return switch (asciiTrim(value).toLowerCase(Locale.ROOT)) {
            case "axis" -> STREAM_AXIS;
            case "general" -> STREAM_GENERAL;
            default -> -1;
        };
    }

    /**
     * Parses the fragment-diagnostic property (q-facet-v040-2461): {@code nofetch}
     * and {@code earlyz} name the diagnostic variant of the general-stream
     * NO_DYNLIGHT cutout fragment stage; anything else (including unset) is the
     * production stage.
     *
     * @return {@code "nofetch"}, {@code "earlyz"}, or {@code ""} for production
     */
    public static String fragDiagMode(String value) {
        if (value == null) {
            return "";
        }
        String mode = asciiTrim(value).toLowerCase(Locale.ROOT);
        return switch (mode) {
            case "nofetch", "earlyz" -> mode;
            default -> "";
        };
    }

    /** {@return the fragment diagnostic in force for this JVM, or "" for production}. */
    public static String fragDiag() {
        return FRAG_DIAG;
    }

    /** {@return the stream this JVM suppresses for MAIN_CUTOUT, or -1}. */
    public static int suppressedStream() {
        return SUPPRESSED;
    }

    /** {@return whether the given stream's MAIN_CUTOUT draws are suppressed}. */
    public static boolean suppresses(int streamIndex) {
        return SUPPRESSED == streamIndex;
    }

    /** Notes one GPU-cull indirect ring draw issued (or suppressed) for MAIN_CUTOUT. */
    public static void noteGpuDraw(int streamIndex, boolean suppressed) {
        if (streamIndex == STREAM_AXIS) {
            if (suppressed) {
                gpuSuppressedAxis++;
            } else {
                gpuDrawsAxis++;
            }
        } else if (streamIndex == STREAM_GENERAL) {
            if (suppressed) {
                gpuSuppressedGeneral++;
            } else {
                gpuDrawsGeneral++;
            }
        }
    }

    /** Notes the CPU emission walk's per-stream cutout quad totals for one pass. */
    public static void noteCpuEmitted(long axisQuads, long generalQuads,
                                      long suppressedAxisQuads, long suppressedGeneralQuads) {
        cpuEmittedAxisQuads += axisQuads;
        cpuEmittedGeneralQuads += generalQuads;
        cpuSuppressedAxisQuads += suppressedAxisQuads;
        cpuSuppressedGeneralQuads += suppressedGeneralQuads;
    }

    /**
     * Formats the window line and resets the accumulators. Called by the frontend's
     * recordPass for MAIN_CUTOUT every 200 frames, beside FACET_PASS_GPU.
     *
     * @param variant            the fragment variant in force ({@code lit} / {@code NO_DYNLIGHT})
     * @param preparedLightCount the prepared dynamic-light count the variant decision keyed on
     * @param residentAxisQuads  resident (stored) cutout quads on the axis stream
     * @param residentGeneralQuads resident cutout quads on the general stream
     */
    public static String formatWindowAndReset(String variant, int preparedLightCount,
                                              long residentAxisQuads, long residentGeneralQuads) {
        String line = "variant=" + variant
                + " preparedLights=" + preparedLightCount
                + " fragDiag=" + (FRAG_DIAG.isEmpty() ? "none" : FRAG_DIAG)
                + " suppress=" + (SUPPRESSED == STREAM_AXIS ? "axis"
                        : SUPPRESSED == STREAM_GENERAL ? "general" : "none")
                + " residentAxisQuads=" + residentAxisQuads
                + " residentGeneralQuads=" + residentGeneralQuads
                + " gpuDrawsAxis=" + gpuDrawsAxis
                + " gpuDrawsGeneral=" + gpuDrawsGeneral
                + " gpuSuppressedAxis=" + gpuSuppressedAxis
                + " gpuSuppressedGeneral=" + gpuSuppressedGeneral
                + " cpuEmittedAxisQuads=" + cpuEmittedAxisQuads
                + " cpuEmittedGeneralQuads=" + cpuEmittedGeneralQuads
                + " cpuSuppressedAxisQuads=" + cpuSuppressedAxisQuads
                + " cpuSuppressedGeneralQuads=" + cpuSuppressedGeneralQuads;
        gpuDrawsAxis = 0L;
        gpuDrawsGeneral = 0L;
        gpuSuppressedAxis = 0L;
        gpuSuppressedGeneral = 0L;
        cpuEmittedAxisQuads = 0L;
        cpuEmittedGeneralQuads = 0L;
        cpuSuppressedAxisQuads = 0L;
        cpuSuppressedGeneralQuads = 0L;
        return line;
    }

    private static String asciiTrim(String value) {
        int start = 0;
        int end = value.length();
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return value.substring(start, end);
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == 0x0b || c == '\f';
    }
}
