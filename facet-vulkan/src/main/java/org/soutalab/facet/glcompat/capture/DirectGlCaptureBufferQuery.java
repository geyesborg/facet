package org.soutalab.facet.glcompat.capture;

import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.BufferStorageRecord;
import org.soutalab.facet.vulkan.GlsmBufferState;
import org.soutalab.facet.vulkan.NativeGeometryBuffer;

import java.nio.ByteBuffer;

/**
 * The {@code glGetNamedBufferParameter*} answers split out of
 * {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: {@code GL_BUFFER_SIZE} still
 * answers from the native buffer's byte size when one is registered, else from
 * the recorded storage's logical size, any other pname still answers 0, a
 * lookup failure still answers 0, and the owning entry keeps a thin delegating
 * wrapper with the original signature.
 */
final class DirectGlCaptureBufferQuery {

    /** The named buffer-parameter query: GL_BUFFER_SIZE from the record, else 0. */
    static void getNamedBufferParameter(int name, int pname, long out, boolean wide) {
        if (out == 0L) {
            return;
        }
        long size = 0L;
        try {
            NativeGeometryBuffer nativeBuffer = NativeGeometryBuffer.find(name);
            if (nativeBuffer != null) {
                size = nativeBuffer.byteSize();
            } else {
                ByteBuffer storage = GlsmBufferState.current().storage(name);
                size = storage == null ? 0L
                        : BufferStorageRecord.current().logicalSizeOf(name, storage.capacity());
            }
        } catch (RuntimeException error) {
            size = 0L;
        }
        long value = pname == 0x8764 ? size : 0L; // GL_BUFFER_SIZE
        if (wide) {
            MemoryUtil.memPutLong(out, value);
        } else {
            MemoryUtil.memPutInt(out, (int) value);
        }
    }
}
