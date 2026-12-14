package org.soutalab.facet.vulkan;

import java.nio.ByteBuffer;

import org.lwjgl.system.MemoryUtil;

/**
 * The JourneyMap draw-record read-back probe for #1608 ({@code -Dfacet.debug.probes=facet.jm.drawRecord}):
 * for every {@code POSITION_TEX} group that samples one of the JourneyMap tile textures, it reads the
 * group's draw record back as bytes - once from the push block at the draw seat (after the group's
 * viewport is issued, before its draw, beside {@link HighlightProbe#facet$probeReadBack}) and once from
 * the record slice the batch capture actually stored in the {@link InstanceDataStore} - and prints the
 * fields the white-disc discrimination turns on.
 * <p>
 * The static separation (facet-1608sep-1213) narrowed the seat to three candidates, all of which live in
 * the record bytes and nowhere else: seat A, the fog mix (the fog block at 128..159: colour, weight and
 * the params whose {@code w} is the selector, plus the model-view rows at 160..207 the fog distance is
 * computed from); seat B, the texenv combine mix (a negative {@code u_AlphaColour.x} at 112, with the
 * constant colour at 116..124 and the displaced alpha reference at 104); seat C, colour alpha decay
 * ({@code u_TexPad.x} at 96, the alpha the fragment's {@code v_Color} is built from). The captured group
 * state ({@code group.color} / {@code group.combineColor} / {@code group.fog}) is printed beside the
 * bytes, because the discrimination is exactly "the bytes the draw will read" against "the state the
 * group was accepted with": a divergence between the two columns is itself a finding.
 * <p>
 * The fog amount is not a stored field: the fragment stage derives it from the fog distance of each
 * vertex. The probe therefore also computes, for the group's first vertex, the eye-space distance and
 * the fog amount by the shaders' own formulas ({@code facetFogDistance} in
 * {@code immediate_position_tex_records.vert}, {@code facetFogAmount} in the matching fragment), so a
 * leg log line carries the pre-registered discrimination directly: fog selector non-zero with a high
 * amount is seat A, a negative {@code u_AlphaColour.x} is seat B, a colour alpha far below the captured
 * one with neither of the others is seat C.
 * <p>
 * Target selection follows the tile dump's: the GL texture names in
 * {@link Lane2ImmediateRecorder#JM_TILE_TEXTURE_NAMES} (the {@code facet.jm.tileDump=<name>} override
 * included), or - in extent mode ({@code facet.jm.tileDumpExtent=<w>x<h>}) - any texture whose level-0
 * extent matches, because GL names are assigned per run and cannot reliably name the tiles. Off by
 * default; with the probe off the draw loop pays one static boolean read per group.
 */
final class JmDrawRecordProbe {

    /** Whether the probe is armed for this run ({@code facet.jm.drawRecord} in the probes list). */
    static final boolean ENABLED = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.jm.drawRecord");

    /** How many record lines one run prints before only the match counter remains. */
    static final int PRINT_LIMIT = jmDrawRecordPrintLimit();

    /**
     * Whether the post-draw read-back is armed ({@code facet.jm.drawReadback} in the probes list):
     * the recorder reads the main target back at the first window boundary after a window in which
     * a tile group drew, so the line separates "the tile draw's own output" from everything the
     * later stages of the frame (and the present) add on top of it - the one separation the
     * record read-back cannot make, because it stops at the bytes the draw consumed.
     */
    static final boolean READBACK_ENABLED = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.jm.drawReadback");

    /** The frame the read-back fires on; a negative value means every frame (line-capped). */
    static final long READBACK_FRAME = org.soutalab.facet.core.FacetDebugFlags.probeLong("facet.jm.drawReadbackFrame", -1L).longValue();

    /**
     * Whether the post-draw read-back fires only on frames whose destination carries no live
     * present borrow ({@code facet.jm.drawReadbackOwnedOnly} in the probes list, #1608 /
     * q-facet-v040-1784): the white signature of #1608 accumulates in the owned destination
     * image, so a leg that wants the JM draw's own contribution to that exact image must not
     * spend its line cap on borrowed swapchain images. While armed, a borrowed seat leaves
     * the pending flag set, so the first later owned seat still names the draw's window.
     */
    static final boolean READBACK_OWNED_ONLY = org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.jm.drawReadbackOwnedOnly");

