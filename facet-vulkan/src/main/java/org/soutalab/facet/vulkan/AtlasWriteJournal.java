package org.soutalab.facet.vulkan;

import org.soutalab.facet.core.DebugProps;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * R-125 discrimination instrument: a journal of every pixel write that lands in one watched
 * mirror image (the block atlas), split at the moment the atlas mirror is established.
 *
 * <p>The readback leg (MIRROR-READBACK-LEG-VERDICTS-2026-11-29) measured the sampled atlas
 * image holding the correct concrete pixels in cell (11,6) at establishment, while presented
 * frames sample the game's missingno cell (26,25) on some of those faces, with the failing
 * face set varying per run. Static reading exonerated the draw-side index-to-rect resolution
 * (packing, shader, slab census and image identity all agree), so the remaining question is
 * temporal: which write, if any, lands in the atlas image between establishment and
 * presentation. This journal is that evidence. Every pixel-write seat in
 * {@link VulkanGlTexture} notes itself here when - and only when - the image it writes is
 * the watched one:
 *
 * <ul>
 *   <li>{@code copy} - the {@code copyToImage} funnel (whole uploads and captured mip
 *       levels); the entry's level is the mip level written.</li>
 *   <li>{@code patch} - {@code uploadPatchedLevels} (announced sprite regions and capture
 *       backlog drains); the rectangle is the level-0 rectangle, the level field is the
 *       number of producer levels written.</li>
 *   <li>{@code deferred} - one entry per region of the animation batch's deferred flush;
 *       the rectangle and level are that region's own.</li>
 *   <li>{@code blitChain} - {@code recordMipChain} regenerating levels 1..N-1 from level 0;
 *       the level field is the image's mip level count.</li>
 *   <li>{@code blitRect} - {@code blitRectangleFrom} (the glCopyTexImage route).</li>
 *   <li>{@code clear} - {@code facet$clearPatchBaseline} zeroing the whole chain before
 *       a fresh image's first patch; the level field is the mip level count.</li>
 * </ul>
 *
 * <p>Arming is by {@code -Dfacet.vulkan.atlasWriteJournal=<glTextureId>} (the atlas is
 * GL texture 13 in the fixtures). Unarmed, nothing is watched and the hooks cost one boolean
 * read per write. The watching itself is armed by {@link VulkanTextureRegistry} at every
 * door that creates or fills a mirror - {@code imageFor}, {@code createTexture2d},
 * {@code materializeAllocated}, {@code fillFromCapture}, {@code fromImage},
 * {@code announceFullPixels} and {@code applyAnnouncedTo} - always before that door's fill
 * runs, and again by the atlas refresh before the establishment supply. That coverage is
 * the contract the record stands on: it used to arm only in {@code imageFor} and the atlas
 * refresh, but a mirror is normally established through the fill doors first, so the whole
 * supply flowed in before either seat ran and the journal recorded {@code writes=0} for a
 * run whose symptom had reproduced - silence that could not be read as "no write landed"
 * (XA-DISCRIMINATOR-VERDICTS-2026-11-29, judgment 1). The journal keeps per-site totals for the whole run and the first
 * {@value #HEAD_CAPACITY} entries verbatim (the head never churns, so the establishment
 * window survives to the verification summary however long the run continues). The summary
 * prints the entries recorded after the establishment mark separately: a leg reads the seat
 * off them directly - a write whose rectangle covers the failing cell names the writer, and
 * an empty after-establishment list for that cell proves the content never changed, which
 * moves the seat to sampling (descriptor / sampler / level selection) instead.
 */
final class AtlasWriteJournal {

    static final String PROPERTY = "facet.vulkan.atlasWriteJournal";

    private static final int HEAD_CAPACITY = 384;
    private static final int SUMMARY_ENTRY_LIMIT = 96;

    /** The GL id the property armed, or {@link Integer#MIN_VALUE} while unresolved. */
    private static volatile int armedId = Integer.MIN_VALUE;
    /** The watched image token; compared by identity. */
    private static volatile Object watched;
    private static int watchedGlId = -1;

    private static long sequence;
    private static long establishedSequence = -1L;
    private static long afterEstablishedCount;
    private static final Map<String, long[]> totals = new LinkedHashMap<>();
    private static final List<String> head = new ArrayList<>();

    private AtlasWriteJournal() {
    }

