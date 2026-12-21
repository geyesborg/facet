package org.soutalab.facet.glcompat.capture;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.PixelUnpackState;

/**
 * Capture-argument access split out of {@link DirectGlCaptureEntry} (issue
 * #449): decoding the raw dispatch slots (float / double bit patterns),
 * wrapping caller memory, and sizing pixel uploads against the recorded
 * unpack state. These helpers are pure functions of their arguments plus
 * the recorded {@link PixelUnpackState}; the entry keeps delegating methods
 * so every existing caller and signature is unchanged.
 */
final class DirectGlCaptureArgs {

    private DirectGlCaptureArgs() {
    }

    static float f(long slot) {
        return Float.intBitsToFloat((int) slot);
    }

    static double d(long slot) {
        return Double.longBitsToDouble(slot);
    }

    static ByteBuffer bytes(long ptr, int size) {
        return ptr == 0L || size <= 0 ? null : MemoryUtil.memByteBuffer(ptr, size);
    }

    static String cString(long ptr) {
        return ptr == 0L ? "" : MemoryUtil.memUTF8(ptr);
    }

    /** Bytes one tex image of this shape carries, honouring the recorded unpack row length. */
    static int texBytes(int format, int type, int width, int height) {
        int comps;
        switch (format) {
            case 0x1903: case 0x1906: case 0x1909: case 0x1902: case 0x8D94: comps = 1; break;
            case 0x190A: case 0x8227: case 0x84F9: comps = 2; break;
            case 0x1907: comps = 3; break;
            default: comps = 4; break;
        }
        int typeSize;
        switch (type) {
            case 0x1403: case 0x1402: case 0x140B: typeSize = 2; break;
            case 0x1405: case 0x1404: case 0x1406: typeSize = 4; break;
            case 0x1407: typeSize = 8; break;
            default: typeSize = 1; break;
        }
        int row = Math.max(width, PixelUnpackState.current().unpackRowLength());
        long size = (long) comps * typeSize * ((long) row * (height - 1) + width);
        return (int) Math.max(1L, Math.min(size, Integer.MAX_VALUE - 8));
    }

    /** Bytes of one glTexSubImage3D upload: the per-image size times the depth, clamped. */
    static int texSubImage3DBytes(long[] c) {
        long perImage = texBytes((int) c[8], (int) c[9], (int) c[5], (int) c[6]);
        long size = perImage * Math.max(0L, c[7]);
        return (int) Math.min(size, Integer.MAX_VALUE - 8);
    }

    /**
     * The client bytes of one pixel upload, for the sub-image routes. With no unpack
     * buffer bound the last argument is the caller's memory and is wrapped directly;
     * with one bound it is an offset into that buffer's recorded storage, resolved the
     * way the readback side resolves a pack offset. Null when the span cannot be
     * resolved - the door then receives no pixels rather than a view over memory that
     * is not the caller's upload.
     */
    static ByteBuffer uploadPixels(long address, int size) {
        if (size <= 0) {
            return null;
        }
        int unpack = PixelUnpackState.current().pixelUnpackBuffer();
        if (unpack > 0) {
            ByteBuffer storage = PixelUnpackState.current().storage(unpack);
            if (storage == null || address < 0L || address + size > storage.capacity()) {
                return null;
            }
            ByteBuffer view = storage.duplicate();
            view.position((int) address);
            view.limit((int) address + size);
            return view.slice();
        }
        return bytes(address, size);
    }
}
