package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.core.FacetDebugFlags;

/**
 * Pure, device-free helpers for the #1608 HUD-cache front-face readback instrument
 * (q-facet-v040-1747), modelled on {@link PanoramaStageReadback} (#1672).
 *
 * <p>Enabled only when {@code -Dfacet.debug.hudFrontFaceReadback=true} (or the same
 * token inside {@code -Dfacet.debug.probes}) is set. When off, the composite seat
 * allocates nothing, records no copies, and emits no log lines.
 *
 * <p>Why this instrument exists: the seat census of facet-1608hud-1214 narrowed the
 * #1608 white disc to one additive stage after the main target - the HUD cache
 * composite ({@code HudCacheCompositePass}, premultiplied-over of the cache's front
 * face onto the frame target, fired from {@code GuiIngame}'s tail through
 * {@code HudCacheRuntime.compositeFrontIfReady}). The existing readbacks cannot
 * observe it: {@code FACET_JM_DRAW_READBACK} reads {@code frameTarget.colorImage()}
 * at the next window boundary, but the composite is recorded at frame end, and on
 * MISS frames the cached elements are captured into the back face, which no
 * readback ever names. So neither the composite's input (the front face) nor its
 * immediate effect on the frame target was observable in the same frame.
 *
 * <p>This instrument closes that blind spot at the composite seat itself
 * ({@code Lane2ImmediateRecorder.facet$compositeHudCacheFront}): stage
 * {@code front} reads the front face image back immediately before
 * {@code HudCacheCompositePass.record} runs, and stage {@code post} reads the
 * frame target back at the next window/boundary seat after the composite, so one
 * leg log carries the composite's input and its result side by side, comparable
 * against the presented dump of the same frame.
 *
 * <p>By default capture stops after {@link #DEFAULT_LIMIT} composites so long
 * legs do not flood stdout; override with
 * {@code -Dfacet.debug.probes=facet.debug.hudFrontFaceReadbackLimit=N}
 * ({@code <= 0} for unlimited). A single frame can be selected with
 * {@code facet.debug.hudFrontFaceReadbackFrame=<frameId>} (negative = every
 * frame). An optional rectangle
 * ({@code facet.hud.frontFaceReadbackRectX} / {@code RectY} / {@code RectW} /
 * {@code RectH} probes tokens, all four required) adds that rectangle's means to
 * each line, in presented-image dump coordinates (top-left origin, y down) -
 * the coordinates a leg's presented-dump pixel analysis already works in, so
 * the disc cluster can be read directly instead of being averaged away into
 * whole-target means.
 */
public final class HudFrontFaceReadback {

    /** Direct property gate (registered in {@link FacetDebugFlags}). */
    public static final String PROPERTY = "facet.debug.hudFrontFaceReadback";

    /** Optional composite cap token inside {@code -Dfacet.debug.probes}. */
    public static final String LIMIT_PROBE = "facet.debug.hudFrontFaceReadbackLimit";

    /** Optional single-frame token inside {@code -Dfacet.debug.probes}; negative means every frame. */
    public static final String FRAME_PROBE = "facet.debug.hudFrontFaceReadbackFrame";

    /** Default number of composites logged when enabled. */
    public static final int DEFAULT_LIMIT = 8;

    /** Rectangle tokens inside {@code -Dfacet.debug.probes} (presented coordinates). */
    public static final String RECT_X_PROBE = "facet.hud.frontFaceReadbackRectX";
    public static final String RECT_Y_PROBE = "facet.hud.frontFaceReadbackRectY";
    public static final String RECT_W_PROBE = "facet.hud.frontFaceReadbackRectW";
    public static final String RECT_H_PROBE = "facet.hud.frontFaceReadbackRectH";

    /** Stage name for the front face read at the composite seat, before the composite records. */
    public static final String STAGE_FRONT = "front";

    /** Stage name for the frame target read at the first seat after the composite. */
    public static final String STAGE_POST = "post";

    /**
     * Stage name for the in-command-buffer HEAD snapshot (q-facet-v040-1794): a
     * {@code vkCmdCopyImageToBuffer} of the readback rectangle recorded into the open
     * frame command buffer at the {@code GuiIngame} head seat, immediately after
     * {@code flushPendingBeforeGlDraw()} has recorded all pre-HEAD work and before any
     * post-HEAD HUD draw is recorded, read back after the frame submission completes.
     * Unlike the synchronous {@code world} readback - which can only observe work already
     * submitted, and so reads {@code post(N-1)} regardless of what the open command
     * buffer already holds - this snapshot samples the destination in command-stream
     * order, separating deferred main-render recording (already in the buffer at HEAD)
     * from post-HEAD HUD direct draws (recorded after the copy).
     */
    public static final String STAGE_SNAP = "snap";

