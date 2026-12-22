package org.soutalab.facet.glcompat.capture;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.CaptureSpanDump;
import org.soutalab.facet.vulkan.BufferStorageRecord;
import org.soutalab.facet.vulkan.GlsmBufferState;
import org.soutalab.facet.vulkan.NativeGeometryBuffer;

/**
 * The buffer route answers split out of {@link DirectGlCaptureEntry} (issue #449):
 * map/unmap, the sub-data mirror write, the zero-fill clear, the mirror readback
 * and the mirror-to-mirror copy.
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

    /**
     * Writes into the storage {@code glBufferData} allocated, which is what the mirrored
     * meshes are read from (the post-name-resolution body of the entry's sub-data doors).
     */
    static void bufferSubData(int name, long offset, long size, long data) {
        // The one funnel every sub-data door passes (target dispatch, named
        // and transformer routes alike): the capture-span census copies the
        // payload here, at call time, ahead of the mirror and executor reads.
        if (CaptureSpanDump.enabled()) {
            CaptureSpanDump.noteBufferSubData(name, offset, size, data);
        }
        NativeGeometryBuffer nativeBuffer = NativeGeometryBuffer.find(name);
        if (nativeBuffer != null) {
            if (data != 0L && size > 0 && offset >= 0 && size <= nativeBuffer.byteSize()
                    && offset <= nativeBuffer.byteSize() - size) {
                nativeBuffer.write(offset, MemoryUtil.memByteBuffer(data, (int) size));
            }
            return;
        }
        ByteBuffer storage = GlsmBufferState.current().storage(name);
        int logicalSize = BufferStorageRecord.current().logicalSizeOf(name, storage == null ? 0 : storage.capacity());
        if (storage == null || data == 0L || BufferStorageRecord.mapRangeOffset(offset, size, logicalSize) < 0L) {
            return;
        }
        ByteBuffer source = MemoryUtil.memByteBuffer(data, (int) size);
        int position = storage.position();
        storage.position((int) offset);
        storage.put(source);
        storage.position(position);
        // The write lands in the mirror only (this route never forwards to the resource
        // store), so it is recorded on the mirror's generation: an adopted copy of this
        // buffer reads as stale from here and is re-adopted at the next point of need.
        // The range is named, so the adoption's repair copies only this range instead
        // of re-adopting the whole buffer (shadow-diff-sync ruling, 2026-12-01).
        GlsmBufferState.current().noteStorageWrite(name, offset, size);
    }

    /** Unmaps the named buffer through the storage record. */
    static boolean unmapBuffer(int name) {
        return BufferStorageRecord.unmap(name);
    }

    /**
     * The zero fill behind {@code glClearBufferData/SubData} and their named forms: a null
     * clear value zeroes the bytes whatever the internal format's component layout is. A
     * non-zero value stays untouched.
     */
    static void clearBuffer(int name, long offset, long size, long data) {
        if (data != 0L || name == 0) {
            return;
        }
        long capacity;
        try {
            NativeGeometryBuffer nativeBuffer = NativeGeometryBuffer.find(name);
            if (nativeBuffer != null) {
                capacity = nativeBuffer.byteSize();
                if (offset < 0L || offset >= capacity) {
                    return;
                }
                if (size <= 0L) {
                    size = capacity - offset;
                }
                if (BufferStorageRecord.mapRangeOffset(offset, size, capacity) < 0L) {
                    return;
                }
                byte[] zeros = new byte[(int) Math.min(size, 1 << 16)];
                long written = 0L;
                while (written < size) {
                    int chunk = (int) Math.min(size - written, zeros.length);
                    nativeBuffer.write(offset + written, java.nio.ByteBuffer.wrap(zeros, 0, chunk));
                    written += chunk;
                }
                return;
            }
        } catch (RuntimeException error) {
            return;
        }
        ByteBuffer storage = GlsmBufferState.current().storage(name);
        if (storage == null) {
            return;
        }
        capacity = BufferStorageRecord.current().logicalSizeOf(name, storage.capacity());
        if (offset < 0L || offset >= capacity) {
            return;
        }
        if (size <= 0L) {
            size = capacity - offset;
        }
        if (BufferStorageRecord.mapRangeOffset(offset, size, capacity) < 0L) {
            return;
        }
        MemoryUtil.memSet(MemoryUtil.memAddress(storage) + offset, 0, size);
    }

    /** Reads a byte range out of the named buffer's mirror into the caller's address. */
    static void readBuffer(int name, long offset, long size, long out) {
        if (name == 0 || out == 0L || offset < 0L || size <= 0L) {
            return;
        }
        ByteBuffer view;
        long capacity;
        try {
            NativeGeometryBuffer nativeBuffer = NativeGeometryBuffer.find(name);
            view = nativeBuffer != null ? nativeBuffer.compatibilityView() : GlsmBufferState.current().storage(name);
            if (view == null) {
                return;
            }
            capacity = nativeBuffer != null ? view.capacity()
                    : BufferStorageRecord.current().logicalSizeOf(name, view.capacity());
        } catch (RuntimeException error) {
            return;
        }
        if (BufferStorageRecord.mapRangeOffset(offset, size, capacity) < 0L) {
            return;
        }
        MemoryUtil.memCopy(MemoryUtil.memAddress(view) + offset, out, size);
    }

    /** Copies a byte range between the two named buffer mirrors. */
    static void copyBuffer(int readName, int writeName, long readOffset, long writeOffset, long size) {
        if (readName == 0 || writeName == 0 || readOffset < 0L || writeOffset < 0L || size <= 0L) {
            return;
        }
        ByteBuffer source;
        long readCapacity;
        try {
            NativeGeometryBuffer nativeRead = NativeGeometryBuffer.find(readName);
            source = nativeRead != null ? nativeRead.compatibilityView() : GlsmBufferState.current().storage(readName);
            if (source == null) {
                return;
            }
            readCapacity = nativeRead != null ? source.capacity()
                    : BufferStorageRecord.current().logicalSizeOf(readName, source.capacity());
        } catch (RuntimeException error) {
            return;
        }
        if (BufferStorageRecord.mapRangeOffset(readOffset, size, readCapacity) < 0L) {
            return;
        }
        ByteBuffer slice = source.duplicate();
        slice.position((int) readOffset);
        slice.limit((int) (readOffset + size));
        slice = slice.slice();
        try {
            NativeGeometryBuffer nativeWrite = NativeGeometryBuffer.find(writeName);
            if (nativeWrite != null) {
                if (BufferStorageRecord.mapRangeOffset(writeOffset, size, nativeWrite.byteSize()) >= 0L) {
                    nativeWrite.write(writeOffset, slice);
                }
                return;
            }
            ByteBuffer destination = GlsmBufferState.current().storage(writeName);
            if (destination != null && BufferStorageRecord.mapRangeOffset(writeOffset, size,
                    BufferStorageRecord.current().logicalSizeOf(writeName, destination.capacity())) >= 0L) {
                ByteBuffer out = destination.duplicate();
                out.position((int) writeOffset);
                out.put(slice);
                // The destination write lands in the mirror only, like the sub-data
                // route's: without this record an adopted copy of the destination
                // never read as stale and kept serving the pre-copy bytes (the copy
                // seat was the one mirror write with no generation record).
                GlsmBufferState.current().noteStorageWrite(writeName, writeOffset, size);
            }
        } catch (RuntimeException ignored) {
            // A closed or mapped destination keeps its previous content, as the GL copy would have refused.
        }
    }
}
