package org.soutalab.facet.forge.terrain;

/**
 * Corner-light discrimination instrument for q-facet-v040-0884 (the pack-off
 * all-black terrain presentation on jar 8422e5447): aggregates the per-corner
 * light column the mesher hands to the store, at the driver's upload seats
 * (the {@code toRaw} assembly and the staged-upload branch - both read the
 * same {@link MeshBuffers} light arrays), and prints one aggregate line every
 * {@link #PRINT_EVERY} noted sections:
 * <pre>FACET_CORNERLIGHT sections=N fields=M nonzeroFields=K aoOnlyNonzero=A lightBitsNonzero=L</pre>
 * Each light word packs two 16-bit corner fields; a field is
 * {@code skySum | blockSum << 6 | ao << 12} (SectionMesher), so the low 12 bits
 * are the light sums the shader turns into {@code lightUv} and the top 4 bits
 * are the AO score. Reading: {@code lightBitsNonzero} near zero with
 * {@code aoOnlyNonzero} positive pins the seat upstream of the mesher (the
 * snapshot's light arrays were zero when the section was meshed); both healthy
 * clears the corner-light column and moves the hunt to the Lane1 binding-7
 * lightmap view.
 * <p>
 * Opt-in only, through the consolidated probes switch:
 * {@code -Dfacet.debug.probes=facet.debug.cornerLightCensus}. Off (the
 * default) the seats pay one boolean check per upload. Drain thread only, so
 * the counters are plain longs.
 */
public final class CornerLightCensus {

    private static final boolean ENABLED =
            org.soutalab.facet.core.FacetDebugFlags.probeBool("facet.debug.cornerLightCensus");

    private static final int PRINT_EVERY = 25;

    private static long sections;
    private static long fields;
    private static long nonzeroFields;
    private static long aoOnlyNonzero;
    private static long lightBitsNonzero;

    private CornerLightCensus() {
    }

    /** Whether the probe is on; the seats ask once per upload. */
    public static boolean enabled() {
        return ENABLED;
    }

    /** One built section's light column, read off its pooled mesh buffers. */
    public static void note(MeshBuffers buffers) {
        if (!ENABLED) {
            return;
        }
        long[] sums = aggregate(
                new int[][]{buffers.axisLightArray(0), buffers.axisLightArray(1),
                        buffers.axisLightArray(2)},
                new int[][]{buffers.generalLightArray(0), buffers.generalLightArray(1),
                        buffers.generalLightArray(2)},
                new int[]{buffers.axisCount(0), buffers.axisCount(1), buffers.axisCount(2)},
                new int[]{buffers.generalCount(0), buffers.generalCount(1),
                        buffers.generalCount(2)});
        sections++;
        fields += sums[0];
        nonzeroFields += sums[1];
        aoOnlyNonzero += sums[2];
        lightBitsNonzero += sums[3];
        if (sections % PRINT_EVERY == 0) {
            System.out.println("[Facet] FACET_CORNERLIGHT sections=" + sections
                    + " fields=" + fields
                    + " nonzeroFields=" + nonzeroFields
                    + " aoOnlyNonzero=" + aoOnlyNonzero
                    + " lightBitsNonzero=" + lightBitsNonzero);
        }
    }

    /**
     * Classifies the live corner fields of one section's light column: two
     * words per quad of each layer and kind, two 16-bit fields per word.
     * Backing arrays are growable storage and may run past the live counts, so
     * only the first {@code count * 2} words of each run are read.
     *
     * @return {@code [fields, nonzeroFields, aoOnlyNonzero, lightBitsNonzero]}
     */
    static long[] aggregate(int[][] axisLight, int[][] generalLight,
                            int[] axisCounts, int[] generalCounts) {
        long[] sums = new long[4];
        for (int layer = 0; layer < axisCounts.length; layer++) {
            accumulate(axisLight[layer], axisCounts[layer], sums);
        }
        for (int layer = 0; layer < generalCounts.length; layer++) {
            accumulate(generalLight[layer], generalCounts[layer], sums);
        }
        return sums;
    }

    private static void accumulate(int[] run, int quads, long[] sums) {
        if (run == null) {
            return;
        }
        int words = Math.min(run.length, quads * 2);
        for (int i = 0; i < words; i++) {
            int word = run[i];
            classify(word & 0xFFFF, sums);
            classify(word >>> 16, sums);
        }
    }

    private static void classify(int field, long[] sums) {
        sums[0]++;
        if (field == 0) {
            return;
        }
        sums[1]++;
        if ((field & 0xFFF) != 0) {
            sums[3]++;
        } else {
            // AO bits set with both light sums zero: the mesher ran, the
            // snapshot's light did not arrive.
            sums[2]++;
        }
    }
}