    /**
     * Stage name for the frame target read at the {@code GuiIngame} head seat
     * (q-facet-v040-1788): after the frame's world/main render has been recorded and
     * flushed, before any HUD element of this frame draws into the frame target.
     * Comparing this line with the same frame's {@code pre}/{@code post} lines separates
     * the main render's own writes into the owned destination from the non-cached HUD
     * direct draws that follow it inside the same submission window.
     */
    public static final String STAGE_WORLD = "world";

    /**
     * Stage name for the composite destination read at the composite seat, immediately
     * before {@code HudCacheCompositePass.record} runs, pinned to the destination identity
     * in effect at that instant (q-facet-v040-1779). The {@code post} stage proved the
     * #1608 white signature accumulates in the owned destination, but only arithmetically:
     * no instrument read the destination itself before the composite. This stage closes
     * that gap - a bright rectangle already present on the {@code pre} line was written by
     * an upstream writer between owned reuses, not by the composite.
     */
    public static final String STAGE_PRE = "pre";

    /**
     * Stage name for the back (non-front) face read at the composite seat (q-facet-v040-1754).
     * The composite seat runs at the frame tail, after this frame's capture pass into the back
     * face has completed, so this line names the capture build exactly as the capture stage
     * left it - before any later flip or composite can touch it. On a frame whose capture
     * pass completed the cycle, the faces have already flipped and this reads the previous
     * front face; on a frame mid-cycle it reads the partial build of the current cycle.
     */
    public static final String STAGE_BACK = "back";

    private HudFrontFaceReadback() {
    }

    /** Returns true iff the readback instrument is armed via direct property or probes token. */
    public static boolean isEnabled() {
        return DebugProps.bool(PROPERTY, false) || FacetDebugFlags.probeBool(PROPERTY);
    }

    /** Returns the configured per-run composite capture limit ({@code <= 0} means unlimited). */
    public static int frameLimit() {
        return FacetDebugFlags.probeInt(LIMIT_PROBE, DEFAULT_LIMIT);
    }

    /** Returns the single frame the readback fires on; a negative value means every frame. */
    public static long targetFrame() {
        return FacetDebugFlags.probeLong(FRAME_PROBE, -1L).longValue();
    }

    /** Decides whether the next composite should record readback copies. */
    public static boolean shouldCapture(boolean enabled, long frameId, long targetFrame,
            int linesPrinted, int limit) {
        if (!enabled || (targetFrame >= 0L && frameId != targetFrame)) {
            return false;
        }
        return limit <= 0 || linesPrinted < limit;
    }

    /** {@return the configured readback rectangle as {x, y, w, h} in presented coordinates, or null}. */
    public static int[] readbackRect() {
        Integer x = FacetDebugFlags.probeInt(RECT_X_PROBE);
        Integer y = FacetDebugFlags.probeInt(RECT_Y_PROBE);
        Integer w = FacetDebugFlags.probeInt(RECT_W_PROBE);
        Integer h = FacetDebugFlags.probeInt(RECT_H_PROBE);
        if (x == null || y == null || w == null || h == null || w.intValue() <= 0 || h.intValue() <= 0) {
            return null;
        }
        return new int[] {x.intValue(), y.intValue(), w.intValue(), h.intValue()};
    }

    /**
     * {@return the rectangle clamped to the {@code width}x{@code height} target, or null when it
     * does not intersect the target at all}. The returned rectangle stays in presented coordinates.
     */
    public static int[] clampRect(int[] rect, int width, int height) {
        if (rect == null || width <= 0 || height <= 0) {
            return null;
        }
        int x0 = Math.max(0, rect[0]);
        int y0 = Math.max(0, rect[1]);
        int x1 = Math.min(width, rect[0] + rect[2]);
        int y1 = Math.min(height, rect[1] + rect[3]);
        if (x1 <= x0 || y1 <= y0) {
            return null;
        }
        return new int[] {x0, y0, x1 - x0, y1 - y0};
    }

    /** {@return the per-channel sums and the non-white count of a readback, as {r, g, b, a, nonWhite}}. */
    public static long[] channelSums(int[] pixels) {
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        long alpha = 0L;
        long nonWhite = 0L;
        if (pixels != null) {
            for (int pixel : pixels) {
                red += (pixel >> 16) & 0xFF;
                green += (pixel >> 8) & 0xFF;
                blue += pixel & 0xFF;
                alpha += (pixel >>> 24) & 0xFF;
                if ((pixel & 0xFFFFFF) != 0xFFFFFF) {
                    nonWhite++;
                }
            }
        }
        return new long[] {red, green, blue, alpha, nonWhite};
    }

