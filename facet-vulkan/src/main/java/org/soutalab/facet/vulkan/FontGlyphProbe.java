package org.soutalab.facet.vulkan;

import java.io.File;
import java.io.FileWriter;
import java.io.IOException;
import java.io.PrintWriter;

/**
 * Single-glyph numeric separation probe for issue #1179 (q-facet-v040-1375).
 * <p>
 * The sampler/mip seat was ruled out statically (facet-fontsampler1179-1212: the atlas
 * texture's effective sampler has maxLod=0, the filter pair is GL-faithful, and the atlas
 * is packed 1:1), so the presented-frame glyph blur must come from the sampling phase:
 * glyph quad vertex positions after the GUI-scale transform, the page-to-atlas UV remap
 * in {@link FontBatch}, or a composite step after the glyph draw. This probe records, for
 * the first few atlas glyph quads a {@code FontBatch} run appends, everything needed to
 * separate those three numerically in one leg:
 * <ul>
 *   <li>(a) each vertex position as submitted, its clip/NDC position under the run's
 *       projection/model-view pair, and its device-pixel position (when the framebuffer
 *       size token is given);</li>
 *   <li>(b) each vertex UV before and after the atlas remap;</li>
 *   <li>(c) the glyph's texel rectangle in the atlas (when the atlas size token is
 *       given), which is the crop to take from the mirror level-0 readback PNG the
 *       existing {@code facet.vulkan.mirrorDump} gate writes for the same atlas texture
 *       in the same leg;</li>
 *   <li>(d) the device-pixel rectangle above, which is the crop to take from the
 *       presented frame dump of the same leg.</li>
 * </ul>
 * If (a)/(b) are exact (integer device pixels, texel-aligned UVs) while (d) is blurred
 * against a sharp (c), the seat is the composite step; a fractional device-pixel phase in
 * (a) or a half-texel offset in (b)/(c) names its own seat instead.
 * <p>
 * Arming follows the probes-token rule (a bare {@code -Dfacet.fontGlyphProbe} does not
 * exist and would not fire): the tokens live inside {@code -Dfacet.debug.probes}:
 * {@code facet.fontGlyphProbe=<output dir>} (required),
 * {@code facet.fontGlyphProbe.limit=<n>} (default 8 quads),
 * {@code facet.fontGlyphProbe.fb=<W>x<H>} (framebuffer size for device pixels),
 * {@code facet.fontGlyphProbe.atlas=<W>x<H>} (atlas size for the texel crop).
 * Both staging files (relauncher args and validation-command.json) must carry the same
 * {@code facet.debug.probes} value, per the leg protocol. Off unless armed: the only
 * cost on the append path is one boolean read.
 * <p>
 * Issue #1724 second-generation extensions (facet-1724verdict-1218 PREREG): the first
 * two-pass leg could not decide the seat because (a) the shared capture limit let the
 * FONT_RUN route consume every slot before any DIRECT record, (b) no record carried the
 * glyph colour, so a captured quad could not be attributed to the yellow foreground or
 * the dark shadow pass, (c) every leg appended to one fixed file, so rows from an older
 * probe generation leaked into the evidence, and (d) no record carried a frame or tick,
 * so captures could not be placed inside the splash pulse cycle. Accordingly: the limit
 * now applies <em>per route</em>, every record carries {@code color=} (the run colour on
 * the FONT_RUN route, the capture's current colour on the DIRECT route) and
 * {@code tickMs=} (monotonic milliseconds since the probe class loaded), and the output
 * file is unique per JVM run — {@code font-glyph-probe-<runId>.tsv}, where {@code runId}
 * is the {@code facet.fontGlyphProbe.runId=<id>} token when staged and the probe class's
 * load time in epoch milliseconds otherwise. The unique file is created (truncating any
 * same-named leftover) by the first capture of the run, never appended to blindly.
 */
public final class FontGlyphProbe {

    /**
     * Issue #1724 two-pass attribution (facet-1724audit-1218 PREREG): the splash shadow is
     * submitted directly while the foreground glyphs close as one coalesced FontBatch run, so
     * every capture now names which of the two routes it was taken on. {@code FONT_RUN} is the
     * coalesced run's append (the existing {@link FontBatch} hook); {@code DIRECT} is the
     * capture side of {@code FacetFontGlyphCapture} - recorded when a quad enters the buffered
     * segment ({@code bufferQuad} for the fast paths and the buffered branch of {@code submit()})
     * as well as on the per-glyph fallback submission. The buffered-path hook is what makes
     * DIRECT reachable for ordinary glyphs (the #1724 legv2 instrument defect: the original hook
     * sat after the buffered branch's return and never fired there).
     */
    public enum Route {
        FONT_RUN,
        DIRECT
    }

