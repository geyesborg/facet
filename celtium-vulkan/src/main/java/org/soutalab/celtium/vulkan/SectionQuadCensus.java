package org.soutalab.celtium.vulkan;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * R-125 instruments 2, 4 and 5: the per-section readings for the watched sections, printed
 * in the verification summary next to {@link FaceTableCensus}.
 * <p>
 * Three readings share the watch list (the {@code celtium.debug.quadCensusSections}
 * property: {@code ;}-separated {@code x,y,z} section coordinates, default
 * {@code 14,3,12;13,2,13} - the XA exhibit's defective section and its neighbour):
 * <ul>
 *   <li><b>Slab quad census (instrument 2).</b> The section store reads back the axis quads
 *   it just wrote for a watched section and aggregates them by (cellU, cellV, texture).
 *   This is candidate B's discriminator: the face table says which cell a (state, dir)
 *   must carry, so a slab whose aggregation names a different cell - above all the missing
 *   sprite's cell - proves the stored geometry disagrees with the table, while agreement
 *   clears the whole baking side on data, not on argument. The same read-back also
 *   aggregates the quads' position shape - (texture, axis, negativeFacing, minY,
 *   extentV) - because the stone-wall defect (a placed block drawn displaced and
 *   stretched while its cell aggregation stayed correct) is invisible to the cell
 *   aggregation alone: the position fields are exactly what it never recorded.</li>
 *   <li><b>Build generation stamp (instrument 4).</b> The driver notes the face-table
 *   generation and the world tick at each accepted upload of a watched section, so a
 *   claim that one resident section mixes geometry from two face-table generations
 *   (R-124) is checkable against the stamp instead of being inferred from symptoms.</li>
 *   <li><b>Path census (instrument 5).</b> The mesher counts, per watched state, how many
 *   quads a build of a watched section emitted on the axis path versus the general path.
 *   The diagnosis showed the watched block is canonical on all six directions, so any
 *   general-path emission for it is itself a finding.</li>
 * </ul>
 * All three readings are replaced wholesale by the next build/upload of the section and
 * cleared when the store removes it, so what prints is always the resident section's own
 * latest state - never an accumulation across builds.
 */
public final class SectionQuadCensus {

    /** How many aggregation entries the summary prints per section (the rest is counted). */
    private static final int TOP_ENTRIES = 16;

    private static final TreeSet<Long> WATCHED = new TreeSet<>(parseWatched(
            System.getProperty("celtium.debug.quadCensusSections", "14,3,12;13,2,13")));

    /** Slab aggregation per section key: aggKey -> quad count. */
    private static final Map<Long, Map<Long, Integer>> SLABS = new HashMap<>();
    /** Slab position-shape aggregation per section key: shapeKey -> quad count. */
    private static final Map<Long, Map<Long, Integer>> SLAB_SHAPES = new HashMap<>();
    /** Total axis quads in the slab reading, per section key. */
    private static final Map<Long, Integer> SLAB_TOTALS = new HashMap<>();
    /** {faceDataGen, worldTick} per section key. */
    private static final Map<Long, long[]> STAMPS = new HashMap<>();
    /** Path counts per section key: stateId -> {axis, general}. */
    private static final Map<Long, Map<Integer, long[]>> PATHS = new HashMap<>();

    /** The watched state ids the mesher counts (instrument 5), replaced at each face build. */
    private static volatile int[] watchedStates = new int[0];

    private SectionQuadCensus() {
    }

    /** This census' own section key packing (the store's sectionKey shape). */
    public static long key(int x, int y, int z) {
        return ((long) (x & 0x3FFFFF) << 42) | ((long) (y & 0xFFFFF) << 22) | (z & 0x3FFFFF);
    }

    /** Parses an {@code x,y,z;x,y,z} watch spec; malformed entries are skipped. */
    public static List<Long> parseWatched(String spec) {
        List<Long> out = new ArrayList<>();
        if (spec == null) {
            return out;
        }
        for (String part : spec.split(";")) {
            String[] coords = part.trim().split(",");
            if (coords.length != 3) {
                continue;
            }
            try {
                out.add(key(Integer.parseInt(coords[0].trim()), Integer.parseInt(coords[1].trim()),
                        Integer.parseInt(coords[2].trim())));
            } catch (NumberFormatException ignored) {
                // A malformed entry watches nothing; the rest of the list still applies.
            }
        }
        return out;
    }

    public static boolean isWatched(int x, int y, int z) {
        return WATCHED.contains(key(x, y, z));
    }

    /** The aggregation key for one quad: texture in the high bits, then the packed cell. */
    public static long aggKey(int texture, int cellU, int cellV) {
        return ((long) texture << 16) | (long) ((cellU & 0xFF) | ((cellV & 0xFF) << 8));
    }

    /** Records the slab aggregation the store read back from one upload of a watched section. */
    public static synchronized void noteSlab(int x, int y, int z, Map<Long, Integer> aggregation,
                                             int totalQuads) {
        long k = key(x, y, z);
        SLABS.put(k, new HashMap<>(aggregation));
        SLAB_TOTALS.put(k, totalQuads);
    }

    /** The position-shape key for one quad: texture, axis, facing, minY and V extent. */
    public static long shapeKey(int texture, int axis, boolean negativeFacing, int minY,
                                int extentV) {
        return ((long) texture << 24) | ((long) (axis & 3) << 22)
                | ((long) (negativeFacing ? 1 : 0) << 21) | ((long) (minY & 63) << 15)
                | ((long) ((extentV - 1) & 63) << 9);
    }

    /** Records the position-shape aggregation of the same read-back as {@link #noteSlab}. */
    public static synchronized void noteSlabShape(int x, int y, int z,
                                                  Map<Long, Integer> shapeAggregation) {
        SLAB_SHAPES.put(key(x, y, z), new HashMap<>(shapeAggregation));
    }

