package org.soutalab.facet.glcompat.gtnh.bytebuf;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */

import org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities;

/**
 * UTF-8 decoding of native text. As with {@link MultiReleaseMemCopy}, the
 * per-release implementations have collapsed into the single LWJGL-backed
 * path; {@link #classVersion()} remains as a runtime bucket report.
 */
final class MultiReleaseTextDecoding {

    private MultiReleaseTextDecoding() {}

    public static int classVersion() {
        return Runtime.version().feature() >= 17 ? 17 : 8;
    }

    /** Decode {@code length} UTF-8 bytes starting at {@code source}. */
    static String decodeUTF8(long source, int length) {
        return MemoryUtilities.memUTF8(source, length);
    }
}