    /**
     * The capture sub-path a glyph actually took, as attributed by the forge-side capture at
     * glyph entry: {@code ATLAS} (whole-atlas fast path), {@code SHEET} (default-page fast
     * path), {@code UNICODE} (unicode-page-0 fast path), {@code WINDOW} (the verbatim window
     * path). The atlas fast path's glyph-width formula differs from the sheet path's, so a
     * route split between the shadow and foreground passes is exactly the divergence the
     * #1724 phase leg has to see; {@code UNKNOWN} is an unattributed glyph.
     */
    public enum GlyphPath {
        ATLAS,
        SHEET,
        UNICODE,
        WINDOW,
        UNKNOWN
    }

    private static final ThreadLocal<GlyphPath> CURRENT_PATH = new ThreadLocal<>();

    /** Attributes the glyphs captured from here on (this thread) to one capture sub-path. */
    public static void noteGlyphPath(GlyphPath path) {
        if (path == null) {
            CURRENT_PATH.remove();
        } else {
            CURRENT_PATH.set(path);
        }
    }

    /** The sub-path the current thread's glyphs were last attributed to, or {@code UNKNOWN}. */
    public static GlyphPath currentGlyphPath() {
        GlyphPath path = CURRENT_PATH.get();
        return path == null ? GlyphPath.UNKNOWN : path;
    }

    private static final String DIR = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.fontGlyphProbe");
    private static final boolean ARMED = DIR != null && !DIR.isEmpty();
    private static final int LIMIT = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.fontGlyphProbe.limit", 8);
    private static final int[] FB = parseSize(
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.fontGlyphProbe.fb"));
    private static final int[] ATLAS = parseSize(
            org.soutalab.facet.core.FacetDebugFlags.probeString("facet.fontGlyphProbe.atlas"));
    private static final String RUN_ID = org.soutalab.facet.core.FacetDebugFlags.probeString("facet.fontGlyphProbe.runId");
    private static final long LOAD_MILLIS = System.currentTimeMillis();
    private static final long LOAD_NANOS = System.nanoTime();

    /** Captures taken per route; the limit applies per route so neither pass can starve the other. */
    private static final int[] CAPTURED_BY_ROUTE = new int[Route.values().length];
    private static int captured;
    /** Whether this run's unique output file has been created (truncated) by a first capture. */
    private static boolean fileStarted;

    private FontGlyphProbe() {
    }

    public static boolean armed() {
        return ARMED;
    }

    /**
     * The output file name for one probe run: unique per run so a later leg can never
     * append into an earlier leg's evidence. A staged {@code runId} wins; otherwise the
     * probe class's load time keeps two JVM runs apart.
     */
    static String outputFileName(String runId, long loadMillis) {
        String id = runId == null || asciiTrim(runId).isEmpty() ? Long.toString(loadMillis) : asciiTrim(runId);
        return "font-glyph-probe-" + id + ".tsv";
    }

    /** Whether a route that already holds {@code routeCaptured} records may take one more under {@code limit}. */
    static boolean withinRouteLimit(int routeCaptured, int limit) {
        return routeCaptured < limit;
    }

    /** The {@code color=} field value: the quad's RGBA in submission order, components in [0, 1]. */
    static String formatColor(float red, float green, float blue, float alpha) {
        return red + "," + green + "," + blue + "," + alpha;
    }

    /** Monotonic milliseconds since the probe class loaded — the tick a leg phases captures by. */
    static long tickMillis() {
        return (System.nanoTime() - LOAD_NANOS) / 1_000_000L;
    }

    /** Parses a {@code WxH} size token, or returns {@code null} when absent/malformed. */
    static int[] parseSize(String token) {
        if (token == null) {
            return null;
        }
        int x = token.indexOf('x');
        if (x <= 0 || x == token.length() - 1) {
            return null;
        }
        try {
            int w = parseAsciiInt(asciiTrim(token.substring(0, x)));
            int h = parseAsciiInt(asciiTrim(token.substring(x + 1)));
            return w > 0 && h > 0 ? new int[]{w, h} : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * Parses an ASCII decimal token. {@code Integer.parseInt} alone also
     * accepts Unicode digits ({@code Character.digit}: fullwidth,
     * Arabic-Indic, Devanagari), so a garbled {@code WxH} extent seated as
     * the canonical framebuffer/atlas size instead of refusing like a
     * control-padded extent; token digits are ASCII, like the token
     * whitespace below. The optional ASCII sign and leading zeros parse
     * as before, and overflow still throws into the not-a-number catch.
     */
    private static int parseAsciiInt(String value) {
        int start = value.startsWith("+") || value.startsWith("-") ? 1 : 0;
        if (start == value.length()) {
            throw new NumberFormatException(value);
        }
        for (int i = start; i < value.length(); i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException(value);
            }
        }
        return Integer.parseInt(value);
    }

    // Token whitespace is ASCII: String.trim would also strip control
    // pads and land a control-padded size or runId as canonical.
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
        return c == ' ' || c == '\t' || c == '\r' || c == '\n' || c == '\u000b' || c == '\u000c';
    }

    /**
     * Device-pixel position of one submitted vertex: clip = P * (MV * p), NDC = clip / w,
     * then the GL viewport mapping with the framebuffer's top-left origin.
     * Returns {@code {ndcX, ndcY, deviceX, deviceY}}; device entries are NaN when no
     * framebuffer size was configured or the clip w is zero.
     */
    static float[] devicePosition(float[] projection, float[] modelView, float x, float y, float z, int[] fb) {
        float mx = modelView[0] * x + modelView[4] * y + modelView[8] * z + modelView[12];
        float my = modelView[1] * x + modelView[5] * y + modelView[9] * z + modelView[13];
        float mz = modelView[2] * x + modelView[6] * y + modelView[10] * z + modelView[14];
        float mw = modelView[3] * x + modelView[7] * y + modelView[11] * z + modelView[15];
        float cx = projection[0] * mx + projection[4] * my + projection[8] * mz + projection[12] * mw;
        float cy = projection[1] * mx + projection[5] * my + projection[9] * mz + projection[13] * mw;
        float cw = projection[3] * mx + projection[7] * my + projection[11] * mz + projection[15] * mw;
        if (cw == 0.0F) {
            return new float[]{Float.NaN, Float.NaN, Float.NaN, Float.NaN};
        }
        float ndcX = cx / cw;
        float ndcY = cy / cw;
        if (fb == null) {
            return new float[]{ndcX, ndcY, Float.NaN, Float.NaN};
        }
        return new float[]{ndcX, ndcY, (ndcX + 1.0F) * 0.5F * fb[0], (1.0F - (ndcY + 1.0F) * 0.5F) * fb[1]};
    }

    /** The atlas texel rectangle {@code {u0, v0, u1, v1}} for a UV quad, or null without an atlas size. */
    static float[] texelRect(float[] uvs, int vertexCount, int[] atlas) {
        if (atlas == null || vertexCount <= 0) {
            return null;
        }
        float uMin = Float.POSITIVE_INFINITY, uMax = Float.NEGATIVE_INFINITY;
        float vMin = Float.POSITIVE_INFINITY, vMax = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vertexCount; i++) {
            uMin = Math.min(uMin, uvs[i * 2]);
            uMax = Math.max(uMax, uvs[i * 2]);
            vMin = Math.min(vMin, uvs[i * 2 + 1]);
            vMax = Math.max(vMax, uvs[i * 2 + 1]);
        }
        return new float[]{uMin * atlas[0], vMin * atlas[1], uMax * atlas[0], vMax * atlas[1]};
    }

