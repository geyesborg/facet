package org.soutalab.facet.vulkan;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;

/**
 * R-118's discrimination instrument: a debug-gated census of the draws whose screen-space
 * bounding box crosses one configured rectangle, built to name the single draw that paints
 * the diagonal black streak on JEI / Pixelmon creative-inventory screens (measured extent
 * about (577,9) to (524,199), which is why the default rectangle is x 520..585, y 5..205 in
 * screenshot pixels).
 * <p>
 * The static hunt (record PROMPT15-SEATS) refuted the line-widening and strip-conversion
 * candidates and left a candidate it could not seat: one late GUI-pass draw with a broken
 * vertex, a non-planar quad or a degenerate triangle sampling black. The source draw is not
 * statically identifiable because the tree had no per-draw census keyed on screen position -
 * the group-bounds diagnostic ({@code facet.vulkan.groupBounds}) reports a capped sample of
 * groups by format, not every group crossing a place. This census is the missing instrument:
 * while enabled it examines every accepted immediate group and every accepted direct-GL
 * (Lane 3) draw, and prints one {@code FACET_GUI_DRAW_CENSUS} line per draw whose projected
 * bounds intersect the rectangle, carrying (lane, drawMode, formatId, vertexCount, textureId,
 * depthTest, caller stack) - the exact tuple the seat analysis names as the discriminating
 * observation.
 * <p>
 * Seats:
 * <ul>
 *   <li><b>lane2</b> - the immediate accept path, noted from
 *       {@code Lane2ImmediateRecorder.closeCurrentImmediateGroupBody} beside the group-bounds
 *       hook. The bounds are computed with the same originals the bounds diagnostic reads:
 *       the group's own vertex memory at {@code mesh.vertexAddress()} under the mesh layout's
 *       stride and position offset, transformed by the group's stored projection x modelView,
 *       and mapped to pixels through the group's own captured viewport. The caller stack is
 *       captured where the group was created (the offer that opened it), not where it closed,
 *       so it names the drawing caller rather than the state change that happened to close
 *       the batch. A group is one accepted batch: consecutive offers the accept path merged
 *       share one line, with {@code batches} saying how many offers it holds.</li>
 *   <li><b>lane2q</b> - groups that bypass the accept path and enter through
 *       {@code facet$queueImmediateGroup} (the native framebuffer compositor and the model
 *       replay paths). Same bounds computation; the stack is the queueing stack.</li>
 *   <li><b>lane3</b> - {@code VulkanDirectGlSink.submitDraw}, noted once per accepted draw
 *       (after the pipeline exists, before the direct/held split, so held draws count once).
 *       A Lane 3 draw's transform lives inside the guest's own shader, so no screen bounds
 *       exist at the sink: these draws are recorded with {@code bbox=unknown(guestTransform)}
 *       rather than skipped, and the leg reads them by elimination - if no lane2 group
 *       crosses the rectangle in the streak's frame but the streak is on screen, the frame's
 *       lane3 lines are the suspect pool.</li>
 * </ul>
 * A lane2 group whose bounds cannot be computed either (no readable vertex memory, or every
 * vertex behind the camera, or no captured viewport) is likewise recorded with
 * {@code bbox=unknown(<reason>)} instead of being dropped silently.
 * <p>
 * Output discipline: one line per recorded draw on stdout under the {@code [Facet]} prefix,
 * like every other census, plus one {@code FACET_GUI_DRAW_CENSUS_FRAME} summary line per
 * frame (emitted when the next frame's first note arrives) carrying hits / printed /
 * suppressed / unknown counts, so a capped frame still states its totals. The per-frame cap
 * ({@code facet.debug.guiDrawCensusMaxPerFrame}, default 64) is shared by all lanes and by
 * unknown-bounds records: a pathological screen cannot flood the log, and suppression is
 * counted, never silent. A leg reading these lines passes
 * {@code -Dfacet.debug.logLinesPerTag=100000} as usual.
 * <p>
 * Switches: {@code -Dfacet.debug.guiDrawCensus=true} (default off),
 * {@code -Dfacet.debug.guiDrawCensusRect=x0,y0,x1,y1} in screenshot pixels (default
 * {@code 520,5,585,205}), {@code -Dfacet.debug.guiDrawCensusMaxPerFrame=<n>} (default 64).
 * <p>
 * The parts dump ({@code -Dfacet.debug.guiDrawCensusParts=true}, default off) answers the
 * one question the group line cannot: a group is an aggregate over every offer the accept
 * path merged, so its bounds can name a caller but not the individual primitive inside it.
 * For a group whose bounds cross the rectangle and whose mode assembles independent
 * primitives ({@code QUADS} in fours, {@code TRIANGLES} in threes), the dump re-projects
 * each primitive on its own and prints one {@code FACET_GUI_DRAW_CENSUS_PART} line per
 * primitive that crosses the rectangle, carrying the corners in submission order (pixel
 * position and, when the vertex layout carries one, the UV). A clean textured rectangle
 * reads as four axis-aligned corners; a skewed, bowtied or displaced primitive - the
 * candidate-C shape - reads directly off its corner list. At most
 * {@code facet.debug.guiDrawCensusMaxParts} part lines print per group (default 32); a
 * group with more crossing primitives states the truncation on its own line rather than
 * dropping them silently. {@code TRIANGLE_STRIP} and {@code TRIANGLE_FAN} groups have no
 * independent primitives to name, so the dump instead lists the group's vertices in
 * submission order on one {@code FACET_GUI_DRAW_CENSUS_STRIP} line: a strip whose
 * vertices are all clean glyph corners reads as itself, and a displaced vertex - or two
 * distant clusters the assembly could bridge - is visible directly.
 * <p>
 * While disabled, the only cost at every seat is one read of the static-final
 * {@link #ENABLED}: the hooks are {@code if (ENABLED)} guards, the stack capture sits inside
 * the same guard at group creation, and no bounds are computed, no string is built and
 * nothing is allocated. That shape is pinned by {@code GuiDrawCensusWiringTest}.
 */