    private static int armedId() {
        int id = armedId;
        if (id == Integer.MIN_VALUE) {
            int parsed = parseArmedId(System.getProperty(PROPERTY));
            armedId = parsed;
            id = parsed;
        }
        return id;
    }

    /**
     * Parses the arming property: the GL texture id for a canonical or ASCII-padded
     * value, and {@code -1} (unarmed) for an unset or malformed one. The trim is ASCII
     * whitespace only, like {@link #parsePoisonCells}: {@code String.trim} would remove
     * every control at or below space and land a control-padded id as canonical, even
     * though token whitespace is ASCII and an em-space pad already refuses.
     */
    static int parseArmedId(String raw) {
        if (raw == null) {
            return -1;
        }
        try {
            return parseAsciiInt(raw, 0, raw.length());
        } catch (NumberFormatException notANumber) {
            return -1;
        }
    }

    /** Whether the journal is armed for the given GL texture id. */
    static boolean armedFor(int glTextureId) {
        return glTextureId >= 0 && armedId() == glTextureId;
    }

    /** Marks {@code image} as the watched image for {@code glTextureId}; unwatches any other. */
    static synchronized void watch(VulkanGlTexture image, int glTextureId) {
        if (image == null || !armedFor(glTextureId)) {
            return;
        }
        Object previous = watched;
        if (previous instanceof VulkanGlTexture && previous != image) {
            ((VulkanGlTexture) previous).facet$setWriteJournal(false);
        }
        watched = image;
        watchedGlId = glTextureId;
        image.facet$setWriteJournal(true);
    }

    /** Records the establishment point: entries after this mark are the suspect window. */
    static synchronized void markEstablished() {
        if (watched != null) {
            establishedSequence = sequence;
        }
    }

    // ------------------------------------------------------------------
    // Poison control (R125-SAMPLING-DIAGNOSIS-2026-11-29 section 4, pre-registered):
    // when all three presentation-time readings agree and the seat is still not split,
    // the next leg writes two unique colours into two atlas cells after establishment
    // and photographs one frame. The wall then names what the presentation samples:
    // the second cell's colour means the bound program reads that cell of this image,
    // the first cell's colour means sampling was right and the frame reading was wrong,
    // and neither means the bound image is not this image at all.
    // ------------------------------------------------------------------

    /** Arms the poison control: {@code -Dfacet.debug.atlasPoisonCells=true} (or {@code =1}, the {@code DebugProps} arming spelling) for the default pair, or {@code u,v:u,v}. */
    static final String POISON_PROPERTY = "facet.debug.atlasPoisonCells";
    /** The default poison cells: the concrete cell and the missingno cell of the R-125 symptom. */
    private static final int[][] DEFAULT_POISON_CELLS = {{11, 6}, {26, 25}};
    /**
     * Poison colours as AARRGGBB, one per cell in order: green, then orange. Frozen list, not a
     * bare array: the colour is the verdict a poisoned wall reports (green names the concrete
     * cell, orange the missingno cell), so a holder rewriting an entry would silently swap
     * which cell a colour proves. {@code List.of} keeps the cell order and refuses writes.
     */
    static final List<Integer> POISON_COLORS = List.of(0xFF00FF00, 0xFFFF8000);
    /** Atlas cell extent in level-0 pixels (the sprite size the rect table is built on). */
    private static final int CELL_PIXELS = 16;

