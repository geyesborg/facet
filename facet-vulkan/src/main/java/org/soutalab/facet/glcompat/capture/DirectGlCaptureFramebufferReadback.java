package org.soutalab.facet.glcompat.capture;

import java.nio.ByteBuffer;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.BufferStorageRecord;
import org.soutalab.facet.vulkan.FramebufferAttachmentTable;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.GlsmBufferState;
import org.soutalab.facet.vulkan.TextureCaptureStore;

/**
 * The framebuffer blit / readback notes split out of {@link DirectGlCaptureEntry}
 * (issue #449; the section was ported from the monolith as E4-b2).
 *
 * <p>Pure structural split, no behaviour change: the depth-blit serve, the
 * {@code glReadPixels} serve (client-pointer and pixel-pack-buffer forms) and their
 * bounded refusal/shape notes keep the same seats, counters and log lines. The owning
 * entry holds one instance and delegates; per-entry counters live here, the static
 * shape censuses and refusal counter stay static as before.
 */
final class DirectGlCaptureFramebufferReadback {

    private int blitDepthRequests;
    private int blitUnservedRequests;
    private int readPixelsEntries;
    private int readPixelsCalls;
    private int pixelBufferRefusals;
    private static int readPixelsRefusals;
    private static final java.util.Set<String> BLIT_DEPTH_SHAPES = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static final java.util.Set<String> BLIT_UNSERVED_SHAPES = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private void noteUnservedBlit(int srcX0, int srcY0, int srcX1, int srcY1,
            int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        this.blitUnservedRequests++;
        String bits = (mask & 0x00004000) != 0
                ? ((mask & 0x00000400) != 0 ? "color+stencil" : "color")
                : "stencil";
        String key = bits + "/" + (srcX1 - srcX0) + "x" + (srcY1 - srcY0)
                + "->" + (dstX1 - dstX0) + "x" + (dstY1 - dstY0)
                + "/filter=0x" + Integer.toHexString(filter)
                + "/readFbo=" + FramebufferBindings.current().readFramebuffer() + "/drawFbo=" + FramebufferBindings.current().drawFramebuffer();
        if (BLIT_UNSERVED_SHAPES.size() < 8 && BLIT_UNSERVED_SHAPES.add(key)) {
            System.out.println("[Facet] FACET_BLIT_UNSERVED glBlitFramebuffer bits=" + bits
                    + " source=" + srcX0 + "," + srcY0 + " " + (srcX1 - srcX0) + "x" + (srcY1 - srcY0)
                    + " dest=" + dstX0 + "," + dstY0 + " " + (dstX1 - dstX0) + "x" + (dstY1 - dstY0)
                    + " readFbo=" + FramebufferBindings.current().readFramebuffer() + " drawFbo=" + FramebufferBindings.current().drawFramebuffer()
                    + " requests=" + this.blitUnservedRequests
                    + " site=[" + DirectGlCaptureEntry.callSite(8) + "]");
        }
    }

