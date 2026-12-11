package org.soutalab.facet.glcompat.streaming;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.lwjgl.opengl.GL15;
import org.lwjgl.opengl.GL30;

import java.nio.ByteBuffer;

import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memAddress0;
import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
import static org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities.memCopy;


public final class StreamingUploader {

    private static final Logger LOGGER = LogManager.getLogger("StreamingUploader");

    public enum UploadStrategy {
        BUFFER_DATA,
        BUFFER_SUB_DATA,
        MAP_BUFFER_RANGE
    }

    private static final int MAP_WRITE_INVALIDATE_BUFFER = GL30.GL_MAP_WRITE_BIT | GL30.GL_MAP_INVALIDATE_BUFFER_BIT;

    /** Set once a mapping failure has been reported; throttles the fallback warning to a single line. */
    private static boolean mapFailureLogged;

    public static int upload(ByteBuffer data, int capacity) {
        return upload(GLStateManager.getInitConfig().getStreamingUploadStrategy(), data, capacity);
    }

    public static int upload(UploadStrategy strategy, ByteBuffer data, int capacity) {
        return upload(EXECUTOR, strategy, data, capacity);
    }

    // Package-private for tests; production callers go through upload(...) which supplies the active backend.
    static int upload(DirectGlExecutor backend, UploadStrategy strategy, ByteBuffer data, int capacity) {
        return switch (strategy) {
            case BUFFER_DATA -> replaceBuffer(backend, data);
            case BUFFER_SUB_DATA -> uploadSubData(backend, data, capacity);
            case MAP_BUFFER_RANGE -> uploadMapped(backend, data, capacity);
            default -> throw new UnsupportedOperationException();
        };
    }

    /** Reallocates the buffer with {@code data}; the new capacity is read back after the call. */
    private static int replaceBuffer(DirectGlExecutor backend, ByteBuffer data) {
        backend.bufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW);
        return data.remaining();
    }

    private static boolean overflows(ByteBuffer data, int capacity) {
        return data.remaining() > capacity;
    }

    private static int uploadSubData(DirectGlExecutor backend, ByteBuffer data, int capacity) {
        if (overflows(data, capacity)) return replaceBuffer(backend, data);
        backend.bufferSubData(GL15.GL_ARRAY_BUFFER, 0, data);
        return capacity;
    }

    private static int uploadMapped(DirectGlExecutor backend, ByteBuffer data, int capacity) {
        if (overflows(data, capacity)) return replaceBuffer(backend, data);
        final int dataSize = data.remaining();
        final long dst = backend.mapBufferRangeAddress(GL15.GL_ARRAY_BUFFER, 0, dataSize, MAP_WRITE_INVALIDATE_BUFFER);
        if (dst == 0L) {
            logMapFailureOnce();
            backend.bufferData(GL15.GL_ARRAY_BUFFER, data, GL15.GL_STREAM_DRAW);
            // Pre-captured size, deliberately not re-read after the fallback call.
            return dataSize;
        }
        memCopy(memAddress0(data), dst, dataSize);
        backend.unmapBuffer(GL15.GL_ARRAY_BUFFER);
        return capacity;
    }

    private static void logMapFailureOnce() {
        if (mapFailureLogged) return;
        // Flag first: even a throwing warn suppresses every later report.
        mapFailureLogged = true;
        LOGGER.warn("glMapBufferRange failed; falling back to bufferData for this streaming upload");
    }
}