    /** How many read-back lines one run prints ({@code facet.jm.drawReadbackLimit}; {@code <= 0} means unlimited). */
    static final int READBACK_LIMIT = jmDrawReadbackLimit();

    private static int jmDrawReadbackLimit() {
        Integer value = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawReadbackLimit");
        return value != null ? value.intValue() : 4;
    }

    /** {@return whether a read-back seat may fire for a destination with this borrow state}. */
    static boolean facet$readbackGate(boolean borrowed, boolean ownedOnly) {
        return !ownedOnly || !borrowed;
    }

    /**
     * The optional read-back rectangle ({@code facet.jm.drawReadbackRectX} / {@code RectY} /
     * {@code RectW} / {@code RectH}, all four required): when set, each read-back line also carries
     * the channel means and the non-white count of that rectangle alone, so a leg can read the
     * values of one local cluster (the #1608 disc) instead of only the whole-target means the
     * full-frame line averages it away into. Null when any of the four keys is missing or the
     * extent is not positive, in which case the line is exactly the pre-rectangle line.
     * <p>
     * The rectangle is named in <b>presented-image dump coordinates</b>: origin at the dump PNG's
     * top-left corner, x to the right, y downwards - the coordinates a leg's presented-dump pixel
     * analysis (for example the disc cluster census of q-facet-v040-1738) already works in, usable
     * verbatim. The read-back pixel array is bottom-up relative to the presented dump (measured:
     * {@code flipud} of one side differs on 0 of 921,600 pixels; see {@code CopyReadSide}), so the
     * aggregation maps presented row {@code y} to array row {@code height - 1 - y}.
     */
    static final int[] READBACK_RECT = facet$readbackRect();

    /** {@return the configured read-back rectangle as {x, y, w, h} in presented coordinates, or null}. */
    static int[] facet$readbackRect() {
        Integer x = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawReadbackRectX");
        Integer y = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawReadbackRectY");
        Integer w = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawReadbackRectW");
        Integer h = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawReadbackRectH");
        if (x == null || y == null || w == null || h == null || w.intValue() <= 0 || h.intValue() <= 0) {
            return null;
        }
        return new int[] {x.intValue(), y.intValue(), w.intValue(), h.intValue()};
    }

