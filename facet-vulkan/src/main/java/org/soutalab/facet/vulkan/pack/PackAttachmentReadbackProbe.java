/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.lwjgl.vulkan.VK10;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.vulkan.VulkanContext;

import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * The named-attachment region readback probe: the missing instrument the
 * hunt-lg acceptance leg escalated to (LEG-HUNTLG-ACCEPT-2026-12-02,
 * verdict form 5). The leg's shader probe could only report that the
 * depthtex0/1/2 separation did not hold as sampled at the final pass; it
 * could not separate (a) a snapshot never supplied or bound at the final
 * seat, (b) a depth range/orientation mismatch between depthtex0 and its
 * copies, and (c) a write-seat difference. This probe reads the raw texels
 * of named attachments back to the CPU at named frame points, so the three
 * separate on values, not on a probe shader's encoding of them:
 *
 * <ul>
 *   <li>{@code afterCopy} captures a depth copy's source and destination
 *       immediately after the copy records, pinning what the copy itself
 *       carried (a stale or cleared destination here is (a) at the copy
 *       seat; a value-remapped destination is (b));</li>
 *   <li>{@code beforeHand} / {@code afterHand} bracket the hand window: a
 *       hand-depth change inside depthtex2 across the bracket would break
 *       the depthtex2 premise (J3: the hand is in depthtex0 only);</li>
 *   <li>{@code compositeHead} captures every configured target where the
 *       composite phase opens - the content the final seat actually
 *       samples. A destination correct at {@code afterCopy} but wrong here
 *       was overwritten or rebound in between (c).</li>
 * </ul>
 *
 * <p>Armed by {@code -Dfacet.debug.packAttachmentReadback=true} (default
 * off). While disarmed the executor holds no probe at all - {@link #create}
 * returns null - so the frame path pays only the null checks at the probe
 * seats and no buffer exists. While armed, captures happen only inside a
 * frame window ({@code -Dfacet.debug.packAttachmentReadbackFrame}, the
 * first pack frame index, default 0; {@code ...Frames}, the window
 * length, default 4), and each capture is one region copy per configured
 * target into the slot's slice of one host-visible readback buffer, under
 * the same slot discipline as the centre-depth sampler: a slot's captures
 * are decoded and printed when that slot comes around again
 * ({@link #poll}), never by a synchronous readback.
 *
 * <p>Configuration:
 * <ul>
 *   <li>{@code -Dfacet.debug.packAttachmentReadbackTargets}: comma list of
 *       attachment names, default {@code depthtex0,depthtex1,depthtex2};</li>
 *   <li>{@code -Dfacet.debug.packAttachmentReadbackRegions}:
 *       {@code ;}-separated {@code label=x0,y0,x1,y1} rectangles in
 *       normalised image coordinates (origin at the image's top-left, y
 *       down - the presented frame the legs flip upright is the same
 *       image with y inverted), default one centre region. A region's
 *       pixel area is capped at {@link #MAX_REGION_TEXELS} texels,
 *       centre-cropped to fit; the printed line always carries the
 *       effective pixel rectangle actually read;</li>
 *   <li>{@code -Dfacet.debug.packAttachmentReadbackPoints}: comma list of
 *       {@code gbuffersTerrainExit,afterCopy,deferredExit,beforeHand,
 *       afterHand,compositeHead}, default all;</li>
 *   <li>{@code -Dfacet.debug.packAttachmentReadbackDumpLimit}: regions
 *       with at most this many texels also print every value (default
 *       256).</li>
 * </ul>
 *
 * <p>Output: one {@code FACET_PACK_ATTACH_READBACK} line per captured
 * region (raw statistics: min/max/mean, counts of texels equal to 1.0 and
 * 0.0, NaN count, first and centre texel) and one
 * {@code FACET_PACK_ATTACH_READBACK_PAIR} line per pair of targets sharing
 * a capture point and region (texel-wise equality at eps, equality against
 * the range-flipped counterpart {@code 1 - value}, mean and max absolute
 * difference). Depth formats with a known scalar decode (D32_SFLOAT,
 * D32_SFLOAT_S8_UINT, D16_UNORM, D16_UNORM_S8_UINT) decode to floats, and
 * B10G11R11_UFLOAT_PACK32 (the usual colortex0 format) decodes to its
 * largest unsigned-float component, so a zero scalar means an all-zero
 * texel; any other format is reported raw (first word per texel) and
 * takes no part in pair comparisons.
 */
final class PackAttachmentReadbackProbe implements AutoCloseable {

    /** The frame points a capture can bind to, in capture order. */
    enum Point {
        GBUFFERS_TERRAIN_EXIT("gbuffersTerrainExit"),
        AFTER_COPY("afterCopy"),
        DEFERRED_EXIT("deferredExit"),
        BEFORE_HAND("beforeHand"),
        AFTER_HAND("afterHand"),
        COMPOSITE_HEAD("compositeHead");

        private final String propertyName;

        Point(String propertyName) {
            this.propertyName = propertyName;
        }

        String propertyName() {
            return propertyName;
        }

        static Point fromPropertyName(String name) {
            return name == null ? null
                    : fromPropertyName(name, 0, name.length());
        }

        /** The bounds form: the name is compared in place, never copied. */
        static Point fromPropertyName(String value, int start, int end) {
            for (Point point : values()) {
                if (asciiEqualsIgnoreCase(point.propertyName, value, start, end)) {
                    return point;
                }
            }
            return null;
        }

        /**
         * ASCII case-insensitive comparison only: {@code String.equalsIgnoreCase}
         * also folds Unicode case, so a long-s spelling (compo\u017fiteHead) or a
         * dotless-i spelling (deferredEx\u0131t) bound that capture point instead
         * of reading as an unrecognised name and being dropped like any other
         * mistyped point.
         */
        private static boolean asciiEqualsIgnoreCase(String expected, String value,
                                                     int start, int end) {
            if (end - start != expected.length()) {
                return false;
            }
            for (int i = 0; i < expected.length(); i++) {
                char a = expected.charAt(i);
                char b = value.charAt(start + i);
                if (a >= 'A' && a <= 'Z') {
                    a = (char) (a + ('a' - 'A'));
                }
                if (b >= 'A' && b <= 'Z') {
                    b = (char) (b + ('a' - 'A'));
                }
                if (a != b) {
                    return false;
                }
            }
            return true;
        }
    }

    /** One configured region: a label and a normalised rectangle. */
    record Region(String label, float x0, float y0, float x1, float y1) {
    }

    /** The parsed instrument configuration. */
    record Config(List<String> targets, List<Region> regions, Set<Point> points,
                  int firstFrame, int frameCount, int dumpLimit) {

        Config {
            // Freeze all three tables as built: parseConfig copied the
            // two lists but handed its working EnumSet over bare, so any
            // holder could add or remove a capture point after parsing
            // and change which frame points the armed probe captures at,
            // while targets/regions refused the same write. The points
            // copy keeps EnumSet's capture-order iteration.
            targets = List.copyOf(targets);
            regions = List.copyOf(regions);
            points = Collections.unmodifiableSet(points.isEmpty()
                    ? EnumSet.noneOf(Point.class) : EnumSet.copyOf(points));
        }
    }

    /** Statistics of one decoded region. */
    record Stats(int n, float min, float max, double mean,
                 int eqOne, int eqZero, int nan, float first, float centre) {
    }

    /** Texel-wise comparison of two decoded regions of equal length. */
    record PairStats(int n, int eq, int flipEq, double meanDiff, float maxAbsDiff) {
    }

    /** Per-slot readback budget: one frame's captures never exceed this. */
    static final long SLOT_BYTES = 4L * 1024L * 1024L;
    /** A region's pixel-area cap; larger regions are centre-cropped to fit. */
    static final int MAX_REGION_TEXELS = 4096;
    /** The pair-equality tolerance: the hunt-lg probe shader's own epsilon. */
    static final float PAIR_EPS = 1.0e-4f;

    private static final List<String> DEFAULT_TARGETS =
            List.of("depthtex0", "depthtex1", "depthtex2");
    private static final List<Region> DEFAULT_REGIONS =
            List.of(new Region("center", 0.49f, 0.49f, 0.51f, 0.51f));

    /** One recorded capture, decoded at poll time. */
    private static final class Capture {
        final Point point;
        final String label;
        final String target;
        final String regionLabel;
        final long frameId;
        final int format;
        final int texelBytes;
        final int x;
        final int y;
        final int width;
        final int height;
        final int texels;
        final long offset;
        float[] values;
        int[] rawWords;

        Capture(Point point, String label, String target, String regionLabel, long frameId,
                int format, int texelBytes, int[] rect, long offset) {
            this.point = point;
            this.label = label;
            this.target = target;
            this.regionLabel = regionLabel;
            this.frameId = frameId;
            this.format = format;
            this.texelBytes = texelBytes;
            this.x = rect[0];
            this.y = rect[1];
            this.width = rect[2];
            this.height = rect[3];
            this.texels = rect[2] * rect[3];
            this.offset = offset;
        }
    }

    /** The captures one command-buffer slot still owes a printout for. */
    private static final class SlotState {
        final List<Capture> captures = new ArrayList<>();
        final List<String> unsupportedNotes = new ArrayList<>();
        long bump;
        boolean overflow;
    }

    private final PackGpuBuffer readback;
    private final Config config;
    private final SlotState[] slots;
    private long frameCounter = -1L;

    /**
     * Builds the probe when armed, or returns null when the gate is off -
     * the executor's disarmed state is the absence of the probe, so no
     * per-frame cost exists beyond the seats' null checks.
     */
    static PackAttachmentReadbackProbe create(VulkanContext context, int framesInFlight) {
        if (!DebugProps.bool("facet.debug.packAttachmentReadback")) {
            return null;
        }
        Config config = parseConfig(
                System.getProperty("facet.debug.packAttachmentReadbackTargets"),
                System.getProperty("facet.debug.packAttachmentReadbackRegions"),
                System.getProperty("facet.debug.packAttachmentReadbackPoints"),
                System.getProperty("facet.debug.packAttachmentReadbackFrame"),
                System.getProperty("facet.debug.packAttachmentReadbackFrames"),
                System.getProperty("facet.debug.packAttachmentReadbackDumpLimit"));
        return new PackAttachmentReadbackProbe(context, framesInFlight, config);
    }

    PackAttachmentReadbackProbe(VulkanContext context, int framesInFlight, Config config) {
        this.config = config;
        this.readback = new PackGpuBuffer(context.physicalDevice(), context.device(),
                SLOT_BYTES * Math.max(1, framesInFlight), PackGpuBuffer.USAGE_TRANSFER_DST);
        this.slots = new SlotState[Math.max(1, framesInFlight)];
        for (int i = 0; i < slots.length; i++) {
            slots[i] = new SlotState();
        }
        System.out.println("FACET_PACK_ATTACH_READBACK armed targets=" + config.targets()
                + " regions=" + config.regions()
                + " points=" + config.points()
                + " frames=[" + config.firstFrame() + ",+" + config.frameCount() + ")"
                + " slotBytes=" + SLOT_BYTES + " dumpLimit=" + config.dumpLimit());
        System.out.flush();
    }

    // ------------------------------------------------------------- config

    /**
     * Parses the instrument configuration from the raw property values.
     * Malformed region entries are dropped, never guessed at; an empty
     * target/region/point selection falls back to the defaults.
     */
    /**
     * The raw-property form {@link #create} reads: the numeric knobs resolve
     * through the tree's numeric grammar ({@link DebugProps#parseInt}), so an
     * ASCII-padded value counts instead of {@code Integer.getInteger}
     * silently resolving it to the default, matching the string knobs'
     * ASCII trim above. Defaults and the non-negative clamps are unchanged.
     */
    static Config parseConfig(String targetsRaw, String regionsRaw, String pointsRaw,
                              String firstFrameRaw, String frameCountRaw, String dumpLimitRaw) {
        return parseConfig(targetsRaw, regionsRaw, pointsRaw,
                DebugProps.parseInt(firstFrameRaw, 0),
                DebugProps.parseInt(frameCountRaw, 4),
                DebugProps.parseInt(dumpLimitRaw, 256));
    }

    static Config parseConfig(String targetsRaw, String regionsRaw, String pointsRaw,
                              int firstFrame, int frameCount, int dumpLimit) {
        // Segment bounds are scanned in the raw properties: a regex split
        // plus a trim copy per token copied every name two or three times
        // before the one copy a kept target actually needs. Point names
        // are compared in place and never copied at all.
        List<String> targets = new ArrayList<>();
        if (targetsRaw != null) {
            int segmentStart = 0;
            for (int i = 0; i <= targetsRaw.length(); i++) {
                if (i == targetsRaw.length() || targetsRaw.charAt(i) == ',') {
                    int start = asciiTrimStart(targetsRaw, segmentStart, i);
                    int end = asciiTrimEnd(targetsRaw, start, i);
                    if (start < end) {
                        String name = targetsRaw.substring(start, end);
                        if (!targets.contains(name)) {
                            targets.add(name);
                        }
                    }
                    segmentStart = i + 1;
                }
            }
        }
        if (targets.isEmpty()) {
            targets = DEFAULT_TARGETS;
        }

        List<Region> regions = new ArrayList<>();
        if (regionsRaw != null) {
            int segmentStart = 0;
            for (int i = 0; i <= regionsRaw.length(); i++) {
                if (i == regionsRaw.length() || regionsRaw.charAt(i) == ';') {
                    Region region = parseRegion(regionsRaw, segmentStart, i);
                    if (region != null) {
                        regions.add(region);
                    }
                    segmentStart = i + 1;
                }
            }
        }
        if (regions.isEmpty()) {
            regions = DEFAULT_REGIONS;
        }

        EnumSet<Point> points = EnumSet.noneOf(Point.class);
        if (pointsRaw != null) {
            int segmentStart = 0;
            for (int i = 0; i <= pointsRaw.length(); i++) {
                if (i == pointsRaw.length() || pointsRaw.charAt(i) == ',') {
                    int start = asciiTrimStart(pointsRaw, segmentStart, i);
                    int end = asciiTrimEnd(pointsRaw, start, i);
                    Point point = Point.fromPropertyName(pointsRaw, start, end);
                    if (point != null) {
                        points.add(point);
                    }
                    segmentStart = i + 1;
                }
            }
        }
        if (points.isEmpty()) {
            points = EnumSet.allOf(Point.class);
        }

        return new Config(targets, regions, points,
                Math.max(0, firstFrame), Math.max(0, frameCount), Math.max(0, dumpLimit));
    }

    private static Region parseRegion(String value, int segmentStart, int segmentEnd) {
        int start = asciiTrimStart(value, segmentStart, segmentEnd);
        int end = asciiTrimEnd(value, start, segmentEnd);
        int equals = -1;
        for (int i = start; i < end; i++) {
            if (value.charAt(i) == '=') {
                equals = i;
                break;
            }
        }
        if (equals <= start) {
            return null;
        }
        int labelStart = asciiTrimStart(value, start, equals);
        int labelEnd = asciiTrimEnd(value, labelStart, equals);
        if (labelStart >= labelEnd) {
            return null;
        }
        // The old split(",") dropped trailing empty segments, so a
        // trailing comma (or several) still read as four coordinates;
        // stripping the trailing commas keeps that grammar exactly.
        int coordsEnd = end;
        while (coordsEnd > equals + 1 && value.charAt(coordsEnd - 1) == ',') {
            coordsEnd--;
        }
        int[] coordStarts = new int[4];
        int[] coordEnds = new int[4];
        int coords = 0;
        int coordStart = equals + 1;
        for (int i = equals + 1; i <= coordsEnd; i++) {
            if (i == coordsEnd || value.charAt(i) == ',') {
                if (coords == 4) {
                    return null;
                }
                coordStarts[coords] = coordStart;
                coordEnds[coords] = i;
                coords++;
                coordStart = i + 1;
            }
        }
        if (coords != 4) {
            return null;
        }
        try {
            float x0 = clamp01(parseCoord(value, coordStarts[0], coordEnds[0]));
            float y0 = clamp01(parseCoord(value, coordStarts[1], coordEnds[1]));
            float x1 = clamp01(parseCoord(value, coordStarts[2], coordEnds[2]));
            float y1 = clamp01(parseCoord(value, coordStarts[3], coordEnds[3]));
            if (x1 <= x0 || y1 <= y0) {
                return null;
            }
            return new Region(value.substring(labelStart, labelEnd), x0, y0, x1, y1);
        } catch (NumberFormatException malformed) {
            return null;
        }
    }

    /**
     * Parses one region coordinate. Token whitespace is ASCII, so a
     * control pad is malformed rather than trimmed away - {@code
     * Float.parseFloat} would otherwise strip it like {@code
     * String.trim} does.
     */
    private static float parseCoord(String value, int segmentStart, int segmentEnd) {
        int start = asciiTrimStart(value, segmentStart, segmentEnd);
        int end = asciiTrimEnd(value, start, segmentEnd);
        if (start >= end || value.charAt(start) <= ' '
                || value.charAt(end - 1) <= ' ') {
            throw new NumberFormatException("control-padded coordinate");
        }
        return Float.parseFloat(value.substring(start, end));
    }

    /** ASCII-whitespace bounds only; control pads stay part of the token. */
    private static int asciiTrimStart(String value, int start, int end) {
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        return start;
    }

    private static int asciiTrimEnd(String value, int start, int end) {
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        return end;
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b'
                || c == '\f' || c == '\r';
    }

    private static float clamp01(float value) {
        if (!(value > 0.0f)) {
            return 0.0f;
        }
        return Math.min(1.0f, value);
    }

    // --------------------------------------------------------- pure maths

    /**
     * The effective pixel rectangle of a configured region on an image of
     * the given extent: the normalised rectangle rasterised (floor at the
     * origin, ceil at the far edge), clamped to the image, then
     * centre-cropped until its area fits {@link #MAX_REGION_TEXELS}. Null
     * when nothing of the region lies inside the image.
     */
    static int[] pixelRect(int imageWidth, int imageHeight, Region region) {
        int x0 = (int) Math.floor(region.x0() * imageWidth);
        int y0 = (int) Math.floor(region.y0() * imageHeight);
        int x1 = (int) Math.ceil(region.x1() * imageWidth);
        int y1 = (int) Math.ceil(region.y1() * imageHeight);
        int[] rect = PackAttachments.clampRegion(imageWidth, imageHeight,
                x0, y0, x1 - x0, y1 - y0);
        if (rect == null) {
            return null;
        }
        long area = (long) rect[2] * rect[3];
        if (area > MAX_REGION_TEXELS) {
            double scale = Math.sqrt((double) MAX_REGION_TEXELS / (double) area);
            int newWidth = Math.max(1, (int) Math.floor(rect[2] * scale));
            int newHeight = Math.max(1, (int) Math.floor(rect[3] * scale));
            while ((long) newWidth * newHeight > MAX_REGION_TEXELS) {
                if (newWidth >= newHeight) {
                    newWidth--;
                } else {
                    newHeight--;
                }
            }
            rect[0] += (rect[2] - newWidth) / 2;
            rect[1] += (rect[3] - newHeight) / 2;
            rect[2] = newWidth;
            rect[3] = newHeight;
        }
        return rect;
    }

    /**
     * The buffer bytes one texel of a format occupies in an
     * image-to-buffer copy (for a combined depth/stencil format, the depth
     * aspect alone - the only aspect these copies carry). Zero for a
     * format the probe does not know, which excludes the target from
     * capture instead of guessing its stride.
     */
    static int texelBytes(int vkFormat) {
        return switch (vkFormat) {
            case VK10.VK_FORMAT_R8_UNORM, VK10.VK_FORMAT_R8_SNORM, VK10.VK_FORMAT_R8_UINT,
                 VK10.VK_FORMAT_R8_SINT, VK10.VK_FORMAT_R8_SRGB -> 1;
            case VK10.VK_FORMAT_R8G8_UNORM, VK10.VK_FORMAT_R8G8_SNORM,
                 VK10.VK_FORMAT_R16_UNORM, VK10.VK_FORMAT_R16_SNORM, VK10.VK_FORMAT_R16_UINT,
                 VK10.VK_FORMAT_R16_SINT, VK10.VK_FORMAT_R16_SFLOAT,
                 VK10.VK_FORMAT_D16_UNORM, VK10.VK_FORMAT_D16_UNORM_S8_UINT -> 2;
            case VK10.VK_FORMAT_R8G8B8A8_UNORM, VK10.VK_FORMAT_R8G8B8A8_SNORM,
                 VK10.VK_FORMAT_R8G8B8A8_SRGB, VK10.VK_FORMAT_B8G8R8A8_UNORM,
                 VK10.VK_FORMAT_B8G8R8A8_SRGB, VK10.VK_FORMAT_A2R10G10B10_UNORM_PACK32,
                 VK10.VK_FORMAT_R16G16_UNORM, VK10.VK_FORMAT_R16G16_SNORM,
                 VK10.VK_FORMAT_R16G16_SFLOAT, VK10.VK_FORMAT_R32_UINT, VK10.VK_FORMAT_R32_SINT,
                 VK10.VK_FORMAT_R32_SFLOAT, VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32,
                 VK10.VK_FORMAT_X8_D24_UNORM_PACK32,
                 VK10.VK_FORMAT_D24_UNORM_S8_UINT, VK10.VK_FORMAT_D32_SFLOAT,
                 VK10.VK_FORMAT_D32_SFLOAT_S8_UINT -> 4;
            case VK10.VK_FORMAT_R16G16B16A16_UNORM, VK10.VK_FORMAT_R16G16B16A16_SNORM,
                 VK10.VK_FORMAT_R16G16B16A16_SFLOAT, VK10.VK_FORMAT_R32G32_UINT,
                 VK10.VK_FORMAT_R32G32_SINT, VK10.VK_FORMAT_R32G32_SFLOAT -> 8;
            case VK10.VK_FORMAT_R32G32B32A32_UINT, VK10.VK_FORMAT_R32G32B32A32_SINT,
                 VK10.VK_FORMAT_R32G32B32A32_SFLOAT -> 16;
            default -> 0;
        };
    }

    /**
     * Decodes a copied region's texels to floats for the depth formats
     * with a scalar meaning; null for any other format (the capture is
     * then reported raw). D32 formats carry the float itself; D16 formats
     * carry an unorm16 the decode rescales to [0, 1].
     */
    static float[] decode(byte[] bytes, int offset, int vkFormat, int texels) {
        float[] values = new float[texels];
        switch (vkFormat) {
            case VK10.VK_FORMAT_D32_SFLOAT, VK10.VK_FORMAT_D32_SFLOAT_S8_UINT -> {
                for (int i = 0; i < texels; i++) {
                    values[i] = Float.intBitsToFloat(littleEndianInt(bytes, offset + i * 4));
                }
            }
            case VK10.VK_FORMAT_D16_UNORM, VK10.VK_FORMAT_D16_UNORM_S8_UINT -> {
                for (int i = 0; i < texels; i++) {
                    int raw = (bytes[offset + i * 2] & 0xFF)
                            | ((bytes[offset + i * 2 + 1] & 0xFF) << 8);
                    values[i] = raw / 65535.0f;
                }
            }
            case VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32 -> {
                for (int i = 0; i < texels; i++) {
                    int word = littleEndianInt(bytes, offset + i * 4);
                    values[i] = decodeB10G11R11MaxComponent(word);
                }
            }
            default -> {
                return null;
            }
        }
        return values;
    }

    /**
     * Decodes one B10G11R11_UFLOAT_PACK32 texel to a scalar: the largest
     * of its three unsigned-float components (R and G carry 11 bits -
     * 6 mantissa / 5 exponent - B carries 10 bits, 5/5). The scalar keeps
     * the statistics meaningful for a colour target whose question is
     * "did anything non-zero land here": a texel decodes to exactly 0.0
     * only when all three components are zero, and the region max is the
     * brightest component written anywhere in the region.
     */
    static float decodeB10G11R11MaxComponent(int word) {
        float r = decodeUfloat(word & 0x7FF, 6);
        float g = decodeUfloat((word >>> 11) & 0x7FF, 6);
        float b = decodeUfloat((word >>> 22) & 0x3FF, 5);
        return Math.max(r, Math.max(g, b));
    }

    /** One unsigned-float field (5 exponent bits, bias 15) to a float. */
    private static float decodeUfloat(int bits, int mantissaBits) {
        int exponent = bits >>> mantissaBits;
        int mantissa = bits & ((1 << mantissaBits) - 1);
        if (exponent == 0) {
            // Subnormal (or zero): mantissa * 2^-14 / 2^mantissaBits.
            return (float) (mantissa * Math.pow(2.0, -14 - mantissaBits));
        }
        if (exponent == 0x1F) {
            return mantissa == 0 ? Float.POSITIVE_INFINITY : Float.NaN;
        }
        return (float) ((1.0 + mantissa / (double) (1 << mantissaBits))
                * Math.pow(2.0, exponent - 15));
    }

    /** The first 32-bit word of each texel, for formats without a scalar decode. */
    static int[] rawWords(byte[] bytes, int offset, int texelBytes, int texels) {
        int[] words = new int[texels];
        for (int i = 0; i < texels; i++) {
            int word = 0;
            int base = offset + i * texelBytes;
            for (int b = 0; b < Math.min(4, texelBytes); b++) {
                word |= (bytes[base + b] & 0xFF) << (8 * b);
            }
            words[i] = word;
        }
        return words;
    }

    private static int littleEndianInt(byte[] bytes, int offset) {
        return (bytes[offset] & 0xFF)
                | ((bytes[offset + 1] & 0xFF) << 8)
                | ((bytes[offset + 2] & 0xFF) << 16)
                | ((bytes[offset + 3] & 0xFF) << 24);
    }

    /** The raw statistics of one decoded region. */
    static Stats stats(float[] values, int width, int height) {
        float min = Float.POSITIVE_INFINITY;
        float max = Float.NEGATIVE_INFINITY;
        double sum = 0.0;
        int eqOne = 0;
        int eqZero = 0;
        int nan = 0;
        for (float value : values) {
            if (Float.isNaN(value)) {
                nan++;
                continue;
            }
            min = Math.min(min, value);
            max = Math.max(max, value);
            sum += value;
            if (value == 1.0f) {
                eqOne++;
            } else if (value == 0.0f) {
                eqZero++;
            }
        }
        int counted = values.length - nan;
        float centre = values.length == 0 ? Float.NaN
                : values[(height / 2) * width + width / 2];
        return new Stats(values.length,
                counted == 0 ? Float.NaN : min,
                counted == 0 ? Float.NaN : max,
                counted == 0 ? Double.NaN : sum / counted,
                eqOne, eqZero, nan,
                values.length == 0 ? Float.NaN : values[0], centre);
    }

    /**
     * The texel-wise comparison of two decoded regions: how many texels
     * agree at {@code eps}, how many agree against the range flip
     * {@code 1 - value} (the orientation/range signature), and the signed
     * difference's mean and max absolute value. NaN texels agree with
     * nothing and are excluded from the difference statistics.
     */
    static PairStats pair(float[] a, float[] b, float eps) {
        int eq = 0;
        int flipEq = 0;
        int counted = 0;
        double sumDiff = 0.0;
        float maxAbsDiff = 0.0f;
        int n = Math.min(a.length, b.length);
        for (int i = 0; i < n; i++) {
            float x = a[i];
            float y = b[i];
            if (Float.isNaN(x) || Float.isNaN(y)) {
                continue;
            }
            counted++;
            float diff = x - y;
            sumDiff += diff;
            maxAbsDiff = Math.max(maxAbsDiff, Math.abs(diff));
            if (Math.abs(diff) <= eps) {
                eq++;
            }
            if (Math.abs(x - (1.0f - y)) <= eps) {
                flipEq++;
            }
        }
        return new PairStats(n, eq, flipEq,
                counted == 0 ? Double.NaN : sumDiff / counted, maxAbsDiff);
    }

    // ------------------------------------------------------------ capture

    private boolean inWindow() {
        return frameCounter >= config.firstFrame()
                && frameCounter < (long) config.firstFrame() + config.frameCount();
    }

    /**
     * Captures a depth copy's source and destination immediately after the
     * copy recorded: what the copy itself carried, before any later pass
     * can touch either side.
     */
    void captureAfterCopy(VkCommandBuffer cmd, PackAttachments attachments,
                          String sourceName, String destName, int slot, long frameId) {
        if (!inWindow() || !config.points().contains(Point.AFTER_COPY)) {
            return;
        }
        String label = sourceName + "->" + destName;
        captureOne(cmd, attachments, slot, Point.AFTER_COPY, label, sourceName, frameId);
        captureOne(cmd, attachments, slot, Point.AFTER_COPY, label, destName, frameId);
    }

    /** Captures every configured target at one frame point. */
    void capturePoint(VkCommandBuffer cmd, PackAttachments attachments,
                      Point point, int slot, long frameId) {
        if (!inWindow() || !config.points().contains(point)) {
            return;
        }
        for (String target : config.targets()) {
            captureOne(cmd, attachments, slot, point, point.propertyName(), target, frameId);
        }
    }

    private void captureOne(VkCommandBuffer cmd, PackAttachments attachments, int slot,
                            Point point, String label, String targetName, long frameId) {
        if (!config.targets().contains(targetName) || !attachments.has(targetName)) {
            return;
        }
        SlotState state = slots[slot];
        int format = attachments.formatOf(targetName);
        int texelBytes = texelBytes(format);
        if (texelBytes <= 0) {
            String note = targetName + " fmt=" + format;
            if (!state.unsupportedNotes.contains(note)) {
                state.unsupportedNotes.add(note);
            }
            return;
        }
        int imageWidth = attachments.width(targetName);
        int imageHeight = attachments.height(targetName);
        long buffer = readback.bufferHandle();
        for (Region region : config.regions()) {
            int[] rect = pixelRect(imageWidth, imageHeight, region);
            if (rect == null) {
                continue;
            }
            long bytes = (long) rect[2] * rect[3] * texelBytes;
            if (state.bump + bytes > SLOT_BYTES) {
                state.overflow = true;
                continue;
            }
            long offset = slot * SLOT_BYTES + state.bump;
            if (attachments.copyReadRegionToBuffer(cmd, targetName,
                    rect[0], rect[1], rect[2], rect[3], buffer, offset)) {
                state.captures.add(new Capture(point, label, targetName, region.label(),
                        frameId, format, texelBytes, rect, offset));
                state.bump += bytes;
            }
        }
    }

    // --------------------------------------------------------------- poll

    /**
     * Prints the captures {@code slot} recorded on its previous use and
     * advances the frame window. Called once per frame at the frame head,
     * under the same slot discipline as the centre-depth sampler's poll:
     * the frame owner has waited on this slot, so its readback cells are
     * complete and safe to read on the CPU.
     */
    void poll(int slot) {
        frameCounter++;
        SlotState state = slots[slot];
        if (state.captures.isEmpty() && state.unsupportedNotes.isEmpty() && !state.overflow) {
            return;
        }
        MemorySegment mapped = readback.mapped();
        for (Capture capture : state.captures) {
            byte[] bytes = mapped.asSlice(capture.offset,
                    (long) capture.texels * capture.texelBytes)
                    .toArray(ValueLayout.JAVA_BYTE);
            capture.values = decode(bytes, 0, capture.format, capture.texels);
            if (capture.values == null) {
                capture.rawWords = rawWords(bytes, 0, capture.texelBytes, capture.texels);
            }
        }
        for (Capture capture : state.captures) {
            System.out.println(describe(capture));
        }
        printPairs(state.captures);
        for (String note : state.unsupportedNotes) {
            System.out.println("FACET_PACK_ATTACH_READBACK unsupported " + note
                    + " (no known texel stride; target skipped)");
        }
        if (state.overflow) {
            System.out.println("FACET_PACK_ATTACH_READBACK overflow slot=" + slot
                    + " (the frame's captures exceeded slotBytes=" + SLOT_BYTES
                    + "; later regions of the frame were not captured)");
        }
        System.out.flush();
        state.captures.clear();
        state.unsupportedNotes.clear();
        state.bump = 0L;
        state.overflow = false;
    }

    private String describe(Capture capture) {
        StringBuilder out = new StringBuilder(192);
        out.append("FACET_PACK_ATTACH_READBACK frame=").append(capture.frameId)
                .append(" point=").append(capture.point.propertyName());
        if (capture.point == Point.AFTER_COPY) {
            out.append(" copy=").append(capture.label);
        }
        out.append(" target=").append(capture.target)
                .append(" region=").append(capture.regionLabel)
                .append(" rect=").append(capture.x).append(',').append(capture.y)
                .append(',').append(capture.width).append(',').append(capture.height)
                .append(" fmt=").append(formatName(capture.format))
                .append('(').append(capture.format).append(')')
                .append(" n=").append(capture.texels);
        if (capture.values != null) {
            Stats stats = stats(capture.values, capture.width, capture.height);
            out.append(String.format(Locale.ROOT,
                    " min=%.6f max=%.6f mean=%.6f eq1=%d eq0=%d nan=%d first=%.6f centre=%.6f",
                    stats.min(), stats.max(), stats.mean(), stats.eqOne(), stats.eqZero(),
                    stats.nan(), stats.first(), stats.centre()));
            if (capture.texels <= config.dumpLimit()) {
                out.append(" values=[");
                for (int i = 0; i < capture.values.length; i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    out.append(String.format(Locale.ROOT, "%.6f", capture.values[i]));
                }
                out.append(']');
            }
        } else {
            int min = -1;
            int max = 0;
            for (int word : capture.rawWords) {
                if (Integer.compareUnsigned(word, min) < 0) {
                    min = word;
                }
                if (Integer.compareUnsigned(word, max) > 0) {
                    max = word;
                }
            }
            out.append(String.format(Locale.ROOT, " decode=raw32 min=0x%08x max=0x%08x",
                    min, max));
            if (capture.texels <= config.dumpLimit()) {
                out.append(" values=[");
                for (int i = 0; i < capture.rawWords.length; i++) {
                    if (i > 0) {
                        out.append(',');
                    }
                    out.append(String.format(Locale.ROOT, "0x%08x", capture.rawWords[i]));
                }
                out.append(']');
            }
        }
        return out.toString();
    }

    private void printPairs(List<Capture> captures) {
        Map<String, List<Capture>> groups = new LinkedHashMap<>();
        for (Capture capture : captures) {
            if (capture.values == null) {
                continue;
            }
            String key = capture.point + "|" + capture.label + "|" + capture.regionLabel;
            groups.computeIfAbsent(key, ignored -> new ArrayList<>()).add(capture);
        }
        for (List<Capture> group : groups.values()) {
            for (int i = 0; i < group.size(); i++) {
                for (int j = i + 1; j < group.size(); j++) {
                    Capture a = group.get(i);
                    Capture b = group.get(j);
                    if (a.target.equals(b.target) || a.texels != b.texels) {
                        continue;
                    }
                    PairStats pair = pair(a.values, b.values, PAIR_EPS);
                    System.out.println(String.format(Locale.ROOT,
                            "FACET_PACK_ATTACH_READBACK_PAIR frame=%d point=%s%s region=%s"
                                    + " a=%s b=%s n=%d eq=%d flipEq=%d meanDiff=%+.6f"
                                    + " maxAbsDiff=%.6f eps=%.4f",
                            a.frameId, a.point.propertyName(),
                            a.point == Point.AFTER_COPY ? " copy=" + a.label : "",
                            a.regionLabel, a.target, b.target, pair.n(), pair.eq(),
                            pair.flipEq(), pair.meanDiff(), pair.maxAbsDiff(), PAIR_EPS));
                }
            }
        }
    }

    /** The short name of the formats the readout names in its lines. */
    static String formatName(int vkFormat) {
        return switch (vkFormat) {
            case VK10.VK_FORMAT_D32_SFLOAT -> "D32_SFLOAT";
            case VK10.VK_FORMAT_D32_SFLOAT_S8_UINT -> "D32_SFLOAT_S8_UINT";
            case VK10.VK_FORMAT_D16_UNORM -> "D16_UNORM";
            case VK10.VK_FORMAT_D16_UNORM_S8_UINT -> "D16_UNORM_S8_UINT";
            case VK10.VK_FORMAT_R8G8B8A8_UNORM -> "R8G8B8A8_UNORM";
            case VK10.VK_FORMAT_R16G16B16A16_SFLOAT -> "R16G16B16A16_SFLOAT";
            case VK10.VK_FORMAT_R32_SFLOAT -> "R32_SFLOAT";
            case VK10.VK_FORMAT_B10G11R11_UFLOAT_PACK32 -> "B10G11R11_UFLOAT_PACK32";
            default -> "VK_FORMAT_" + vkFormat;
        };
    }

    @Override
    public void close() {
        readback.close();
    }
}
