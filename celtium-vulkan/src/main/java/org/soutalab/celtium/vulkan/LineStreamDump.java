package org.soutalab.celtium.vulkan;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.celtium.core.DebugProps;

/**
 * The received-stream dump for line batches (R-134, the selection outline's diagonal):
 * one line per accepted {@code POSITION_COLOR} line batch, carrying the batch's mode,
 * vertex count and captured depth / blend / polygon-offset state beside every vertex's
 * position and raw colour bytes, read from the source block at the moment the recorder
 * appends it - that is, the stream as this renderer actually receives it, before any
 * re-expansion, transform bake or pipeline state is applied to it.
 *
 * <p>Why it exists: the selection outline's strip is byte-identical to vanilla's by
 * static reconstruction (the 18 vertices and their alpha column match the real
 * {@code RenderGlobal.drawBoundingBox} bytecode), and the presentation still differs -
 * real GL on the fixture stack does not show the strip's fade-out diagonal across the
 * targeted face, this renderer does. The static reading closes the depth side (the
 * compare-op mapping is faithful, the batch carries no polygon offset, the clip-depth
 * remap is the same formula the terrain path uses), so the remaining split is whether
 * the stream this renderer receives at run time is the stream the static reading
 * reconstructed - above all its alpha column, which no existing census reads. This
 * dump is that reading: if an armed leg's {@code mode=3 n=18} line carries the true
 * ramp (alpha 102 at the fade-in end falling to 0), the received stream is innocent
 * and the seat is in the presentation path or in the GL stack's own rasterisation;
 * any other column (constant, swapped, offset by a vertex) is the seat itself.
 *
 * <p>Armed by {@code -Dceltium.debug.lineStreamDump=true}, default off, and bounded
 * ({@link #MAX_GROUPS} batches, {@link #MAX_VERTICES} vertices per batch), so an
 * armed leg can leave it on for a whole run. The lines pass through {@code
 * CeltiumLogLimiter}'s per-tag bound (16 by default), so an armed leg must also raise
 * {@code -Dceltium.debug.logLinesPerTag} for the full budget to reach the log.
 */
public final class LineStreamDump {

    static final int MAX_GROUPS = 48;
    static final int MAX_VERTICES = 64;

    private static volatile boolean enabled = DebugProps.bool("celtium.debug.lineStreamDump");
    private static int groups;

    private LineStreamDump() {}

    public static boolean enabled() {
        return enabled;
    }

    /**
     * Notes one accepted line batch: {@code stateSummary} is the recorder's own
     * rendering of the captured state the batch was offered under (depth test / write /
     * function, blend, alpha reference, polygon offset, pre-transform), and the vertex
     * block is read from {@code vertexAddress} in the {@code POSITION_COLOR} layout
     * (3 floats, then the 4 colour bytes in memory order) at {@code vertexStride}.
     */
    public static synchronized void noteLineBatch(int drawMode, int vertexCount, int vertexStride,
                                                  long vertexAddress, String stateSummary) {
        if (!enabled || groups >= MAX_GROUPS) {
            return;
        }
        groups++;
        System.out.println("[Celtium] CELTIUM_LINE_STREAM mode=" + drawMode
                + " n=" + vertexCount + " stride=" + vertexStride + " " + stateSummary
                + " | " + formatVertices(vertexAddress, vertexStride, vertexCount));
    }

    /**
     * {@return one batch's vertices as {@code v<i>=(x,y,z,r,g,b,a)} entries}: the colour
     * bytes are the raw memory bytes at offsets 12..15, in the order the pipeline's
     * {@code R8G8B8A8_UNORM} attribute reads them, so a byte-order or packing difference
     * between the offered stream and the attribute shows up here verbatim.
     */
    static String formatVertices(long vertexAddress, int vertexStride, int vertexCount) {
        if (vertexStride < 16) {
            return "stride-too-small";
        }
        StringBuilder out = new StringBuilder();
        int shown = Math.min(vertexCount, MAX_VERTICES);
        for (int i = 0; i < shown; i++) {
            long base = vertexAddress + (long) i * vertexStride;
            if (i > 0) {
                out.append(' ');
            }
            out.append('v').append(i).append("=(")
                    .append(MemoryUtil.memGetFloat(base)).append(',')
                    .append(MemoryUtil.memGetFloat(base + 4)).append(',')
                    .append(MemoryUtil.memGetFloat(base + 8)).append(',')
                    .append(MemoryUtil.memGetByte(base + 12) & 0xFF).append(',')
                    .append(MemoryUtil.memGetByte(base + 13) & 0xFF).append(',')
                    .append(MemoryUtil.memGetByte(base + 14) & 0xFF).append(',')
                    .append(MemoryUtil.memGetByte(base + 15) & 0xFF).append(')');
        }
        if (vertexCount > shown) {
            out.append(" +").append(vertexCount - shown).append("more");
        }
        return out.toString();
    }

    // -- test seams (the flag is a process property; tests drive the state directly) --

    static synchronized void setEnabledForTest(boolean value) {
        enabled = value;
    }

    static synchronized void resetForTest() {
        groups = 0;
    }

    static synchronized int groupsForTest() {
        return groups;
    }
}