    /** Records the build stamp of one accepted upload of a watched section. */
    public static synchronized void noteBuildStamp(int x, int y, int z, int faceDataGen, long worldTick) {
        STAMPS.put(key(x, y, z), new long[]{faceDataGen, worldTick});
    }

    /** Records one build's path counts for a watched section (stateId -> {axis, general}). */
    public static synchronized void notePathCounts(int x, int y, int z, Map<Integer, long[]> counts) {
        Map<Integer, long[]> copy = new HashMap<>();
        for (Map.Entry<Integer, long[]> entry : counts.entrySet()) {
            copy.put(entry.getKey(), entry.getValue().clone());
        }
        PATHS.put(key(x, y, z), copy);
    }

    /** Drops every reading of a section (the store removed it). */
    public static synchronized void clearSection(int x, int y, int z) {
        long k = key(x, y, z);
        SLABS.remove(k);
        SLAB_SHAPES.remove(k);
        SLAB_TOTALS.remove(k);
        STAMPS.remove(k);
        PATHS.remove(k);
    }

    /** Replaces the watched state ids (instrument 5), noted by the driver at each face build. */
    public static void noteWatchedStates(int[] stateIds) {
        watchedStates = stateIds == null ? new int[0] : stateIds.clone();
    }

    /**
     * The current watched state ids. The returned array is the census' own snapshot:
     * replaced (never mutated) by {@link #noteWatchedStates}, so readers may hold it
     * across one build.
     */
    public static int[] watchedStates() {
        return watchedStates;
    }

    /** The one-line reading spliced into the verification summary, one entry per watched section. */
    public static synchronized String summary() {
        if (WATCHED.isEmpty()) {
            return "sectionCensus=[off]";
        }
        StringBuilder out = new StringBuilder();
        for (long k : WATCHED) {
            if (out.length() > 0) {
                out.append(' ');
            }
            int x = (int) (k >> 42);
            int y = (int) ((k >> 22) & 0xFFFFF);
            int z = (int) (k & 0x3FFFFF);
            // Sign-extend the packed fields back to section coordinates.
            if (x >= (1 << 21)) {
                x -= (1 << 22);
            }
            if (z >= (1 << 21)) {
                z -= (1 << 22);
            }
            out.append("sectionCensus[").append(x).append(',').append(y).append(',').append(z).append("]=[");
            Map<Long, Integer> slab = SLABS.get(k);
            if (slab == null) {
                out.append("slab=[absent]");
            } else {
                out.append("slab=[quads=").append(SLAB_TOTALS.getOrDefault(k, 0))
                        .append(" distinct=").append(slab.size()).append(" top=[");
                List<Map.Entry<Long, Integer>> entries = new ArrayList<>(slab.entrySet());
                entries.sort((a, b) -> {
                    int byCount = Integer.compare(b.getValue(), a.getValue());
                    return byCount != 0 ? byCount : Long.compare(a.getKey(), b.getKey());
                });
                int shown = Math.min(entries.size(), TOP_ENTRIES);
                for (int i = 0; i < shown; i++) {
                    if (i > 0) {
                        out.append(' ');
                    }
                    long agg = entries.get(i).getKey();
                    int texture = (int) (agg >> 16);
                    int cell = (int) (agg & 0xFFFF);
                    out.append("tex=").append(texture)
                            .append("/cell=(").append(cell & 0xFF).append(',')
                            .append((cell >>> 8) & 0xFF).append("):")
                            .append(entries.get(i).getValue());
                }
                out.append("]]");
            }
            Map<Long, Integer> shapes = SLAB_SHAPES.get(k);
            if (shapes == null) {
                out.append(" shape=[absent]");
            } else {
                out.append(" shape=[");
                List<Map.Entry<Long, Integer>> shapeEntries = new ArrayList<>(shapes.entrySet());
                shapeEntries.sort((a, b) -> {
                    int byCount = Integer.compare(b.getValue(), a.getValue());
                    return byCount != 0 ? byCount : Long.compare(a.getKey(), b.getKey());
                });
                int shownShapes = Math.min(shapeEntries.size(), TOP_ENTRIES);
                for (int i = 0; i < shownShapes; i++) {
                    if (i > 0) {
                        out.append(' ');
                    }
                    long shape = shapeEntries.get(i).getKey();
                    out.append("tex=").append((int) (shape >>> 24))
                            .append("/axis=").append((int) ((shape >>> 22) & 3))
                            .append("/neg=").append((int) ((shape >>> 21) & 1))
                            .append("/minY=").append((int) ((shape >>> 15) & 63))
                            .append("/extV=").append((int) ((shape >>> 9) & 63) + 1)
                            .append(':').append(shapeEntries.get(i).getValue());
                }
                out.append(']');
            }
            long[] stamp = STAMPS.get(k);
            if (stamp == null) {
                out.append(" stamp=[absent]");
            } else {
                out.append(" stamp=[gen=").append(stamp[0]).append(" tick=").append(stamp[1]).append(']');
            }
            Map<Integer, long[]> path = PATHS.get(k);
            if (path == null) {
                out.append(" path=[absent]");
            } else {
                out.append(" path=[");
                List<Integer> states = new ArrayList<>(path.keySet());
                states.sort(Integer::compareTo);
                for (int i = 0; i < states.size(); i++) {
                    if (i > 0) {
                        out.append(' ');
                    }
                    long[] counts = path.get(states.get(i));
                    out.append("state=").append(states.get(i))
                            .append(" axis=").append(counts[0])
                            .append(" general=").append(counts[1]);
                }
                out.append(']');
            }
            out.append(']');
        }
        return out.toString();
    }
}