    /**
     * Parses the poison property: {@code null} (unarmed) for an unset, empty or malformed
     * value, the default pair for {@code "true"} / {@code "1"} (the arming spellings every
     * {@code facet.*} switch accepts through {@code DebugProps}), and the parsed cells for
     * {@code "u,v"} / {@code "u,v:u,v"} (at most two cells - there are two colours).
     */
    static int[][] parsePoisonCells(String raw) {
        if (raw == null) {
            return null;
        }
        int start = 0;
        int end = raw.length();
        while (start < end && isAsciiWhitespace(raw.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(raw.charAt(end - 1))) {
            end--;
        }
        if (start == end) {
            return null;
        }
        if ((end - start == 1 && raw.charAt(start) == '1')
                || (end - start == 4 && raw.regionMatches(true, start, "true", 0, 4))) {
            return new int[][]{DEFAULT_POISON_CELLS[0].clone(), DEFAULT_POISON_CELLS[1].clone()};
        }
        // Cell bounds in the raw value, read in place: no regex split, no
        // segment copies, no trim copies. Split's trailing empty segments
        // drop exactly as before, so a trailing colon still arms its one
        // cell while a third cell still refuses the whole value.
        int[] cellBounds = new int[4];
        int cellCount = segmentBounds(raw, start, end, ':', cellBounds);
        if (cellCount < 1 || cellCount > 2) {
            return null;
        }
        int[][] cells = new int[cellCount][];
        for (int i = 0; i < cellCount; i++) {
            int cellStart = cellBounds[i * 2];
            int cellEnd = cellBounds[i * 2 + 1];
            while (cellStart < cellEnd && isAsciiWhitespace(raw.charAt(cellStart))) {
                cellStart++;
            }
            while (cellEnd > cellStart && isAsciiWhitespace(raw.charAt(cellEnd - 1))) {
                cellEnd--;
            }
            int[] coordBounds = new int[4];
            if (segmentBounds(raw, cellStart, cellEnd, ',', coordBounds) != 2) {
                return null;
            }
            try {
                int u = parseAsciiInt(raw, coordBounds[0], coordBounds[1]);
                int v = parseAsciiInt(raw, coordBounds[2], coordBounds[3]);
                if (u < 0 || v < 0) {
                    return null;
                }
                cells[i] = new int[]{u, v};
            } catch (NumberFormatException notANumber) {
                return null;
            }
        }
        return cells;
    }

    /**
     * The first two {@code separator} segments between {@code start} and
     * {@code end} as bounds in {@code bounds}, returning the segment count
     * {@code String.split} would report: trailing empty segments drop, so
     * the count is the position of the last non-empty segment (0 when every
     * segment is empty).
     */
    private static int segmentBounds(String value, int start, int end, char separator, int[] bounds) {
        int count = 0;
        int lastNonEmpty = 0;
        int segmentStart = start;
        for (int i = start; i <= end; i++) {
            if (i == end || value.charAt(i) == separator) {
                if (count < 2) {
                    bounds[count * 2] = segmentStart;
                    bounds[count * 2 + 1] = i;
                }
                count++;
                if (i > segmentStart) {
                    lastNonEmpty = count;
                }
                segmentStart = i + 1;
            }
        }
        return lastNonEmpty;
    }

    /**
     * Parses an ASCII decimal token between its bounds. {@code Integer.parseInt}
     * alone also accepts Unicode digits ({@code Character.digit}: fullwidth,
     * Arabic-Indic, Devanagari), so a garbled arming id or poison coord
     * canonicalised onto the real texture/cells instead of refusing like
     * a control-padded value; token digits are ASCII, like the token
     * whitespace below. The optional ASCII sign and leading zeros parse
     * as before, and overflow still throws into the not-a-number catch,
     * including the {@code Integer.MIN_VALUE} spelling. Padding trims
     * ASCII whitespace only (space/tab/CR/LF/VT/FF), unlike
     * {@code String.trim} removing every control at or below space and
     * landing a control-padded value as canonical.
     */
    private static int parseAsciiInt(String value, int start, int end) {
        while (start < end && isAsciiWhitespace(value.charAt(start))) {
            start++;
        }
        while (end > start && isAsciiWhitespace(value.charAt(end - 1))) {
            end--;
        }
        boolean negative = start < end && value.charAt(start) == '-';
        if (start < end && (value.charAt(start) == '+' || negative)) {
            start++;
        }
        if (start == end) {
            throw new NumberFormatException();
        }
        int result = 0;
        for (int i = start; i < end; i++) {
            char c = value.charAt(i);
            if (c < '0' || c > '9') {
                throw new NumberFormatException();
            }
            int digit = c - '0';
            if (result < (Integer.MIN_VALUE + digit) / 10) {
                throw new NumberFormatException();
            }
            result = result * 10 - digit;
        }
        if (!negative) {
            if (result == Integer.MIN_VALUE) {
                throw new NumberFormatException();
            }
            result = -result;
        }
        return result;
    }

    private static boolean isAsciiWhitespace(char c) {
        return c == ' ' || c == '\t' || c == '\n' || c == '\u000b' || c == '\f' || c == '\r';
    }

    /**
     * Opt-in for the poison's periodic re-fire: {@code -Dfacet.debug.atlasPoisonRepeat=true}
     * restores the pre-ruling behaviour of firing on every atlas refresh. The default is
     * the ruling's form (NEON-PORTAL-B2-RULING-2026-11-30 section 4.3): one fire per image
     * instance, at its establishment.
     */
    static final String POISON_REPEAT_PROPERTY = "facet.debug.atlasPoisonRepeat";

    /** Instance serials that already received their establishment poison fire. */
    private static final java.util.Set<Long> poisonFiredSerials = new java.util.HashSet<>();

    /**
     * Whether {@code instanceSerial} may still receive its establishment poison fire:
     * once per instance by default - the atlas refresh re-enters its establishment block
     * every 401 frames for the same live instance, and re-firing there overwrote the
     * portal cell with pure green for the few frames until the next animation tick,
     * a transient window a single-frame capture could land in and read as a split image
     * (seat 3B of the ruling; the repeat-5 world capture is that window's exhibit). The
     * repeat opt-in lifts the gate for legs that deliberately want the periodic form.
     */
    static synchronized boolean poisonFireAvailable(long instanceSerial) {
        // Through DebugProps, the tree's one switch grammar: a raw
        // Boolean.getBoolean read "=1" and a padded " true " as off, so a
        // leg arming the periodic form that way silently got the one-fire
        // default instead. A control or Unicode pad is not switch
        // whitespace and stays off, as in this file's sibling parsers.
        return DebugProps.bool(POISON_REPEAT_PROPERTY) || !poisonFiredSerials.contains(instanceSerial);
    }

    /** Records that {@code instanceSerial} received its establishment poison fire. */
    static synchronized void notePoisonFired(long instanceSerial) {
        poisonFiredSerials.add(instanceSerial);
    }

    /**
     * The poison door: when the poison property is armed and the journal watches this
     * image, writes each poison cell's unique colour into the established mirror through
     * the ordinary patch seat ({@link VulkanGlTexture#uploadPatchedLevels}), so the
     * writes land in this journal as post-establishment {@code patch} entries with the
     * cells' own rectangles - the control is part of the record, not a side channel.
     * Called from the atlas refresh immediately after {@link #markEstablished()}. A
     * failure is reported on its own line and never disturbs the establishment.
     * <p>
     * Fires once per image instance (see {@link #poisonFireAvailable(long)}); the fire
     * line and the ring's POISON line both carry the instance serial and the frame id, so
     * a presented capture can be laid against the fire that could have painted it.
     */
    static void firePoisonIfArmed(VulkanGlTexture image, int glTextureId, long frameId) {
        int[][] cells = parsePoisonCells(System.getProperty(POISON_PROPERTY));
        if (cells == null || image == null || !armedFor(glTextureId)) {
            return;
        }
        synchronized (AtlasWriteJournal.class) {
            if (image != watched) {
                return;
            }
        }
        long serial = image.instanceSerial();
        if (!poisonFireAvailable(serial)) {
            return;
        }
        try {
            StringBuilder fired = new StringBuilder();
            for (int i = 0; i < cells.length; i++) {
                int argb = POISON_COLORS.get(i);
                int x = cells[i][0] * CELL_PIXELS;
                int y = cells[i][1] * CELL_PIXELS;
                if (x + CELL_PIXELS > image.width() || y + CELL_PIXELS > image.height()) {
                    continue;
                }
                int depth = 0;
                while (depth < image.mipLevels() && (CELL_PIXELS >> depth) >= 1) {
                    depth++;
                }
                java.nio.ByteBuffer[] levels = poisonLevels(argb, depth);
                if (image.uploadPatchedLevels(CELL_PIXELS, CELL_PIXELS, x, y, levels, depth, glTextureId)) {
                    if (fired.length() > 0) {
                        fired.append(' ');
                    }
                    fired.append('(').append(cells[i][0]).append(',').append(cells[i][1])
                            .append(")=#").append(Integer.toHexString(argb));
                }
            }
            if (fired.length() > 0) {
                notePoisonFired(serial);
                System.out.println("[Facet] FACET_ATLAS_POISON fired " + fired
                        + " serial=" + serial + " frame=" + frameId
                        + " through the patch seat after establishment"
                        + " (the journal carries the writes as post-establishment patch entries)");
                PortalRingTrace.poison(frameId, glTextureId, serial, fired.toString());
            }
        } catch (RuntimeException | LinkageError error) {
            System.out.println("[Facet] FACET_ATLAS_POISON failed: " + error);
        }
    }

    /**
     * Builds one poison cell's per-level pixel buffers, each filled with the cell's
     * colour in R,G,B,A byte order and flipped ready for the patch seat. The buffers
     * must be <em>direct</em>: {@link VulkanGlTexture#uploadPatchedLevels} copies from
     * the buffer's native address and rejects heap buffers, so building these with
     * {@code ByteBuffer.allocate} made every poison attempt throw before a single
     * texel landed - the control read as "neither colour" without ever having run
     * (XA-R125-DISCRIMINATOR-VERDICTS-2026-11-30, judgment 4).
     */
    static java.nio.ByteBuffer[] poisonLevels(int argb, int depth) {
        java.nio.ByteBuffer[] levels = new java.nio.ByteBuffer[depth];
        for (int level = 0; level < depth; level++) {
            int extent = Math.max(1, CELL_PIXELS >> level);
            java.nio.ByteBuffer buffer = java.nio.ByteBuffer.allocateDirect(extent * extent * 4);
            for (int texel = 0; texel < extent * extent; texel++) {
                buffer.put((byte) ((argb >> 16) & 0xFF));
                buffer.put((byte) ((argb >> 8) & 0xFF));
                buffer.put((byte) (argb & 0xFF));
                buffer.put((byte) ((argb >> 24) & 0xFF));
            }
            buffer.flip();
            levels[level] = buffer;
        }
        return levels;
    }

    /**
     * Notes one write into {@code image}. Called from the {@link VulkanGlTexture} write
     * seats through the texture's own flag, so an unwatched image never reaches the lock.
     */
    static void note(VulkanGlTexture image, String site, int x, int y, int w, int h, int level) {
        if (image == null || image != watched) {
            return;
        }
        synchronized (AtlasWriteJournal.class) {
            if (image != watched) {
                return;
            }
            recordLocked(site, x, y, w, h, level);
        }
    }

    private static void recordLocked(String site, int x, int y, int w, int h, int level) {
        long seq = ++sequence;
        long[] total = totals.computeIfAbsent(site, key -> new long[2]);
        total[0]++;
        total[1] = seq;
        if (establishedSequence >= 0L && seq > establishedSequence) {
            afterEstablishedCount++;
        }
        if (head.size() < HEAD_CAPACITY) {
            head.add("#" + seq + " " + site + " " + x + "," + y + " " + w + "x" + h + " L" + level
                    + (establishedSequence >= 0L && seq > establishedSequence ? " post" : ""));
        }
    }

    /** The verification-summary fragment; always safe to call, armed or not. */
    static synchronized String summary() {
        int id = armedId();
        if (id < 0) {
            return "atlasWrites=[unarmed]";
        }
        StringBuilder out = new StringBuilder("atlasWrites=[id=").append(id);
        if (watched == null) {
            return out.append(" watched=none writes=0]").toString();
        }
        out.append(" writes=").append(sequence);
        out.append(" establishedAt=").append(establishedSequence);
        out.append(" afterEstablishment=").append(afterEstablishedCount);
        out.append(" sites={");
        boolean first = true;
        for (Map.Entry<String, long[]> entry : totals.entrySet()) {
            if (!first) {
                out.append(",");
            }
            first = false;
            out.append(entry.getKey()).append(":").append(entry.getValue()[0]);
        }
        out.append("} head=[");
        int shown = 0;
        for (String entry : head) {
            if (shown >= SUMMARY_ENTRY_LIMIT) {
                break;
            }
            if (shown > 0) {
                out.append(" | ");
            }
            out.append(entry);
            shown++;
        }
        if (head.size() > shown) {
            out.append(" | +").append(head.size() - shown).append(" more");
        }
        return out.append("]]").toString();
    }

    // Test seams: the journal's state is process-global like the other censuses, so the
    // contract tests arm and reset it directly instead of depending on the property.

    static synchronized void facet$armForTest(int glTextureId) {
        armedId = glTextureId;
        watched = null;
        watchedGlId = -1;
        sequence = 0L;
        establishedSequence = -1L;
        afterEstablishedCount = 0L;
        totals.clear();
        head.clear();
        poisonFiredSerials.clear();
    }

    static synchronized void facet$watchTokenForTest(Object token, int glTextureId) {
        watched = token;
        watchedGlId = glTextureId;
    }

    static synchronized void facet$recordForTest(String site, int x, int y, int w, int h, int level) {
        recordLocked(site, x, y, w, h, level);
    }

    static synchronized long facet$sequenceForTest() {
        return sequence;
    }

    static synchronized long facet$afterEstablishedForTest() {
        return afterEstablishedCount;
    }

    static synchronized int facet$watchedGlIdForTest() {
        return watchedGlId;
    }
}
