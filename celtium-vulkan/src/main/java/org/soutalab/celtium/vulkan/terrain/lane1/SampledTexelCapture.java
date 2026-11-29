package org.soutalab.celtium.vulkan.terrain.lane1;

import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.soutalab.celtium.core.DebugProps;

/**
 * R-125 sampling instrument (R125-SAMPLING-SEAT-HUNT-2026-11-30 section 4): the three
 * presentation-time readings the static hunt could not reach, behind the one switch
 * {@code celtium.debug.sampledTexelCapture} (default OFF).
 * <ul>
 *   <li><b>Part A - sampled-texel capture.</b> The terrain fragment stages' instrument
 *   variants (in {@link Lane1Shaders}) write, per fragment, the cell the fragment
 *   sampled as, the texel {@code texture()} actually returned and the LOD
 *   {@code textureQueryLod} computed, into a storage buffer keyed by
 *   {@code gl_FragCoord}. This class owns the buffer's geometry and packing and the
 *   pure aggregation the frontend's drain prints at the census' print seat. When the
 *   switch is off the frontend builds none of the variant machinery: the production
 *   shaders, descriptor layout and sets are byte-identical to the uninstrumented
 *   build.</li>
 *   <li><b>Part B - indirect buffer readback.</b> The draw sink's staging transform,
 *   as a pure function, so the frontend can compare the staged buffer's actual
 *   contents against the packed command array it consumed (see
 *   {@link #expectedStaged}).</li>
 *   <li><b>Part C - presented general census.</b> Lives in the section store and the
 *   section census (the general stream's presented re-read); this class is only the
 *   shared gate.</li>
 * </ul>
 * Capture geometry: entries are one {@code uvec4} per framebuffer pixel at a fixed
 * stride of {@link #STRIDE} and at most {@link #ROWS} rows; fragments outside that
 * window are not captured (the shader guards on the same constants). The entry is
 * {@code (packedCell, packedTexel, lodBits, stream)}: the cell packs
 * {@code cellU | cellV << 16}, the texel is the {@code packUnorm4x8} of the sampled
 * value, {@code lodBits} is {@code floatBitsToUint} of the computed LOD, and
 * {@code stream} is 1 for the axis stream, 2 for the general stream (0 = unwritten;
 * the frontend zero-fills the buffer at each capture frame's head).
 */
public final class SampledTexelCapture {

    /** The arming property: {@code -Dceltium.debug.sampledTexelCapture=1}. */
    public static final String PROPERTY = "celtium.debug.sampledTexelCapture";

    /** Capture window width in pixels; also the entry stride of the capture buffer. */
    public static final int STRIDE = 2048;
    /** Capture window height in pixels. */
    public static final int ROWS = 2048;
    /** Bytes per capture entry (one {@code uvec4}). */
    public static final int ENTRY_BYTES = 16;
    /** Total capture buffer bytes: one entry per pixel of the capture window. */
    public static final long BUFFER_BYTES = (long) STRIDE * ROWS * ENTRY_BYTES;
    /** The descriptor binding the capture variants write through. */
    public static final int CAPTURE_BINDING = 10;
    /** Stream marker for the axis stream's fragments. */
    public static final int STREAM_AXIS = 1;
    /** Stream marker for the general stream's fragments. */
    public static final int STREAM_GENERAL = 2;

    /** How many (cell, texel) aggregates the drain prints (the rest is counted). */
    private static final int TOP_AGGREGATES = 32;
    /** How many individual pixel records the drain prints per sampled aggregate. */
    private static final int PIXEL_SAMPLES = 8;
    /** How many of the top aggregates get individual pixel records. */
    private static final int SAMPLED_AGGREGATES = 2;

    private static final boolean ARMED = parseArmed(System.getProperty(PROPERTY));

    private SampledTexelCapture() {
    }

    /** Whether the instrument is armed (read once, at class initialisation). */
    public static boolean armed() {
        return ARMED;
    }