    /**
     * {@return the per-channel sums and the non-white count of one rectangle of a readback, as
     * {r, g, b, a, nonWhite}}. The rectangle is in presented coordinates (top-left origin, y down);
     * the pixel array is row-major bottom-up (the same orientation the JM draw readback measured
     * against the presented dump), so presented row {@code y} is array row {@code height - 1 - y}.
     * The rectangle is clamped first; an empty intersection sums to zero.
     */
    public static long[] channelSumsRect(int[] pixels, int width, int height, int[] rect) {
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        long alpha = 0L;
        long nonWhite = 0L;
        int[] clamped = clampRect(rect, width, height);
        if (pixels != null && clamped != null) {
            for (int row = 0; row < clamped[3]; row++) {
                int base = (height - 1 - (clamped[1] + row)) * width + clamped[0];
                for (int col = 0; col < clamped[2]; col++) {
                    int pixel = pixels[base + col];
                    red += (pixel >> 16) & 0xFF;
                    green += (pixel >> 8) & 0xFF;
                    blue += pixel & 0xFF;
                    alpha += (pixel >>> 24) & 0xFF;
                    if ((pixel & 0xFFFFFF) != 0xFFFFFF) {
                        nonWhite++;
                    }
                }
            }
        }
        return new long[] {red, green, blue, alpha, nonWhite};
    }

    /**
     * {@return the alpha coverage of a readback, as {nonZero, partial, full}}: how many texels
     * have {@code srcA > 0} - exactly the set the premultiplied-over composite can change,
     * since its destination term is {@code dst * (1 - srcA)} - split into partial alpha
     * (destination scaled, neither kept nor replaced) and full alpha (destination replaced).
     * On the {@code front} stage this is the composite's effective footprint; on the
     * {@code post} stage it is the frame target's own alpha population.
     */
    public static long[] alphaCoverage(int[] pixels) {
        long nonZero = 0L;
        long partial = 0L;
        long full = 0L;
        if (pixels != null) {
            for (int pixel : pixels) {
                int alpha = pixel >>> 24;
                if (alpha > 0) {
                    nonZero++;
                    if (alpha == 0xFF) {
                        full++;
                    } else {
                        partial++;
                    }
                }
            }
        }
        return new long[] {nonZero, partial, full};
    }

    /**
     * {@return the alpha coverage of one rectangle of a readback, as {nonZero, partial, full}}.
     * Same presented-coordinate mapping as {@link #channelSumsRect}: presented row {@code y}
     * is array row {@code height - 1 - y}.
     */
    public static long[] alphaCoverageRect(int[] pixels, int width, int height, int[] rect) {
        long nonZero = 0L;
        long partial = 0L;
        long full = 0L;
        int[] clamped = clampRect(rect, width, height);
        if (pixels != null && clamped != null) {
            for (int row = 0; row < clamped[3]; row++) {
                int base = (height - 1 - (clamped[1] + row)) * width + clamped[0];
                for (int col = 0; col < clamped[2]; col++) {
                    int alpha = pixels[base + col] >>> 24;
                    if (alpha > 0) {
                        nonZero++;
                        if (alpha == 0xFF) {
                            full++;
                        } else {
                            partial++;
                        }
                    }
                }
            }
        }
        return new long[] {nonZero, partial, full};
    }

    /**
     * One readback line: the stage image's channel means, with the optional rectangle section
     * appended. Without a rectangle configured the line carries no rectangle section, so a leg
     * reads whole-target means exactly as the JM draw readback line does.
     */
    public static String formatLine(String stage, long frameId, int face, int width, int height,
            int[] pixels, int[] rect) {
        long[] sums = channelSums(pixels);
        long[] coverage = alphaCoverage(pixels);
        int count = Math.max(1, pixels == null ? 0 : pixels.length);
        int total = pixels == null ? 0 : pixels.length;
        String line = "[Facet] FACET_HUD_FRONT_FACE_READBACK stage=" + stage + " frame=" + frameId
                + " face=" + face + " " + width + "x" + height
                + " mean=" + (sums[0] / count) + "," + (sums[1] / count) + "," + (sums[2] / count)
                + "," + (sums[3] / count) + " nonWhite=" + sums[4] + "/" + total
                + " srcA=" + coverage[0] + "/" + total
                + " srcAPartial=" + coverage[1] + " srcAFull=" + coverage[2];
        int[] clamped = clampRect(rect, width, height);
        if (clamped != null && pixels != null) {
            long[] rectSums = channelSumsRect(pixels, width, height, clamped);
            long[] rectCoverage = alphaCoverageRect(pixels, width, height, clamped);
            int rectCount = clamped[2] * clamped[3];
            line += " rect=" + clamped[0] + "," + clamped[1] + "," + clamped[2] + "," + clamped[3]
                    + " rectMean=" + (rectSums[0] / rectCount) + "," + (rectSums[1] / rectCount)
                    + "," + (rectSums[2] / rectCount) + "," + (rectSums[3] / rectCount)
                    + " rectNonWhite=" + rectSums[4] + "/" + rectCount
                    + " rectSrcA=" + rectCoverage[0] + "/" + rectCount
                    + " rectSrcAPartial=" + rectCoverage[1] + " rectSrcAFull=" + rectCoverage[2];
        }
        return line;
    }
}