public final class GuiDrawCensus {

    /** The gate: one static-final boolean read per seat while off. */
    public static final boolean ENABLED = DebugProps.bool("facet.debug.guiDrawCensus");

    /** The watched rectangle in screenshot pixels: {minX, minY, maxX, maxY}. */
    static final int[] RECT = parseRect(org.soutalab.facet.core.FacetDebugFlags.probeString("facet.debug.guiDrawCensusRect"));

    /** Most census lines printed per frame, all lanes and unknown-bounds records together. */
    static final int MAX_PER_FRAME =
            Math.max(1, org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.debug.guiDrawCensusMaxPerFrame", 64).intValue());

    /** Whether crossing groups also dump their individual primitives (quads / triangles). */
    static final boolean PARTS_DUMP =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.guiDrawCensusParts", false);

    /** Most part lines printed per group by the parts dump. */
    static final int MAX_PARTS_PER_GROUP =
            Math.max(1, org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.debug.guiDrawCensusMaxParts", 32).intValue());

    /** Caller-stack frames kept per record, after the instrument's own plumbing is trimmed. */
    private static final int STACK_FRAMES = 6;

    private static final FrameLedger LEDGER = new FrameLedger();

    /** The bounds accumulator of the note in flight; the seats all run on the render thread. */
    private static final Bounds BOUNDS = new Bounds();

    private GuiDrawCensus() {
    }

    static int[] parseRect(String raw) {
        int[] rect = {520, 5, 585, 205};
        if (raw != null) {
            // 'x' as well as ',': a probe value cannot carry commas (the probes
            // property itself is comma-separated), so legs spell the rect 0x0x3840x2160.
            // Bounds scan instead of split("[,x]"): no regex compile, and no
            // copied segment or trimmed copy per coordinate. Trailing
            // separators drop like split's trailing empty segments, so a
            // rect spelled with a trailing separator still lands.
            int end = raw.length();
            while (end > 0 && isRectSeparator(raw.charAt(end - 1))) {
                end--;
            }
            try {
                int count = 0;
                int start = 0;
                for (int i = 0; i <= end; i++) {
                    if (i == end || isRectSeparator(raw.charAt(i))) {
                        if (count < 4) {
                            rect[count] = parseAsciiInt(raw, start, i);
                        }
                        count++;
                        start = i + 1;
                    }
                }
                if (count != 4) {
                    rect = new int[] {520, 5, 585, 205};
                }
            } catch (NumberFormatException ignored) {
                rect = new int[] {520, 5, 585, 205};
            }
        }
        return new int[] {Math.min(rect[0], rect[2]), Math.min(rect[1], rect[3]),
                Math.max(rect[0], rect[2]), Math.max(rect[1], rect[3])};
    }

    private static boolean isRectSeparator(char c) {
        return c == ',' || c == 'x';
    }

    // Coordinate digits are ASCII: Integer.parseInt alone also accepts
    // Unicode digits (Character.digit: fullwidth, Arabic-Indic,
    // Devanagari), so a garbled rect landed as canonical instead of
    // falling back to the default like a control-padded coordinate.
    // The optional ASCII sign and leading zeros parse as before, and
    // overflow still throws into the malformed catch.
    // Parses the coordinate in value[start, end) in place, after the
    // ASCII-whitespace bounds below are applied; overflow throws into
    // the malformed catch exactly as Integer.parseInt's did, including
    // the Integer.MIN_VALUE spelling.
    private static int parseAsciiInt(String value, int start, int end) {
        // Token whitespace is ASCII: String.trim would also strip control
        // pads and land a control-padded rect coordinate as canonical.
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        boolean negative = start < end && value.charAt(start) == '-';
        if (start < end && (negative || value.charAt(start) == '+')) {
            start++;
        }
        if (start == end) {
            throw new NumberFormatException(value);
        }
        int limit = negative ? Integer.MIN_VALUE : -Integer.MAX_VALUE;
        int multmin = limit / 10;
        int result = 0;
        for (int i = start; i < end; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException(value);
            }
            int digit = c - '0';
            if (result < multmin) {
                throw new NumberFormatException(value);
            }
            result *= 10;
            if (result < limit + digit) {
                throw new NumberFormatException(value);
            }
            result -= digit;
        }
        return negative ? result : -result;
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }

    /**
     * Notes one accepted immediate group. {@code lane} is {@code "lane2"} for the accept path
     * and {@code "lane2q"} for the queueing path; {@code stack} is the caller stack captured at
     * the seat (group creation for lane2, queueing for lane2q), or null to capture here.
     * Enabled only - the caller guards on {@link #ENABLED}.
     */
    static void noteGroup(String lane, long frameId, ImmediateGroup group, String stack) {
        String summary = LEDGER.roll(frameId);
        if (summary != null) {
            System.out.println(summary);
        }
        VulkanDynamicMesh mesh = group.mesh;
        int vertices = mesh == null ? 0 : mesh.vertexCount();
        String head = " lane=" + lane
                + " mode=" + modeName(group.drawMode) + "(" + group.drawMode + ")"
                + " fmt=" + group.formatId
                + " verts=" + vertices
                + " batches=" + group.batches
                + " tex=" + group.texture
                + " depthTest=" + (group.state != null && group.state.length > 3 ? group.state[3] : -1)
                + " depthWrite=" + (group.state != null && group.state.length > 4 ? group.state[4] : -1)
                + " target=0x" + Long.toHexString(group.target);
        if (mesh == null || vertices <= 0 || mesh.vertexAddress() == 0L) {
            recordUnknown(frameId, head + " bbox=unknown(noVertexMemory)", stack);
            return;
        }
        int[] viewport = group.viewportValues;
        if (viewport == null || viewport.length < 4 || viewport[2] <= 0 || viewport[3] <= 0) {
            recordUnknown(frameId, head + " bbox=unknown(noViewport)", stack);
            return;
        }
        float[] mvp = new float[16];
        multiply(group.projection, group.modelView, mvp);
        BOUNDS.reset(mvp);
        VulkanDynamicMesh.Layout layout = mesh.layout();
        int stride = layout != null ? layout.stride : VulkanImmediateColourRecordsPipeline.VERTEX_BYTES;
        int position = layout != null ? layout.position : 0;
        long base = mesh.vertexAddress();
        for (int vertex = 0; vertex < vertices; vertex++) {
            long offset = base + (long) vertex * stride + position;
            BOUNDS.add(MemoryUtil.memGetFloat(offset), MemoryUtil.memGetFloat(offset + 4),
                    MemoryUtil.memGetFloat(offset + 8));
        }
        if (!BOUNDS.anyInFront()) {
            recordUnknown(frameId, head + " bbox=unknown(allBehind)", stack);
            return;
        }
        if (!BOUNDS.intersects(viewport, RECT)) {
            return;
        }
        float[] px = BOUNDS.pixelBounds(viewport);
        float[] ndc = BOUNDS.ndcBounds();
        LEDGER.noteHit();
        if (LEDGER.admit(MAX_PER_FRAME)) {
            int seq = LEDGER.hits();
            System.out.println("[Facet] FACET_GUI_DRAW_CENSUS frame=" + frameId
                    + " seq=" + seq
                    + head
                    + " bboxPx=[" + Math.round(px[0]) + "," + Math.round(px[1]) + ".."
                    + Math.round(px[2]) + "," + Math.round(px[3]) + "]"
                    + " ndc=[" + round2(ndc[0]) + "," + round2(ndc[1]) + ".."
                    + round2(ndc[2]) + "," + round2(ndc[3]) + "]"
                    + " vp=" + viewport[0] + "," + viewport[1] + " " + viewport[2] + "x" + viewport[3]
                    + " stack=" + (stack != null ? stack : callerStack()));
            if (PARTS_DUMP) {
                dumpParts(frameId, seq, group, mesh, mvp, viewport);
            }
        }
    }

    /**
     * The parts dump: re-projects one crossing group's vertices primitive by primitive
     * (fours for {@code QUADS}, threes for {@code TRIANGLES}; strips and fans, whose
     * primitives share vertices, list their vertices in order instead) and
     * prints each primitive whose own bounds cross the rectangle. Corners print in
     * submission order, so a displaced or reordered corner is visible as itself, not
     * averaged into the group's bounds. A primitive with a corner at or behind the camera
     * is skipped - the GUI pass has no such primitive in practice, and a clipped shape
     * cannot be named from its unclipped corners.
     */
    private static void dumpParts(long frameId, int seq, ImmediateGroup group, VulkanDynamicMesh mesh,
            float[] mvp, int[] viewport) {
        int chunk;
        if (group.drawMode == org.lwjgl.opengl.GL11.GL_QUADS) {
            chunk = 4;
        } else if (group.drawMode == org.lwjgl.opengl.GL11.GL_TRIANGLES) {
            chunk = 3;
        } else if (group.drawMode == org.lwjgl.opengl.GL11.GL_TRIANGLE_STRIP
                || group.drawMode == org.lwjgl.opengl.GL11.GL_TRIANGLE_FAN) {
            dumpStripVertices(frameId, seq, group, mesh, mvp, viewport);
            return;
        } else {
            return;
        }
        int vertices = mesh.vertexCount();
        VulkanDynamicMesh.Layout layout = mesh.layout();
        int stride = layout != null ? layout.stride : VulkanImmediateColourRecordsPipeline.VERTEX_BYTES;
        int position = layout != null ? layout.position : 0;
        int uv = layout != null ? layout.uv : -1;
        long base = mesh.vertexAddress();
        Bounds proj = new Bounds();
        proj.reset(mvp);
        int parts = vertices / chunk;
        int intersecting = 0;
        int printed = 0;
        for (int part = 0; part < parts; part++) {
            float[][] cornersPx = new float[chunk][];
            float[][] cornersUv = uv >= 0 ? new float[chunk][] : null;
            boolean behind = false;
            for (int corner = 0; corner < chunk; corner++) {
                int vertex = part * chunk + corner;
                long offset = base + (long) vertex * stride + position;
                float[] ndc = proj.projectNdc(MemoryUtil.memGetFloat(offset),
                        MemoryUtil.memGetFloat(offset + 4), MemoryUtil.memGetFloat(offset + 8));
                if (ndc == null) {
                    behind = true;
                    break;
                }
                cornersPx[corner] = Bounds.ndcToPx(ndc[0], ndc[1], viewport);
                if (cornersUv != null) {
                    long uvOffset = base + (long) vertex * stride + uv;
                    cornersUv[corner] = new float[] {MemoryUtil.memGetFloat(uvOffset),
                            MemoryUtil.memGetFloat(uvOffset + 4)};
                }
            }
            if (behind) {
                continue;
            }
            float[] partBounds = partBoundsPx(cornersPx);
            if (!partIntersects(partBounds, RECT)) {
                continue;
            }
            intersecting++;
            if (printed >= MAX_PARTS_PER_GROUP) {
                continue;
            }
            printed++;
            StringBuilder line = new StringBuilder(192);
            line.append("[Facet] FACET_GUI_DRAW_CENSUS_PART frame=").append(frameId)
                    .append(" seq=").append(seq)
                    .append(" part=").append(part)
                    .append(" verts=").append(part * chunk).append("..").append(part * chunk + chunk - 1)
                    .append(" cornersPx=");
            for (int corner = 0; corner < chunk; corner++) {
                if (corner > 0) {
                    line.append(';');
                }
                line.append('(').append(Math.round(cornersPx[corner][0])).append(',')
                        .append(Math.round(cornersPx[corner][1])).append(')');
            }
            if (cornersUv != null) {
                line.append(" uv=");
                for (int corner = 0; corner < chunk; corner++) {
                    if (corner > 0) {
                        line.append(';');
                    }
                    line.append('(').append(round3(cornersUv[corner][0])).append(',')
                            .append(round3(cornersUv[corner][1])).append(')');
                }
            } else {
                line.append(" uv=none");
            }
            line.append(" bboxPx=[").append(Math.round(partBounds[0])).append(',')
                    .append(Math.round(partBounds[1])).append("..")
                    .append(Math.round(partBounds[2])).append(',')
                    .append(Math.round(partBounds[3])).append(']');
            System.out.println(line);
        }
        if (intersecting > printed) {
            System.out.println("[Facet] FACET_GUI_DRAW_CENSUS_PART frame=" + frameId
                    + " seq=" + seq
                    + " partsTruncated intersecting=" + intersecting + " printed=" + printed);
        }
    }

    /** Most vertices listed on one strip line by the parts dump. */
    private static final int MAX_STRIP_VERTICES = 128;

    /**
     * The strip/fan form of the parts dump: every vertex of the group in submission
     * order, projected. A strip's fault, if it has one, lives either in a vertex that
     * sits away from its neighbours or in the assembly bridging two distant runs of
     * vertices; the ordered point list separates the two - clean clusters with a long
     * empty hop between them indict the assembly, a stray point indicts the vertex.
     */
    private static void dumpStripVertices(long frameId, int seq, ImmediateGroup group, VulkanDynamicMesh mesh,
            float[] mvp, int[] viewport) {
        int vertices = mesh.vertexCount();
        VulkanDynamicMesh.Layout layout = mesh.layout();
        int stride = layout != null ? layout.stride : VulkanImmediateColourRecordsPipeline.VERTEX_BYTES;
        int position = layout != null ? layout.position : 0;
        long base = mesh.vertexAddress();
        Bounds proj = new Bounds();
        proj.reset(mvp);
        int listed = Math.min(vertices, MAX_STRIP_VERTICES);
        StringBuilder line = new StringBuilder(1024);
        line.append("[Facet] FACET_GUI_DRAW_CENSUS_STRIP frame=").append(frameId)
                .append(" seq=").append(seq)
                .append(" mode=").append(group.drawMode == org.lwjgl.opengl.GL11.GL_TRIANGLE_STRIP ? "STRIP" : "FAN")
                .append(" verts=").append(vertices)
                .append(" pointsPx=");
        for (int vertex = 0; vertex < listed; vertex++) {
            long offset = base + (long) vertex * stride + position;
            float[] ndc = proj.projectNdc(MemoryUtil.memGetFloat(offset),
                    MemoryUtil.memGetFloat(offset + 4), MemoryUtil.memGetFloat(offset + 8));
            if (vertex > 0) {
                line.append(';');
            }
            if (ndc == null) {
                line.append("(behind)");
            } else {
                float[] px = Bounds.ndcToPx(ndc[0], ndc[1], viewport);
                line.append('(').append(Math.round(px[0])).append(',').append(Math.round(px[1])).append(')');
            }
        }
        if (vertices > listed) {
            line.append(" stripTruncated listed=").append(listed);
        }
        System.out.println(line);
    }

    /** {minPxX, minPxY, maxPxX, maxPxY} over one primitive's projected corners. */
    static float[] partBoundsPx(float[][] cornersPx) {
        float minX = Float.MAX_VALUE;
        float minY = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (float[] corner : cornersPx) {
            minX = Math.min(minX, corner[0]);
            minY = Math.min(minY, corner[1]);
            maxX = Math.max(maxX, corner[0]);
            maxY = Math.max(maxY, corner[1]);
        }
        return new float[] {minX, minY, maxX, maxY};
    }

    /** Whether one primitive's pixel bounds ({minX, minY, maxX, maxY}) overlap {@code rect}. */
    static boolean partIntersects(float[] partBounds, int[] rect) {
        return partBounds[0] <= rect[2] && partBounds[2] >= rect[0]
                && partBounds[1] <= rect[3] && partBounds[3] >= rect[1];
    }

    /**
     * Notes one accepted Lane 3 draw. The guest shader owns the transform, so no screen
     * bounds exist at this seat: the record is unconditional (while enabled) and carries
     * {@code bbox=unknown(guestTransform)}. Enabled only - the caller guards on
     * {@link #ENABLED}.
     */
    static void noteLane3Draw(DirectGlDrawState state, VertexBindingSpan vertices, DrawCommand draw) {
        LEDGER.noteHit();
        LEDGER.noteUnknown();
        if (LEDGER.admit(MAX_PER_FRAME)) {
            int drawn = draw.indexed() ? draw.indexCount() : draw.vertexCount();
            long frame = LEDGER.currentFrame() == Long.MIN_VALUE ? -1L : LEDGER.currentFrame();
            System.out.println("[Facet] FACET_GUI_DRAW_CENSUS frame=" + frame
                    + " seq=" + LEDGER.hits()
                    + " lane=lane3"
                    + " mode=" + state.topology()
                    + " fmt=-1"
                    + " verts=" + drawn
                    + " spanVerts=" + (vertices == null ? -1 : vertices.vertexCount())
                    + " tex=-1"
                    + " depthTest=" + (state.renderState().depthTestEnabled() ? 1 : 0)
                    + " target=" + state.renderTargetId()
                    + " bbox=unknown(guestTransform)"
                    + " stack=" + callerStack());
        }
    }

    private static void recordUnknown(long frameId, String body, String stack) {
        LEDGER.noteHit();
        LEDGER.noteUnknown();
        if (LEDGER.admit(MAX_PER_FRAME)) {
            System.out.println("[Facet] FACET_GUI_DRAW_CENSUS frame=" + frameId
                    + " seq=" + LEDGER.hits()
                    + body
                    + " stack=" + (stack != null ? stack : callerStack()));
        }
    }

    /** Column-major {@code out = projection x modelView}, the group-bounds diagnostic's own order. */
    private static void multiply(float[] projection, float[] modelView, float[] out) {
        for (int column = 0; column < 4; column++) {
            for (int row = 0; row < 4; row++) {
                float sum = 0.0f;
                for (int k = 0; k < 4; k++) {
                    sum += projection[k * 4 + row] * modelView[column * 4 + k];
                }
                out[column * 4 + row] = sum;
            }
        }
    }

    private static String round2(float value) {
        return Float.toString(Math.round(value * 100.0f) / 100.0f);
    }

    private static String round3(float value) {
        return Float.toString(Math.round(value * 1000.0f) / 1000.0f);
    }

    static String modeName(int glMode) {
        switch (glMode) {
            case org.lwjgl.opengl.GL11.GL_POINTS: return "POINTS";
            case org.lwjgl.opengl.GL11.GL_LINES: return "LINES";
            case org.lwjgl.opengl.GL11.GL_LINE_LOOP: return "LINE_LOOP";
            case org.lwjgl.opengl.GL11.GL_LINE_STRIP: return "LINE_STRIP";
            case org.lwjgl.opengl.GL11.GL_TRIANGLES: return "TRIANGLES";
            case org.lwjgl.opengl.GL11.GL_TRIANGLE_STRIP: return "TRIANGLE_STRIP";
            case org.lwjgl.opengl.GL11.GL_TRIANGLE_FAN: return "TRIANGLE_FAN";
            case org.lwjgl.opengl.GL11.GL_QUADS: return "QUADS";
            case org.lwjgl.opengl.GL11.GL_QUAD_STRIP: return "QUAD_STRIP";
            case org.lwjgl.opengl.GL11.GL_POLYGON: return "POLYGON";
            default: return "MODE_" + glMode;
        }
    }

    /**
     * The caller stack for a record: up to {@link #STACK_FRAMES} frames once the instrument's
     * own plumbing (this class and the three seat classes) is trimmed, so the first frame
     * names the code that drew - a mod, the GLSM hooks or the game's own GUI machinery.
     */
    static String callerStack() {
        StackTraceElement[] trace = Thread.currentThread().getStackTrace();
        StringBuilder text = new StringBuilder(192);
        int kept = 0;
        for (int i = 1; i < trace.length && kept < STACK_FRAMES; i++) {
            String className = trace[i].getClassName();
            if (className.equals("org.soutalab.facet.vulkan.GuiDrawCensus")
                    || className.equals("org.soutalab.facet.vulkan.Lane2ImmediateRecorder")
                    || className.equals("org.soutalab.facet.vulkan.VulkanDirectGlSink")
                    || className.equals("org.soutalab.facet.vulkan.ModelReplay")
                    || className.equals("org.soutalab.facet.vulkan.NativeFramebufferCompositor")) {
                continue;
            }
            if (kept > 0) {
                text.append(';');
            }
            text.append(className).append('#').append(trace[i].getMethodName());
            kept++;
        }
        return text.length() == 0 ? "none" : text.toString();
    }

    /**
     * Per-frame accounting: the frame the census currently sits on, how many records it
     * produced, how many were printed, and how many carried unknown bounds. The cap is
     * enforced through {@link #admit}: a refused record is suppressed, and the refusal is
     * itself counted so the frame summary can state it.
     */
    static final class FrameLedger {
        private long currentFrame = Long.MIN_VALUE;
        private int hits;
        private int printed;
        private int unknown;

        /**
         * Moves the census to {@code frameId}; when the frame changes and the previous frame
         * produced any record, returns its summary line, else null.
         */
        String roll(long frameId) {
            if (frameId == this.currentFrame) {
                return null;
            }
            String summary = null;
            if (this.currentFrame != Long.MIN_VALUE && this.hits > 0) {
                summary = "[Facet] FACET_GUI_DRAW_CENSUS_FRAME frame=" + this.currentFrame
                        + " hits=" + this.hits
                        + " printed=" + this.printed
                        + " suppressed=" + (this.hits - this.printed)
                        + " unknown=" + this.unknown;
            }
            this.currentFrame = frameId;
            this.hits = 0;
            this.printed = 0;
            this.unknown = 0;
            return summary;
        }

        long currentFrame() {
            return this.currentFrame;
        }

        void noteHit() {
            this.hits++;
        }

        void noteUnknown() {
            this.unknown++;
        }

        int hits() {
            return this.hits;
        }

        /** Whether one more line may print this frame; a yes is spent immediately. */
        boolean admit(int maxPerFrame) {
            if (this.printed >= maxPerFrame) {
                return false;
            }
            this.printed++;
            return true;
        }
    }

    /**
     * Projected-bounds accumulator over one draw's vertices: applies the MVP per vertex,
     * keeps the NDC bounds of the vertices in front of the camera, and answers the
     * pixel-space bounds and the rectangle test. Vertices at or behind the camera
     * ({@code w <= 0}) are counted and excluded, the group-bounds diagnostic's own rule.
     */
    static final class Bounds {
        private final float[] mvp = new float[16];
        private float minX;
        private float maxX;
        private float minY;
        private float maxY;
        private int inFront;
        private int behind;

        void reset(float[] mvp) {
            System.arraycopy(mvp, 0, this.mvp, 0, 16);
            this.minX = Float.MAX_VALUE;
            this.maxX = -Float.MAX_VALUE;
            this.minY = Float.MAX_VALUE;
            this.maxY = -Float.MAX_VALUE;
            this.inFront = 0;
            this.behind = 0;
        }

        void add(float x, float y, float z) {
            float[] ndc = projectNdc(x, y, z);
            if (ndc == null) {
                this.behind++;
                return;
            }
            this.inFront++;
            this.minX = Math.min(this.minX, ndc[0]);
            this.maxX = Math.max(this.maxX, ndc[0]);
            this.minY = Math.min(this.minY, ndc[1]);
            this.maxY = Math.max(this.maxY, ndc[1]);
        }

        /**
         * {ndcX, ndcY} of one vertex under the stored MVP, or null when the vertex sits
         * at or behind the camera ({@code w <= 0}), the accumulator's own exclusion rule.
         */
        float[] projectNdc(float x, float y, float z) {
            float cx = (this.mvp[0] * x) + (this.mvp[4] * y) + (this.mvp[8] * z) + this.mvp[12];
            float cy = (this.mvp[1] * x) + (this.mvp[5] * y) + (this.mvp[9] * z) + this.mvp[13];
            float cw = (this.mvp[3] * x) + (this.mvp[7] * y) + (this.mvp[11] * z) + this.mvp[15];
            if (cw <= 0.0f) {
                return null;
            }
            return new float[] {cx / cw, cy / cw};
        }

        /**
         * One NDC point in screenshot pixels under {@code viewport}: x maps straight,
         * y flips, the {@link #pixelBounds} convention for a single point.
         */
        static float[] ndcToPx(float ndcX, float ndcY, int[] viewport) {
            return new float[] {
                    viewport[0] + (ndcX + 1.0f) * 0.5f * viewport[2],
                    viewport[1] + (1.0f - ndcY) * 0.5f * viewport[3]};
        }

        boolean anyInFront() {
            return this.inFront > 0;
        }

        int behind() {
            return this.behind;
        }

        /** {minNdcX, minNdcY, maxNdcX, maxNdcY} over the in-front vertices. */
        float[] ndcBounds() {
            return new float[] {this.minX, this.minY, this.maxX, this.maxY};
        }

        /**
         * {minPxX, minPxY, maxPxX, maxPxY} in screenshot pixels: x maps straight from NDC,
         * y flips (NDC +1 is the top of the screen in the stored GUI projection), the
         * convention the group-bounds readings were cross-checked against.
         */
        float[] pixelBounds(int[] viewport) {
            float x0 = viewport[0] + (this.minX + 1.0f) * 0.5f * viewport[2];
            float x1 = viewport[0] + (this.maxX + 1.0f) * 0.5f * viewport[2];
            float y0 = viewport[1] + (1.0f - this.maxY) * 0.5f * viewport[3];
            float y1 = viewport[1] + (1.0f - this.minY) * 0.5f * viewport[3];
            return new float[] {x0, y0, x1, y1};
        }

        /** Whether the pixel bounds and {@code rect} ({minX, minY, maxX, maxY}) overlap. */
        boolean intersects(int[] viewport, int[] rect) {
            float[] px = pixelBounds(viewport);
            return px[0] <= rect[2] && px[2] >= rect[0] && px[1] <= rect[3] && px[3] >= rect[1];
        }
    }
}
