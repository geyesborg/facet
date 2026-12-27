package org.soutalab.facet.glcompat.recording.commands;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLTypes;

import java.util.Arrays;

/**
 * Value key describing a tight interleaved vertex layout (locations + sizes + types +
 * normalized flags). Also computes the aligned per-attrib offsets and stride of the
 * packed layout used for baked vertex data.
 */
public final class AttribLayoutKey {
    final int[] locations;
    final int[] sizes;
    final int[] types;
    final boolean[] normalized;
    private final int[] offsets;
    private final int stride;
    private final int hash;

    public AttribLayoutKey(int[] locations, int[] sizes, int[] types, boolean[] normalized) {
        // The four tables are one row per attribute, read in lockstep by
        // the offset walk below, by IndexedDrawBatch.bind and by
        // equals/hashCode. Nothing checked they agree: a locations table
        // shorter than the rest froze trailing entries that counted in
        // equals/hashCode but never reached an offset, the stride or the
        // bind, so one layout split into two batch groups over entries
        // no draw reads; a longer one died mid-walk with an unnamed
        // ArrayIndexOutOfBoundsException. Refuse the desync where the
        // tables are frozen. The sole production producer
        // (IndexedDrawCapture.bake) builds all four at the enabled
        // count, so no real layout changes.
        if (locations == null || sizes == null || types == null || normalized == null) {
            throw new IllegalArgumentException("attrib layout tables must not be null");
        }
        if (sizes.length != locations.length || types.length != locations.length
                || normalized.length != locations.length) {
            throw new IllegalArgumentException("attrib layout tables disagree: locations="
                    + locations.length + " sizes=" + sizes.length + " types=" + types.length
                    + " normalized=" + normalized.length);
        }
        // Each row must also be a row a draw can bind. The offset walk
        // below trusts sizes blindly: a zero size froze two attributes
        // onto the same offset, a negative one walked the base backwards
        // so later offsets and the stride overlapped earlier rows, and a
        // size past the GL 1..4 component range packed bytes no
        // glVertexAttribPointer call accepts. A negative location froze
        // a bind target that does not exist, and a repeated location
        // froze two rows for one attribute: IndexedDrawBatch.bind points
        // the location at the second row, so the first row's bytes are
        // packed and counted in the stride but never read. Refuse the
        // row where the tables are frozen. The sole production producer
        // (IndexedDrawCapture.bake) emits each enabled location once
        // with the size the GL state recorded, so no real layout
        // changes.
        for (int i = 0; i < locations.length; i++) {
            if (locations[i] < 0) {
                throw new IllegalArgumentException(
                        "attrib layout location must not be negative: row " + i + " location=" + locations[i]);
            }
            if (sizes[i] < 1 || sizes[i] > 4) {
                throw new IllegalArgumentException(
                        "attrib layout size must be 1..4: row " + i + " size=" + sizes[i]);
            }
            for (int j = 0; j < i; j++) {
                if (locations[j] == locations[i]) {
                    throw new IllegalArgumentException(
                            "attrib layout location repeated: rows " + j + " and " + i
                                    + " location=" + locations[i]);
                }
            }
        }
        this.locations = locations;
        this.sizes = sizes;
        this.types = types;
        this.normalized = normalized;

        final int n = locations.length;
        final int[] off = new int[n];
        int base = 0;
        int maxAlign = 1;
        for (int i = 0; i < n; i++) {
            final int typeSize = GLTypes.sizeBytes(types[i]);
            if (typeSize > maxAlign) maxAlign = typeSize;
            base = (base + typeSize - 1) & -typeSize;
            off[i] = base;
            base += sizes[i] * typeSize;
        }
        this.offsets = off;
        this.stride = (base + maxAlign - 1) & -maxAlign;

        int h = Arrays.hashCode(locations);
        h = 31 * h + Arrays.hashCode(sizes);
        h = 31 * h + Arrays.hashCode(types);
        h = 31 * h + Arrays.hashCode(normalized);
        this.hash = h;
    }

    public int offset(int i) {
        return offsets[i];
    }

    public int stride() {
        return stride;
    }

    @Override
    public boolean equals(Object o) {
        if (!(o instanceof AttribLayoutKey k)) return false;
        return Arrays.equals(locations, k.locations)
            && Arrays.equals(sizes, k.sizes)
            && Arrays.equals(types, k.types)
            && Arrays.equals(normalized, k.normalized);
    }

    @Override
    public int hashCode() {
        return hash;
    }
}