    /** The arming parse: {@code 1} or {@code true} (any case) arm; everything else is off. */
    public static boolean parseArmed(String raw) {
        return DebugProps.parse(raw, false);
    }

    /** Packs a cell coordinate the way the capture variants write it. */
    public static int packCell(int cellU, int cellV) {
        return (cellU & 0xFFFF) | ((cellV & 0xFFFF) << 16);
    }

    /** The cell U of a packed cell word. */
    public static int cellU(int packedCell) {
        return packedCell & 0xFFFF;
    }

    /** The cell V of a packed cell word. */
    public static int cellV(int packedCell) {
        return (packedCell >>> 16) & 0xFFFF;
    }

    /**
     * Packs a sampled texel the way GLSL {@code packUnorm4x8} does: each component is
     * rounded from {@code clamp(c) * 255}, red in the low byte, alpha in the high byte.
     */
    public static int packTexel(float r, float g, float b, float a) {
        return unorm8(r) | (unorm8(g) << 8) | (unorm8(b) << 16) | (unorm8(a) << 24);
    }

    private static int unorm8(float component) {
        float clamped = Math.max(0.0f, Math.min(1.0f, component));
        return Math.round(clamped * 255.0f);
    }

    /** Renders a packed texel as {@code #AARRGGBB}. */
    public static String texelHex(int packedTexel) {
        return String.format(Locale.ROOT, "#%02X%02X%02X%02X",
                (packedTexel >>> 24) & 0xFF, (packedTexel >>> 16) & 0xFF,
                (packedTexel >>> 8) & 0xFF, packedTexel & 0xFF);
    }

    /** The stream word's display name. */
    public static String streamName(int stream) {
        return switch (stream) {
            case STREAM_AXIS -> "axis";
            case STREAM_GENERAL -> "general";
            default -> "stream" + stream;
        };
    }

    /**
     * Part B's staging transform, transcribed from the draw sink: one packed command
     * {@code (quadCount, firstQuad, slot)} stages as the indirect record
     * {@code (quadCount, 1, firstQuad * 6, slot)} - vertex counts and first vertices
     * are in vertices, six per quad, and the instance count is always one.
     *
     * @return the four staged words {@code (vertexCount, instanceCount, firstVertex, firstInstance)}
     */
    public static int[] expectedStaged(int quadCount, int firstQuad, int slot) {
        return new int[]{quadCount, 1, firstQuad * 6, slot};
    }

    /** Whether the staged record at {@code offset} equals the packed command's transform. */
    public static boolean stagedMatches(int[] staged, int offset,
                                        int quadCount, int firstQuad, int slot) {
        int[] expected = expectedStaged(quadCount, firstQuad, slot);
        for (int i = 0; i < 4; i++) {
            if (staged[offset + i] != expected[i]) {
                return false;
            }
        }
        return true;
    }

    /** One (cell, texel) aggregate accumulated by {@link #aggregate(IntBuffer)}. */
    private static final class Aggregate {
        long count;
        float lodMin = Float.POSITIVE_INFINITY;
        float lodMax = Float.NEGATIVE_INFINITY;
        int streamMask;
    }

