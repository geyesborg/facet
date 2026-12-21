package org.soutalab.facet.glcompat.capture;

import org.soutalab.facet.vulkan.BufferStorageRecord;

/**
 * The {@code glMapBuffer*}/{@code glUnmapBuffer*} route answers split out of
 * {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: the routes work on the
 * already resolved buffer name, so the entry keeps the {@code installed} and
 * bound-target resolution and thin delegating wrappers with the original
 * signatures.
 */
final class DirectGlCaptureBufferRoutes {

    /** Maps the named buffer (or a range of it) through the storage record; 0 is GL's NULL. */
    static long mapBuffer(int name, boolean range, long offset, long length, int access) {
        return BufferStorageRecord.current().mapBufferFor(name, range, offset, length, access);
    }

    /** Unmaps the named buffer through the storage record. */
    static boolean unmapBuffer(int name) {
        return BufferStorageRecord.unmap(name);
    }
}