    void noteBlitFramebuffer(DirectGlCaptureEntry entry, int srcX0, int srcY0, int srcX1, int srcY1,
            int dstX0, int dstY0, int dstX1, int dstY1, int mask, int filter) {
        if ((mask & (0x00004000 | 0x00000400)) != 0) {
            noteUnservedBlit(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
        }
        if ((mask & 0x00000100) == 0) {
            return;
        }
        this.blitDepthRequests++;
        int sourceTexture = FramebufferAttachmentTable.current().depthTexture(FramebufferBindings.current().readFramebuffer());
        int destTexture = FramebufferAttachmentTable.current().depthTexture(FramebufferBindings.current().drawFramebuffer());
        int width = srcX1 - srcX0;
        int height = srcY1 - srcY0;
        String servedFrom;
        if (sourceTexture == 0 || destTexture == 0) {
            servedFrom = "refused-depth-unrecorded: readFbo=" + FramebufferBindings.current().readFramebuffer() + " drawFbo=" + FramebufferBindings.current().drawFramebuffer()
                    + " sourceTexture=" + sourceTexture + " destTexture=" + destTexture;
        } else if (width <= 0 || height <= 0 || dstX1 - dstX0 != width || dstY1 - dstY0 != height
                || filter != 0x2600) {
            servedFrom = "refused-depth-shape: src=" + width + "x" + height + " dst=" + (dstX1 - dstX0) + "x"
                    + (dstY1 - dstY0) + " filter=0x" + Integer.toHexString(filter)
                    + " (only an equal-extent NEAREST depth blit is a copy)";
        } else {
            try {
                Object backend = org.soutalab.facet.vulkan.FacetBackends.current();
                servedFrom = DirectGlCaptureEntry.vulkanBackend() != null
                        ? DirectGlCaptureEntry.vulkanBackend().facet$serveDepthCopy(sourceTexture, destTexture, srcX0, srcY0, width, height,
                                dstX0, dstY0)
                        : "refused-no-vulkan-backend";
            } catch (RuntimeException | LinkageError error) {
                servedFrom = "refused-serve-failed: " + error;
            }
            if ("served".equals(servedFrom)) {
                servedFrom = "native-depth";
            }
        }
        String key = width + "x" + height + "/readFbo=" + FramebufferBindings.current().readFramebuffer() + "/drawFbo=" + FramebufferBindings.current().drawFramebuffer()
                + "/" + servedFrom;
        if (BLIT_DEPTH_SHAPES.size() < 8 && BLIT_DEPTH_SHAPES.add(key)) {
            System.out.println("[Facet] FACET_BLIT_DEPTH glBlitFramebuffer"
                    + " source=" + srcX0 + "," + srcY0 + " " + width + "x" + height
                    + " dest=" + dstX0 + "," + dstY0
                    + " readFbo=" + FramebufferBindings.current().readFramebuffer() + " drawFbo=" + FramebufferBindings.current().drawFramebuffer()
                    + " servedFrom=" + servedFrom + " requests=" + this.blitDepthRequests
                    + " site=[" + DirectGlCaptureEntry.callSite(8) + "]");
        }
    }

    void serveReadPixels(DirectGlCaptureEntry entry, int x, int y, int width, int height, int format, int type, long address) {
        if (this.readPixelsEntries < 6) {
            this.readPixelsEntries++;
            System.out.println("[Facet] FACET_READ_PIXELS_ENTRY readFbo=" + FramebufferBindings.current().readFramebuffer()
                    + " rect=" + x + "," + y + " " + width + "x" + height
                    + " format=0x" + Integer.toHexString(format) + " type=0x" + Integer.toHexString(type));
        }
        if (entry.pixelPackBuffer > 0) {
            serveReadPixelsIntoPackBuffer(entry, x, y, width, height, format, type, address);
            this.readPixelsCalls++;
            return;
        }
        try {
            Object backend = org.soutalab.facet.vulkan.FacetBackends.current();
            boolean served = DirectGlCaptureEntry.vulkanBackend() != null
                    && DirectGlCaptureEntry.vulkanBackend().facet$readPixels(FramebufferBindings.current().readFramebuffer(), x, y, width, height, format, type, address);
            if (!served && readPixelsRefusals < 8) {
                readPixelsRefusals++;
                System.out.println("[Facet] FACET_READ_PIXELS refused readFbo=" + FramebufferBindings.current().readFramebuffer()
                        + " rect=" + x + "," + y + " " + width + "x" + height
                        + " format=0x" + Integer.toHexString(format) + " type=0x" + Integer.toHexString(type)
                        + " backend=" + (backend == null ? "none" : backend.getClass().getSimpleName()));
            }
            this.readPixelsCalls++;
        } catch (RuntimeException | LinkageError error) {
            if (readPixelsRefusals < 8) {
                readPixelsRefusals++;
                System.out.println("[Facet] FACET_READ_PIXELS failed: " + error);
            }
        }
    }

    /** The bounded FACET_PBO_REFUSED note: the first few refusals are logged, all are counted here. */
    private void notePboRefusal(String refusal) {
        if (this.pixelBufferRefusals < 8) {
            this.pixelBufferRefusals++;
            System.out.println("[Facet] FACET_PBO_REFUSED " + refusal);
        }
    }

    /**
     * A {@code glReadPixels} with {@code GL_PIXEL_PACK_BUFFER} bound: the address argument is an
     * offset into the bound buffer, and the destination is that buffer's recorded storage - the
     * same resolution {@link DirectGlCaptureEntry#serveGetTexImage} makes for its pack form. The offset is never
     * dereferenced as a client pointer (the audit #360 refusal this replaces); it is resolved
     * against the buffer's recorded size and the backend's capacity form carries the bound to
     * the write seat, so a rectangle that does not fit is a counted refusal, never a write past
     * the storage's end. A bound buffer with no recorded storage, or an offset outside its
     * recorded size, is likewise a counted refusal - nothing is zero-filled in its place.
     * Content only the GPU holds stays the backend's refusal, exactly as the client-pointer
     * form answers it. A served readback is a write to the buffer's content, so the storage's
     * generation is bumped: adopted copies of the buffer read as stale, and a following map of
     * the buffer (which returns this same storage) observes the pixels.
     */
    private void serveReadPixelsIntoPackBuffer(DirectGlCaptureEntry entry, int x, int y, int width, int height, int format, int type, long offset) {
        ByteBuffer storage = GlsmBufferState.current().storage(entry.pixelPackBuffer);
        int logicalSize = storage == null ? 0
                : BufferStorageRecord.current().logicalSizeOf(entry.pixelPackBuffer, storage.capacity());
        long capacity = storage == null ? -1L : TextureCaptureStore.packReadbackCapacity(logicalSize, offset);
        if (capacity < 0L) {
            notePboRefusal("glReadPixels with a pixel pack buffer bound (buffer=" + entry.pixelPackBuffer
                    + " offset=" + offset + "): " + (storage == null
                            ? "the bound buffer has no recorded storage to resolve the offset against"
                            : "the offset is outside the buffer's recorded size " + logicalSize));
            return;
        }
        try {
            boolean served = DirectGlCaptureEntry.vulkanBackend() != null
                    && DirectGlCaptureEntry.vulkanBackend().facet$readPixels(FramebufferBindings.current().readFramebuffer(),
                            x, y, width, height, format, type, MemoryUtil.memAddress(storage) + offset, capacity);
            if (served) {
                GlsmBufferState.current().noteStorageWrite(entry.pixelPackBuffer);
            } else if (readPixelsRefusals < 8) {
                readPixelsRefusals++;
                System.out.println("[Facet] FACET_READ_PIXELS refused into pack buffer=" + entry.pixelPackBuffer
                        + " offset=" + offset + " rect=" + x + "," + y + " " + width + "x" + height
                        + " format=0x" + Integer.toHexString(format) + " type=0x" + Integer.toHexString(type));
            }
        } catch (RuntimeException | LinkageError error) {
            if (readPixelsRefusals < 8) {
                readPixelsRefusals++;
                System.out.println("[Facet] FACET_READ_PIXELS failed into pack buffer=" + entry.pixelPackBuffer
                        + ": " + error);
            }
        }
    }
}