    /**
     * Aggregates one capture buffer (in {@link #STRIDE} x {@link #ROWS} entry order,
     * four ints per entry) into the drain's lines: a header, the top
     * {@value #TOP_AGGREGATES} (cell, texel) aggregates by pixel count with their LOD
     * range, and up to {@value #PIXEL_SAMPLES} individual pixel records for each of
     * the top {@value #SAMPLED_AGGREGATES} aggregates, so the pre-registered readings
     * (the cell at the failing pixels, the returned texel, the LOD) can be taken with
     * screen coordinates attached. Unwritten entries (stream word 0) are skipped.
     */
    public static List<String> aggregate(IntBuffer entries) {
        Map<Long, Aggregate> aggregates = new HashMap<>();
        long captured = 0L;
        int total = entries.remaining() / 4;
        for (int i = 0; i < total; i++) {
            int stream = entries.get(entries.position() + i * 4 + 3);
            if (stream == 0) {
                continue;
            }
            int packedCell = entries.get(entries.position() + i * 4);
            int packedTexel = entries.get(entries.position() + i * 4 + 1);
            float lod = Float.intBitsToFloat(entries.get(entries.position() + i * 4 + 2));
            long key = ((long) packedCell & 0xFFFFFFFFL) | ((long) packedTexel << 32);
            Aggregate aggregate = aggregates.computeIfAbsent(key, ignored -> new Aggregate());
            aggregate.count++;
            aggregate.lodMin = Math.min(aggregate.lodMin, lod);
            aggregate.lodMax = Math.max(aggregate.lodMax, lod);
            aggregate.streamMask |= 1 << stream;
            captured++;
        }
        List<Map.Entry<Long, Aggregate>> sorted = new ArrayList<>(aggregates.entrySet());
        sorted.sort((a, b) -> {
            int byCount = Long.compare(b.getValue().count, a.getValue().count);
            return byCount != 0 ? byCount : Long.compare(a.getKey(), b.getKey());
        });
        List<String> lines = new ArrayList<>();
        lines.add("CELTIUM_SAMPLED_TEXEL captured=" + captured
                + " distinct=" + aggregates.size()
                + " stride=" + STRIDE + " rows=" + ROWS);
        int shown = Math.min(sorted.size(), TOP_AGGREGATES);
        for (int i = 0; i < shown; i++) {
            Map.Entry<Long, Aggregate> entry = sorted.get(i);
            int packedCell = (int) (entry.getKey() & 0xFFFFFFFFL);
            int packedTexel = (int) (entry.getKey() >>> 32);
            Aggregate aggregate = entry.getValue();
            lines.add("CELTIUM_SAMPLED_TEXEL_AGG cell=(" + cellU(packedCell) + ','
                    + cellV(packedCell) + ") texel=" + texelHex(packedTexel)
                    + " count=" + aggregate.count
                    + " lod=[" + formatLod(aggregate.lodMin) + ',' + formatLod(aggregate.lodMax) + ']'
                    + " streams=" + streamMaskName(aggregate.streamMask));
        }
        // Individual pixel records for the dominant aggregates: the second pass keeps
        // the first few coordinates per sampled key, in framebuffer order.
        int sampled = Math.min(sorted.size(), SAMPLED_AGGREGATES);
        for (int s = 0; s < sampled; s++) {
            long key = sorted.get(s).getKey();
            int packedCell = (int) (key & 0xFFFFFFFFL);
            int packedTexel = (int) (key >>> 32);
            int emitted = 0;
            for (int i = 0; i < total && emitted < PIXEL_SAMPLES; i++) {
                int stream = entries.get(entries.position() + i * 4 + 3);
                if (stream == 0
                        || entries.get(entries.position() + i * 4) != packedCell
                        || entries.get(entries.position() + i * 4 + 1) != packedTexel) {
                    continue;
                }
                float lod = Float.intBitsToFloat(entries.get(entries.position() + i * 4 + 2));
                lines.add("CELTIUM_SAMPLED_TEXEL_PX cell=(" + cellU(packedCell) + ','
                        + cellV(packedCell) + ") texel=" + texelHex(packedTexel)
                        + " at=(" + (i % STRIDE) + ',' + (i / STRIDE) + ')'
                        + " lod=" + formatLod(lod)
                        + " stream=" + streamName(stream));
                emitted++;
            }
        }
        return lines;
    }

    private static String streamMaskName(int streamMask) {
        boolean axis = (streamMask & (1 << STREAM_AXIS)) != 0;
        boolean general = (streamMask & (1 << STREAM_GENERAL)) != 0;
        if (axis && general) {
            return "axis+general";
        }
        if (axis) {
            return "axis";
        }
        if (general) {
            return "general";
        }
        return "none";
    }

    private static String formatLod(float lod) {
        return String.format(Locale.ROOT, "%.3f", lod);
    }
}
