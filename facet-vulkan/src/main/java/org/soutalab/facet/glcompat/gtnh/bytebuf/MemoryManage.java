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
 * Supplies the allocator behind {@link MemoryUtilities}' explicit-memory API:
 * a thin adapter onto the maintained LWJGL native allocator.
 */
final class MemoryManage {

    private MemoryManage() {}

    static MemoryUtilities.MemoryAllocator getInstance() {
        return new LwjglAllocator();
    }

    private static final class LwjglAllocator implements MemoryUtilities.MemoryAllocator {

        @Override
        public long malloc(long size) {
            return MemoryUtilities.nmemAlloc(size);
        }

        @Override
        public long calloc(long num, long size) {
            // Single zeroed block of num*size bytes; multiplyExact keeps an
            // overflowing request from wrapping into a small allocation.
            return MemoryUtilities.nmemCalloc(1L, Math.multiplyExact(num, size));
        }

        @Override
        public long realloc(long ptr, long size) {
            return MemoryUtilities.nmemRealloc(ptr, size);
        }

        @Override
        public void free(long ptr) {
            MemoryUtilities.nmemFree(ptr);
        }
    }
}