    /**
     * The glyph's local quad range {@code {xMin, yMin, xMax, yMax}} over the submitted
     * vertex positions (xyz per vertex), or {@code null} for an empty quad. Local means
     * pre-transform: two passes of the same string differ here only by the vanilla
     * (+1, +1) shadow offset when Facet's local geometry is faithful, which is the
     * comparison the #1724 PREREG fixes in advance.
     */
    static float[] localQuadRange(float[] positions, int vertexCount) {
        if (positions == null || vertexCount <= 0) {
            return null;
        }
        float xMin = Float.POSITIVE_INFINITY, yMin = Float.POSITIVE_INFINITY;
        float xMax = Float.NEGATIVE_INFINITY, yMax = Float.NEGATIVE_INFINITY;
        for (int i = 0; i < vertexCount; i++) {
            xMin = Math.min(xMin, positions[i * 3]);
            xMax = Math.max(xMax, positions[i * 3]);
            yMin = Math.min(yMin, positions[i * 3 + 1]);
            yMax = Math.max(yMax, positions[i * 3 + 1]);
        }
        return new float[]{xMin, yMin, xMax, yMax};
    }

    /**
     * Whether quad range {@code b} is exactly quad range {@code a} translated by
     * {@code (dx, dy)} — the PREREG's fixed pass/fail shape for a shadow/foreground pair
     * (a faithful pair matches at {@code dx = dy = 1}). Null ranges never match.
     */
    static boolean isTranslationOf(float[] a, float[] b, float dx, float dy) {
        if (a == null || b == null) {
            return false;
        }
        float eps = 1.0e-6F;
        return Math.abs(b[0] - (a[0] + dx)) <= eps && Math.abs(b[2] - (a[2] + dx)) <= eps
                && Math.abs(b[1] - (a[1] + dy)) <= eps && Math.abs(b[3] - (a[3] + dy)) <= eps;
    }