    /**
     * {@return the rectangle clamped to the {@code width}x{@code height} target, or null when it
     * does not intersect the target at all}. The returned rectangle stays in presented coordinates.
     */
    static int[] facet$clampReadbackRect(int[] rect, int width, int height) {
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

    /**
     * {@return the per-channel sums and the non-white count of one rectangle of a read-back, as
     * {r, g, b, a, nonWhite}}. The rectangle is in presented coordinates (top-left origin, y down);
     * the pixel array is row-major bottom-up, so presented row {@code y} is array row
     * {@code height - 1 - y}. The rectangle is clamped first; an empty intersection sums to zero.
     */
    static long[] facet$channelSumsRect(int[] pixels, int width, int height, int[] rect) {
        long red = 0L;
        long green = 0L;
        long blue = 0L;
        long alpha = 0L;
        long nonWhite = 0L;
        int[] clamped = facet$clampReadbackRect(rect, width, height);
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

    /** {@return the per-channel sums and the non-white count of a read-back rectangle, as {r, g, b, a, nonWhite}}. */
    static long[] facet$channelSums(int[] pixels) {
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

    /** One post-draw read-back line: the main target's channel means right after the tile draw's window. */
    static String facet$jmReadbackLine(String seat, long frameId, int afterWindows, int[] pixels, int width, int height) {
        return facet$jmReadbackLine(seat, frameId, afterWindows, pixels, width, height, null);
    }

    /**
     * The same line with the optional rectangle section appended. The full-frame section is built
     * exactly as before, so a run without a rectangle configured prints the identical line; the
     * rectangle section names the clamped rectangle actually aggregated, in presented coordinates.
     */
    static String facet$jmReadbackLine(String seat, long frameId, int afterWindows, int[] pixels, int width,
            int height, int[] rect) {
        long[] sums = facet$channelSums(pixels);
        int count = Math.max(1, pixels == null ? 0 : pixels.length);
        String line = "[Facet] FACET_JM_DRAW_READBACK seat=" + seat + " frame=" + frameId
                + " afterWindows=" + afterWindows + " " + width + "x" + height
                + " mean=" + (sums[0] / count) + "," + (sums[1] / count) + "," + (sums[2] / count)
                + "," + (sums[3] / count) + " nonWhite=" + sums[4] + "/" + (pixels == null ? 0 : pixels.length);
        int[] clamped = facet$clampReadbackRect(rect, width, height);
        if (clamped != null && pixels != null) {
            long[] rectSums = facet$channelSumsRect(pixels, width, height, clamped);
            int rectCount = clamped[2] * clamped[3];
            line += " rect=" + clamped[0] + "," + clamped[1] + "," + clamped[2] + "," + clamped[3]
                    + " rectMean=" + (rectSums[0] / rectCount) + "," + (rectSums[1] / rectCount)
                    + "," + (rectSums[2] / rectCount) + "," + (rectSums[3] / rectCount)
                    + " rectNonWhite=" + rectSums[4] + "/" + rectCount;
        }
        return line;
    }

    private static int jmDrawRecordPrintLimit() {
        Integer value = org.soutalab.facet.core.FacetDebugFlags.probeInt("facet.jm.drawRecordLimit");
        return value != null && value.intValue() > 0 ? value.intValue() : 256;
    }

    /** Groups the probe matched, printed or not: the population the printed lines sample. */
    long matched;
    /** Record lines printed so far, across both seats. */
    long printed;
    /** Extent-mode verdicts by GL texture name, so the level-0 lookup runs once per name. */
    private final java.util.HashMap<Integer, Boolean> extentVerdicts = new java.util.HashMap<Integer, Boolean>();

    /** {@return whether a group is one of the probe's targets: POSITION_TEX sampling a JM tile texture}. */
    boolean facet$jmDrawRecordTarget(ImmediateGroup group) {
        if (group == null || group.formatId != VulkanImmediateFormats.POSITION_TEX) {
            return false;
        }
        return facet$jmTextureTarget(group.texture, Lane2ImmediateRecorder.JM_TILE_TEXTURE_NAMES)
                || this.extentVerdicts.computeIfAbsent(Integer.valueOf(group.texture),
                        name -> Boolean.valueOf(jmExtentTarget(name.intValue()))).booleanValue();
    }

    /** The name half of the target test, pure: the texture is one of the named tile textures. */
    static boolean facet$jmTextureTarget(int texture, int[] names) {
        if (names == null) {
            return false;
        }
        for (int name : names) {
            if (name == texture) {
                return true;
            }
        }
        return false;
    }

    /** The extent half: the texture's level-0 extent is the tile dump's selected extent. */
    private static boolean jmExtentTarget(int texture) {
        if (Lane2ImmediateRecorder.JM_TILE_DUMP_EXTENT == null || texture <= 0) {
            return false;
        }
        int width = VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0,
                org.lwjgl.opengl.GL11.GL_TEXTURE_WIDTH);
        int height = VulkanTextureRegistry.captureStore().textureLevelParameter(texture, 0,
                org.lwjgl.opengl.GL11.GL_TEXTURE_HEIGHT);
        return Lane2ImmediateRecorder.jmExtentMatches(new int[] {width, height});
    }

    /**
     * The draw-seat half: reads the group's record fields out of the push block the draw is about to
     * consume (the batch route copies these bytes verbatim into the record slice; the direct route
     * pushes them as push constants). Called after the group's viewport is issued and before its draw,
     * at the same seat as the highlight probe's read-back.
     */
    void facet$jmDrawRecordPush(ImmediateGroup group, VulkanDynamicMesh mesh, PreparedImmediate prepared,
            ByteBuffer push, long frameId) {
        if (!ENABLED || push == null || push.capacity() < 208 || !facet$jmDrawRecordTarget(group)) {
            return;
        }
        this.matched++;
        if (this.printed >= PRINT_LIMIT) {
            return;
        }
        this.printed++;
        float[] fields = facet$snapshot(push);
        System.out.println(facet$jmDrawRecordLine("push", frameId, -1, group,
                facet$blendDescribe(prepared == null ? null : prepared.pipeline), fields,
                facet$firstVertexFog(group, mesh, fields)));
    }

    /**
     * The stored-record half: reads the same fields back out of the record slice the batch capture
     * stored for this group, at the address the descriptor's dynamic offset will name. This is the
     * byte string the vertex stage will actually fetch for a captured group, so a line here that
     * disagrees with the push-seat line names the store, not the writer.
     */
    void facet$jmDrawRecordSlice(ImmediateGroup group, int recordIndex, long recordAddress,
            Object pipeline, long frameId) {
        if (!ENABLED || recordAddress == 0L || recordIndex < 0 || !facet$jmDrawRecordTarget(group)) {
            return;
        }
        if (this.printed >= PRINT_LIMIT) {
            return;
        }
        this.printed++;
        float[] fields = facet$snapshotAddress(recordAddress);
        System.out.println(facet$jmDrawRecordLine("record", frameId, recordIndex, group,
                facet$blendDescribe(pipeline), fields, null));
    }

    /** {@return the record's float fields, read from a push block}: offsets 0..207 as 52 floats. */
    static float[] facet$snapshot(ByteBuffer push) {
        float[] fields = new float[52];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = push.getFloat(i * 4);
        }
        return fields;
    }

    /** {@return the record's float fields, read from a stored record slice's native address}. */
    static float[] facet$snapshotAddress(long recordAddress) {
        float[] fields = new float[52];
        for (int i = 0; i < fields.length; i++) {
            fields[i] = MemoryUtil.memGetFloat(recordAddress + (long) i * 4L);
        }
        return fields;
    }

    /**
     * The eye-space fog distance of one vertex under the record's fog rows, by the vertex shader's own
     * formula: {@code abs(eye.z)} when the selector's radial bit pair says so, else the eye length.
     */
    static float facet$fogDistance(float[] fields, float x, float y, float z) {
        double eyeX = (double) fields[40] * x + (double) fields[41] * y + (double) fields[42] * z + fields[43];
        double eyeY = (double) fields[44] * x + (double) fields[45] * y + (double) fields[46] * z + fields[47];
        double eyeZ = (double) fields[48] * x + (double) fields[49] * y + (double) fields[50] * z + fields[51];
        int selector = (int) (fields[39] + 0.5f);
        return (selector >> 3) == 2 ? (float) Math.abs(eyeZ)
                : (float) Math.sqrt(eyeX * eyeX + eyeY * eyeY + eyeZ * eyeZ);
    }

    /**
     * The fragment stage's fog amount for one distance, by {@code facetFogAmount}'s own formula:
     * mode 0 is no fog, modes 1 and 2 are the exponential ramps over density, every other mode is the
     * linear ramp over start/end, and the result is scaled by the fog colour's weight (its alpha slot).
     */
    static float facet$fogAmount(float[] fields, float distance) {
        int mode = (int) (fields[39] + 0.5f) & 7;
        if (mode == 0) {
            return 0.0f;
        }
        double weight;
        if (mode == 1) {
            double s = (double) distance * fields[36];
            weight = Math.exp(-(s * s));
        } else if (mode == 2) {
            weight = Math.exp(-((double) distance * fields[36]));
        } else {
            double span = Math.max((double) fields[38] - fields[37], 0.000001);
            weight = ((double) fields[38] - distance) / span;
        }
        weight = Math.max(0.0, Math.min(1.0, weight));
        return (float) ((1.0 - weight) * fields[35]);
    }

    /** The first vertex's {distance, amount} pair, or null when the mesh carries no readable vertex. */
    private static float[] facet$firstVertexFog(ImmediateGroup group, VulkanDynamicMesh mesh, float[] fields) {
        if (mesh == null || mesh.vertexAddress() == 0L || mesh.layout() == null || mesh.vertexCount() <= 0) {
            return null;
        }
        long base = mesh.vertexAddress() + mesh.layout().position;
        float x = MemoryUtil.memGetFloat(base);
        float y = MemoryUtil.memGetFloat(base + 4L);
        float z = MemoryUtil.memGetFloat(base + 8L);
        float distance = facet$fogDistance(fields, x, y, z);
        return new float[] {distance, facet$fogAmount(fields, distance)};
    }

    /** {@return the blend state the group's prepared pipeline baked, as one comparable string}. */
    static String facet$blendDescribe(Object pipeline) {
        if (pipeline instanceof VulkanImmediateTextureRecordsPipeline texture) {
            VulkanColorBlendState blend = texture.facet$colorBlend();
            return blend == null ? "texture/noBlendState" : "texture/" + blend.describe();
        }
        if (pipeline instanceof VulkanImmediateColourRecordsPipeline colour) {
            VulkanColorBlendState blend = colour.facet$colorBlend();
            return blend == null ? "colour/noBlendState" : "colour/" + blend.describe();
        }
        return pipeline == null ? "none" : pipeline.getClass().getSimpleName();
    }

    /**
     * One read-back line. Field indices are the record layout's own: TexPad at floats 24..27
     * (bytes 96..111; x is the colour alpha, z the alpha reference a combine marker displaced),
     * AlphaColour at 28..31 (112..127; x is the alpha reference or, negated, the combine marker),
     * fog colour at 32..35 (128..143; w is the mix weight) and fog params at 36..39 (144..159;
     * density, start, end, selector). The seat hints apply the pre-registered discrimination of
     * q-facet-v040-1712 to the bytes alone: A when the fog is armed and the first vertex's amount
     * reaches one half, B when the combine marker is present.
     */
    static String facet$jmDrawRecordLine(String route, long frameId, int recordIndex, ImmediateGroup group,
            String blend, float[] f, float[] firstVertexFog) {
        boolean combine = f[28] < 0.0f;
        boolean fogArmed = (int) (f[39] + 0.5f) != 0;
        boolean hintA = fogArmed && firstVertexFog != null && firstVertexFog[1] >= 0.5f;
        StringBuilder line = new StringBuilder("[Facet] FACET_JM_DRAW_RECORD route=").append(route);
        line.append(" frame=").append(frameId);
        if (recordIndex >= 0) {
            line.append(" rec=").append(recordIndex);
        }
        line.append(" fmt=").append(group.formatId)
                .append(" tex=").append(group.texture)
                .append(" batches=").append(group.batches)
                .append(" blendSrc=").append(group.blendSrc)
                .append(" blendDst=").append(group.blendDst)
                .append(" blend=").append(blend)
                .append(" texPad=[").append(f[24]).append(',').append(f[25]).append(',')
                .append(f[26]).append(',').append(f[27]).append(']')
                .append(" colorAlpha=").append(f[24])
                .append(" alphaColour=[").append(f[28]).append(',').append(f[29]).append(',')
                .append(f[30]).append(',').append(f[31]).append(']')
                .append(" combine=").append(combine ? 1 : 0)
                .append(" fogColour=[").append(f[32]).append(',').append(f[33]).append(',')
                .append(f[34]).append(',').append(f[35]).append(']')
                .append(" fogParams=[density=").append(f[36]).append(",start=").append(f[37])
                .append(",end=").append(f[38]).append(",selector=").append(f[39]).append(']')
                .append(" fogArmed=").append(fogArmed ? 1 : 0);
        if (firstVertexFog != null) {
            line.append(" fogDist0=").append(firstVertexFog[0])
                    .append(" fogAmount0=").append(firstVertexFog[1]);
        }
        line.append(" hintA=").append(hintA ? 1 : 0)
                .append(" hintB=").append(combine ? 1 : 0)
                .append(" capColor=").append(group.color == null ? "null"
                        : java.util.Arrays.toString(group.color))
                .append(" capCombine=").append(group.combineColor == null ? "null"
                        : java.util.Arrays.toString(group.combineColor))
                .append(" capFog=").append(group.fog == null ? "null"
                        : java.util.Arrays.toString(group.fog));
        return line.toString();
    }
}
