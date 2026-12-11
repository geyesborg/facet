/*
 * Copyright LWJGL. All rights reserved. License terms: https://www.lwjgl.org/license
 */
package org.soutalab.facet.glcompat.gtnh.bytebuf;
/*
 * Minimal subset carried into facet from GTNHLib (LGPL-3.0),
 * GTNewHorizons/GTNHLib (LGPL-3.0).
 * Only the types the converted GLSM front references are carried; the library
 * as a whole is NOT imported. See THIRD_PARTY_NOTICES.md.
 */

import org.soutalab.facet.glcompat.gtnh.lwjgl2.memory.MemoryUtilities;

/**
 * Native block copy. The multi-release split this class once mirrored is
 * gone: every supported runtime takes the same LWJGL copy path, and
 * {@link #classVersion()} only reports which release bucket the runtime
 * falls into for callers that still ask.
 */
final class MultiReleaseMemCopy {

    private MultiReleaseMemCopy() {}

    public static int classVersion() {
        return Runtime.version().feature() >= 17 ? 17 : 8;
    }

    static void copy(long src, long dst, long bytes) {
        MemoryUtilities.memCopy(src, dst, bytes);
    }
}