    /**
     * Records one appended glyph quad. {@code positions} is xyz per vertex as submitted,
     * {@code uvPre}/{@code uvPost} are the UVs before/after the atlas remap (the same
     * array content when the segment was not remapped). Never throws.
     */
    public static synchronized void capture(int atlasTexture, int pageTexture, float[] positions, float[] uvPre,
                                            float[] uvPost, int vertexCount, float[] projection, float[] modelView) {
        capture(Route.FONT_RUN, currentGlyphPath(), atlasTexture, pageTexture, positions, uvPre, uvPost,
                vertexCount, projection, modelView,
                Float.NaN, Float.NaN, Float.NaN, Float.NaN);
    }

    /**
     * The two-pass form of {@link #capture}: the same record, prefixed with the submission
     * route and the glyph's capture sub-path attribution, and carrying the glyph's local
     * quad range so a leg can pair the shadow (DIRECT) and foreground (FONT_RUN) records of
     * one glyph and test them against the (+1, +1) translation. Never throws.
     */
    public static synchronized void capture(Route route, GlyphPath glyphPath, int atlasTexture, int pageTexture,
                                            float[] positions, float[] uvPre, float[] uvPost, int vertexCount,
                                            float[] projection, float[] modelView) {
        capture(route, glyphPath, atlasTexture, pageTexture, positions, uvPre, uvPost, vertexCount,
                projection, modelView, Float.NaN, Float.NaN, Float.NaN, Float.NaN);
    }

    /**
     * The full record: as {@link #capture(Route, GlyphPath, int, int, float[], float[], float[], int, float[], float[])},
     * plus the quad's submitted colour ({@code red}/{@code green}/{@code blue}/{@code alpha}
     * in [0, 1]; NaN when the call site has no colour, printed verbatim) so a leg can tell
     * the splash's yellow foreground from its dark shadow, and a {@code tickMs} stamp so
     * records can be ordered inside the pulse cycle. The capture limit applies per route.
     * Never throws.
     */
    public static synchronized void capture(Route route, GlyphPath glyphPath, int atlasTexture, int pageTexture,
                                            float[] positions, float[] uvPre, float[] uvPost, int vertexCount,
                                            float[] projection, float[] modelView,
                                            float red, float green, float blue, float alpha) {
        if (!ARMED || vertexCount <= 0 || !withinRouteLimit(CAPTURED_BY_ROUTE[route.ordinal()], LIMIT)) {
            return;
        }
        CAPTURED_BY_ROUTE[route.ordinal()]++;
        captured++;
        try {
            StringBuilder line = new StringBuilder(512);
            line.append("quad=").append(captured)
                    .append("\troute=").append(route)
                    .append("\ttickMs=").append(tickMillis())
                    .append("\tcolor=").append(formatColor(red, green, blue, alpha))
                    .append("\tglyphPath=").append(glyphPath)
                    .append("\tatlasTexture=").append(atlasTexture)
                    .append("\tpageTexture=").append(pageTexture);
            float[] quad = localQuadRange(positions, vertexCount);
            if (quad != null) {
                line.append("\tlocalQuad=").append(quad[0]).append(',').append(quad[1])
                        .append(',').append(quad[2]).append(',').append(quad[3]);
            }
            for (int i = 0; i < vertexCount; i++) {
                float[] d = devicePosition(projection, modelView,
                        positions[i * 3], positions[i * 3 + 1], positions[i * 3 + 2], FB);
                line.append("\tv").append(i)
                        .append(" pos=").append(positions[i * 3]).append(',').append(positions[i * 3 + 1])
                        .append(" uvPre=").append(uvPre[i * 2]).append(',').append(uvPre[i * 2 + 1])
                        .append(" uvPost=").append(uvPost[i * 2]).append(',').append(uvPost[i * 2 + 1])
                        .append(" ndc=").append(d[0]).append(',').append(d[1])
                        .append(" devicePx=").append(d[2]).append(',').append(d[3]);
            }
            float[] rect = texelRect(uvPost, vertexCount, ATLAS);
            if (rect != null) {
                line.append("\tatlasTexelRect=").append(rect[0]).append(',').append(rect[1])
                        .append(',').append(rect[2]).append(',').append(rect[3]);
            }
            File dir = new File(DIR);
            //noinspection ResultOfMethodCallIgnored
            dir.mkdirs();
            // First capture of the run creates this run's unique file (truncating a
            // same-named leftover); later captures append to it. A fixed shared name is
            // never used: the 2158 leg's evidence was polluted by an older generation's
            // rows precisely because every run appended to one file.
            File file = new File(dir, outputFileName(RUN_ID, LOAD_MILLIS));
            try (PrintWriter out = new PrintWriter(new FileWriter(file, fileStarted))) {
                out.println(line);
            }
            fileStarted = true;
            System.out.println("[Facet] FACET_FONT_GLYPH_PROBE " + line);
        } catch (IOException | RuntimeException ignored) {
            // A diagnostic must not break the frame it measures.
        }
    }
}
