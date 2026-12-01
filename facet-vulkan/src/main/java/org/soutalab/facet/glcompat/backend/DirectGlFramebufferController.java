package org.soutalab.facet.glcompat.backend;

import static org.soutalab.facet.glcompat.backend.DirectGlRefusalCensus.Reason.*;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.joml.Matrix4f;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ClearSpec;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.core.state.RenderStateKey;
import org.soutalab.facet.glcompat.GLSMMatrices;
import org.soutalab.facet.vulkan.FramebufferBindings;
import static org.soutalab.facet.glcompat.backend.DirectGlRuntime.*;

/**
 * The framebuffer domain of the direct-GL converter: framebuffer and renderbuffer records,
 * attachment bookkeeping, completeness answers, clear and blit issuance to the sink, and the
 * draw/read buffer modes. Extracted from DirectGlRuntime (split stage 2); the record maps
 * for textures and renderbuffers stay with their owning domains, reached through the shell
 * until those extractions land.
 */
final class DirectGlFramebufferController {

    private final DirectGlRuntime shell;

    private int nextFramebuffer = 1;
    final Map<Integer, DirectGlRecords.Framebuffer> framebuffers = new HashMap<>();
    final Map<Integer, Integer> boundFramebuffers = new HashMap<>(); // target -> fbo id
    int boundRenderbuffer;
    int drawBufferMode = 0x8CE0;
    int readBufferMode = 0x8CE0;

    DirectGlFramebufferController(DirectGlRuntime shell) {
        this.shell = shell;
    }

    public void clear(int mask) {
        int aspects = framebufferAspects(mask);
        clearFramebuffer(aspects, this.shell.stateTracker.clearColor[0], this.shell.stateTracker.clearColor[1], this.shell.stateTracker.clearColor[2],
                this.shell.stateTracker.clearColor[3], (float) this.shell.stateTracker.clearDepth, this.shell.stateTracker.clearStencil);
    }

    void clearBufferfv(int buffer, int drawBuffer, FloatBuffer values) {
        if (drawBuffer != 0) {
            return;
        }
        int offset = values.position();
        if (buffer == 0x1800 && values.remaining() >= 4) { // GL_COLOR
            clearFramebuffer(DirectGlVulkanSink.COLOR_ASPECT, values.get(offset), values.get(offset + 1),
                    values.get(offset + 2), values.get(offset + 3), 0, 0);
        } else if (buffer == 0x1801 && values.hasRemaining()) { // GL_DEPTH
            clearFramebuffer(DirectGlVulkanSink.DEPTH_ASPECT, 0, 0, 0, 0, values.get(offset), 0);
        }
    }

    void clearBufferiv(int buffer, int drawBuffer, IntBuffer values) {
        if (buffer == 0x1802 && drawBuffer == 0 && values.hasRemaining()) { // GL_STENCIL
            clearFramebuffer(DirectGlVulkanSink.STENCIL_ASPECT, 0, 0, 0, 0, 0, values.get(values.position()));
        }
    }

    void clearBufferfi(int buffer, int drawBuffer, float depth, int stencil) {
        if (buffer == 0x84F9 && drawBuffer == 0) { // GL_DEPTH_STENCIL
            clearFramebuffer(DirectGlVulkanSink.DEPTH_ASPECT | DirectGlVulkanSink.STENCIL_ASPECT,
                    0, 0, 0, 0, depth, stencil);
        }
    }

    private void clearFramebuffer(int aspects, float r, float g, float b, float a, float depth, int stencil) {
        if (!this.shell.stateTracker.depthMask) {
            aspects &= ~DirectGlVulkanSink.DEPTH_ASPECT;
        }
        if (this.shell.stateTracker.stencilWriteMask == 0) {
            aspects &= ~DirectGlVulkanSink.STENCIL_ASPECT;
        }
        if (!this.shell.stateTracker.colorMask[0] && !this.shell.stateTracker.colorMask[1] && !this.shell.stateTracker.colorMask[2] && !this.shell.stateTracker.colorMask[3]) {
            aspects &= ~DirectGlVulkanSink.COLOR_ASPECT;
        }
        if (this.shell.sink() == null || aspects == 0) {
            return;
        }
        int drawFramebuffer = boundFramebufferId(GL_DRAW_FRAMEBUFFER);
        long target = ensureSinkFramebuffer(drawFramebuffer);
        if (drawFramebuffer == 0 || target != 0) {
            this.shell.sink().framebufferOps().clearFramebuffer(target, new ClearSpec(aspects, r, g, b, a,
                    Math.clamp(depth, 0.0f, 1.0f), stencil, this.shell.stateTracker.enabledCaps.contains(GL_SCISSOR_TEST),
                    this.shell.stateTracker.scissor[0], this.shell.stateTracker.scissor[1], this.shell.stateTracker.scissor[2], this.shell.stateTracker.scissor[3]));
        }
    }

    private static int framebufferAspects(int mask) {
        int aspects = 0;
        if ((mask & 0x4000) != 0) { // GL_COLOR_BUFFER_BIT
            aspects |= DirectGlVulkanSink.COLOR_ASPECT;
        }
        if ((mask & 0x0100) != 0) { // GL_DEPTH_BUFFER_BIT
            aspects |= DirectGlVulkanSink.DEPTH_ASPECT;
        }
        if ((mask & 0x0400) != 0) { // GL_STENCIL_BUFFER_BIT
            aspects |= DirectGlVulkanSink.STENCIL_ASPECT;
        }
        return aspects;
    }

    public void drawBuffer(int mode) {
        this.drawBufferMode = mode;
        DirectGlRecords.Framebuffer fbo = currentFramebuffer(GL_FRAMEBUFFER);
        if (fbo != null) {
            fbo.drawBuffers.clear();
            fbo.drawBuffers.add(mode);
            pushDrawRouting(fbo);
        }
    }

    public void drawBuffers(int buffer) {
        drawBuffer(buffer);
    }

    public void drawBuffers(IntBuffer bufs) {
        DirectGlRecords.Framebuffer fbo = currentFramebuffer(GL_FRAMEBUFFER);
        if (fbo != null) {
            fbo.drawBuffers.clear();
            IntBuffer view = bufs.duplicate();
            while (view.hasRemaining()) {
                fbo.drawBuffers.add(view.get());
            }
            pushDrawRouting(fbo);
        }
        if (bufs.hasRemaining()) {
            this.drawBufferMode = bufs.get(bufs.position());
        }
    }

    public void drawBuffers(int[] bufs) {
        DirectGlRecords.Framebuffer fbo = currentFramebuffer(GL_FRAMEBUFFER);
        if (fbo != null) {
            fbo.drawBuffers.clear();
            for (int buf : bufs) {
                fbo.drawBuffers.add(buf);
            }
            pushDrawRouting(fbo);
        }
        if (bufs.length > 0) {
            this.drawBufferMode = bufs[0];
        }
    }

    public void readBuffer(int mode) {
        this.readBufferMode = mode;
    }

    DirectGlRecords.Framebuffer currentFramebuffer(int target) {
        int id = this.boundFramebuffers.getOrDefault(
                target == GL_FRAMEBUFFER ? GL_DRAW_FRAMEBUFFER : target, 0);
        if (target == GL_FRAMEBUFFER) {
            id = this.boundFramebuffers.getOrDefault(GL_DRAW_FRAMEBUFFER,
                    this.boundFramebuffers.getOrDefault(GL_FRAMEBUFFER, 0));
        }
        return id == 0 ? null : this.framebuffers.get(id);
    }

    int boundFramebufferId(int target) {
        if (target == GL_FRAMEBUFFER) {
            return this.boundFramebuffers.getOrDefault(GL_DRAW_FRAMEBUFFER,
                    this.boundFramebuffers.getOrDefault(GL_FRAMEBUFFER, 0));
        }
        return this.boundFramebuffers.getOrDefault(target, 0);
    }

    /**
     * Whether the framebuffer bound for drawing is the game's main render target, in the
     * backend's own classification: {@link FramebufferBindings} records, at GL-name level, the
     * bound draw name and whether the routing owner calls that binding the main one (the
     * framebuffer mixin's identity report, or a raw registration resolving to the game
     * identity). The name is deliberately not cached here - the mixin keys its classification
     * by object identity precisely because the name behind one framebuffer can move - so the
     * answer is read from the binding record at draw time. The recorded name must also match
     * this runtime's own bound id: if the two binding records ever disagree, the draw keeps
     * the realization path rather than being rerouted on a classification made for another
     * binding.
     */
    boolean boundDrawIsGameMainTarget(int fboId) {
        FramebufferBindings bindings = FramebufferBindings.current();
        return bindings.drawIsMain() && bindings.drawFramebuffer() == fboId;
    }

    // -- framebuffers / renderbuffers ------------------------------------------------------------

    public int genFramebuffers() {
        int id = this.nextFramebuffer++;
        this.framebuffers.put(id, new DirectGlRecords.Framebuffer());
        return id;
    }

    public int createFramebuffers() {
        return genFramebuffers();
    }

    public void deleteFramebuffers(int framebuffer) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.remove(framebuffer);
        if (rec != null && rec.sinkCreated && this.shell.sink() != null) {
            this.shell.sink().framebufferOps().destroyFramebuffer(rec.sinkId);
        }
        this.boundFramebuffers.values().removeIf(id -> id == framebuffer);
    }

    public boolean isFramebuffer(int framebuffer) {
        return this.framebuffers.containsKey(framebuffer);
    }

    public void bindFramebuffer(int target, int framebuffer) {
        if (target == GL_FRAMEBUFFER) {
            bindFramebuffer(GL_READ_FRAMEBUFFER, framebuffer);
            bindFramebuffer(GL_DRAW_FRAMEBUFFER, framebuffer);
            return;
        }
        if (framebuffer == 0) {
            this.boundFramebuffers.remove(target);
        } else {
            this.boundFramebuffers.put(target, framebuffer);
        }
    }

    private void attachTexture(int fboId, int attachment, int texture, int level) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.get(fboId);
        if (rec == null) {
            return;
        }
        rec.renderbufferAttachments.remove(attachment);
        if (texture == 0) {
            rec.textureAttachments.remove(attachment);
        } else {
            rec.textureAttachments.put(attachment, texture);
        }
        invalidateFramebuffer(rec);
    }

    private void attachRenderbuffer(int fboId, int attachment, int renderbuffer) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.get(fboId);
        if (rec == null) {
            return;
        }
        rec.textureAttachments.remove(attachment);
        if (renderbuffer == 0) {
            rec.renderbufferAttachments.remove(attachment);
        } else {
            rec.renderbufferAttachments.put(attachment, renderbuffer);
        }
        invalidateFramebuffer(rec);
    }

    private void invalidateFramebuffer(DirectGlRecords.Framebuffer rec) {
        if (rec.sinkCreated && this.shell.sink() != null) {
            this.shell.sink().framebufferOps().destroyFramebuffer(rec.sinkId);
        }
        rec.sinkCreated = false;
        rec.sinkId = 0L;
        updateFramebufferExtent(rec);
    }

    private void updateFramebufferExtent(DirectGlRecords.Framebuffer rec) {
        int width = Integer.MAX_VALUE, height = Integer.MAX_VALUE;
        for (int textureId : rec.textureAttachments.values()) {
            DirectGlRecords.Texture texture = this.shell.resourceStore.textures.get(textureId);
            if (texture != null) {
                width = Math.min(width, texture.width);
                height = Math.min(height, texture.height);
            }
        }
        for (int rbId : rec.renderbufferAttachments.values()) {
            DirectGlRecords.Renderbuffer rb = this.shell.resourceStore.renderbuffers.get(rbId);
            if (rb != null) {
                width = Math.min(width, rb.width);
                height = Math.min(height, rb.height);
            }
        }
        rec.width = width == Integer.MAX_VALUE ? 0 : width;
        rec.height = height == Integer.MAX_VALUE ? 0 : height;
    }

    public void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        attachTexture(boundFramebufferId(target), attachment, texture, level);
    }

    public void framebufferTexture(int target, int attachment, int texture, int level) {
        attachTexture(boundFramebufferId(target), attachment, texture, level);
    }

    public void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        attachTexture(boundFramebufferId(target), attachment, texture, level);
    }

    public void framebufferTexture3D(int target, int attachment, int textarget, int texture, int level,
                                     int zoffset) {
        attachTexture(boundFramebufferId(target), attachment, texture, level);
    }

    public void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        attachTexture(boundFramebufferId(target), attachment, texture, level);
    }

    public void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        attachTexture(framebuffer, attachment, texture, level);
    }

    public void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget,
                                        int renderbuffer) {
        attachRenderbuffer(boundFramebufferId(target), attachment, renderbuffer);
    }

    public int checkFramebufferStatus(int target) {
        DirectGlRecords.Framebuffer rec = currentFramebuffer(target);
        if (rec == null) {
            return GL_FRAMEBUFFER_COMPLETE; // the default framebuffer is always complete
        }
        boolean any = !rec.textureAttachments.isEmpty() || !rec.renderbufferAttachments.isEmpty();
        return any && rec.width > 0 ? GL_FRAMEBUFFER_COMPLETE
                : GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT;
    }

    public int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        DirectGlRecords.Framebuffer rec = currentFramebuffer(target);
        if (rec == null) {
            return 0;
        }
        // GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE (0x8CD0): TEXTURE 0x1702 / RENDERBUFFER 0x8D41
        if (pname == 0x8CD0) {
            if (rec.textureAttachments.containsKey(attachment)) {
                return 0x1702;
            }
            if (rec.renderbufferAttachments.containsKey(attachment)) {
                return GL_RENDERBUFFER;
            }
            return 0;
        }
        // GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME (0x8CD1)
        if (pname == 0x8CD1) {
            Integer texture = rec.textureAttachments.get(attachment);
            if (texture != null) {
                return texture;
            }
            return rec.renderbufferAttachments.getOrDefault(attachment, 0);
        }
        return 0;
    }

    public void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0,
                                int dstX1, int dstY1, int mask, int filter) {
        blitNamedFramebuffer(boundFramebufferId(GL_READ_FRAMEBUFFER), boundFramebufferId(GL_DRAW_FRAMEBUFFER),
                srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    public void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0,
                                     int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1,
                                     int mask, int filter) {
        int aspects = framebufferAspects(mask);
        if (this.shell.sink() == null || aspects == 0 || (filter != 0x2600 && filter != 0x2601)) {
            return;
        }
        long source = ensureSinkFramebuffer(readFramebuffer);
        long destination = ensureSinkFramebuffer(drawFramebuffer);
        if ((readFramebuffer == 0 || source != 0) && (drawFramebuffer == 0 || destination != 0)) {
            this.shell.sink().framebufferOps().blitFramebuffer(source, destination, new BlitRegion(
                    srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, aspects, filter == 0x2601));
        }
    }

    public void namedFramebufferReadBuffer(int framebuffer, int mode) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.get(framebuffer);
        if (rec != null) {
            rec.readBuffer = mode;
        }
    }

    public void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.get(framebuffer);
        if (rec != null) {
            rec.drawBuffers.clear();
            IntBuffer view = bufs.duplicate();
            while (view.hasRemaining()) {
                rec.drawBuffers.add(view.get());
            }
            pushDrawRouting(rec);
        }
    }

    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        // GPU-held content is not read back in this stage; zero-fill (see getTexImage).
        this.shell.resourceStore.getTexImage(GL_TEXTURE_2D, 0, format, type, pixels);
    }

    public void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        if (pixels != null) {
            FloatBuffer view = pixels.duplicate();
            while (view.hasRemaining()) {
                view.put(0f);
            }
        }
    }

    public void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        if (pixels != null) {
            IntBuffer view = pixels.duplicate();
            while (view.hasRemaining()) {
                view.put(0);
            }
        }
    }

    public void readPixels(int x, int y, int width, int height, int format, int type,
                           long pixelBufferOffset) {
    }

    public int genRenderbuffers() {
        int id = this.shell.resourceStore.nextRenderbuffer++;
        this.shell.resourceStore.renderbuffers.put(id, new DirectGlRecords.Renderbuffer());
        return id;
    }

    public void deleteRenderbuffers(int renderbuffer) {
        DirectGlRecords.Renderbuffer rec = this.shell.resourceStore.renderbuffers.remove(renderbuffer);
        if (rec != null) {
            for (DirectGlRecords.Framebuffer fbo : this.framebuffers.values()) {
                if (fbo.renderbufferAttachments.values().removeIf(id -> id == renderbuffer)) {
                    invalidateFramebuffer(fbo);
                }
            }
            if (this.shell.sink() != null && rec.sinkTextureId != 0L) {
                this.shell.sink().textureOps().destroyTexture(rec.sinkTextureId);
            }
        }
        if (this.boundRenderbuffer == renderbuffer) {
            this.boundRenderbuffer = 0;
        }
    }

    public boolean isRenderbuffer(int renderbuffer) {
        return this.shell.resourceStore.renderbuffers.containsKey(renderbuffer);
    }

    public void bindRenderbuffer(int target, int renderbuffer) {
        this.boundRenderbuffer = renderbuffer;
    }

    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        renderbufferStorageMultisample(target, 0, internalformat, width, height);
    }

    public void renderbufferStorageMultisample(int target, int samples, int internalformat,
                                               int width, int height) {
        DirectGlRecords.Renderbuffer rec = this.shell.resourceStore.renderbuffers.get(this.boundRenderbuffer);
        if (rec == null) {
            return;
        }
        long previous = rec.sinkTextureId;
        rec.sinkTextureId = this.shell.sink() == null || width <= 0 || height <= 0 ? 0L
                : this.shell.sink().textureOps().createTexture2D(width, height, internalformat, 1);
        rec.internalFormat = internalformat;
        rec.width = width;
        rec.height = height;
        rec.samples = samples;
        for (DirectGlRecords.Framebuffer fbo : this.framebuffers.values()) {
            if (fbo.renderbufferAttachments.containsValue(this.boundRenderbuffer)) {
                invalidateFramebuffer(fbo);
            }
        }
        if (this.shell.sink() != null && previous != 0L) {
            this.shell.sink().textureOps().destroyTexture(previous);
        }
    }

    /**
     * Ensures the sink side of a custom framebuffer exists: its color/depth attachments are the
     * sink ids of the attached textures (or renderbuffer textures), created on first use and
     * recreated whenever the attachment set changes.
     *
     * @return the sink framebuffer id, or 0 when the framebuffer is the default one / unusable
     */
    long ensureSinkFramebuffer(int fboId) {
        DirectGlRecords.Framebuffer rec = this.framebuffers.get(fboId);
        if (rec == null || this.shell.sink() == null) {
            return 0L;
        }
        if (rec.sinkCreated) {
            return rec.sinkId;
        }
        // The sink framebuffer carries every colour attachment point, in point order:
        // the array is sized by the highest point the guest attached to, and a point
        // whose texture has no sink image yet (or was never attached) stays 0 - the
        // sink reads that as a point with no image, refused only if a routing names it.
        int highestPoint = -1;
        for (int attachment : rec.textureAttachments.keySet()) {
            if (attachment >= GL_COLOR_ATTACHMENT0) {
                highestPoint = Math.max(highestPoint, attachment - GL_COLOR_ATTACHMENT0);
            }
        }
        for (int attachment : rec.renderbufferAttachments.keySet()) {
            if (attachment >= GL_COLOR_ATTACHMENT0) {
                highestPoint = Math.max(highestPoint, attachment - GL_COLOR_ATTACHMENT0);
            }
        }
        long[] colorSinkIds = new long[highestPoint + 1];
        long depthSinkId = 0L;
        for (Map.Entry<Integer, Integer> entry : rec.textureAttachments.entrySet()) {
            long sinkId = sinkTextureId(entry.getValue());
            if (entry.getKey() == GL_DEPTH_ATTACHMENT || entry.getKey() == GL_DEPTH_STENCIL_ATTACHMENT) {
                depthSinkId = sinkId;
            } else if (entry.getKey() >= GL_COLOR_ATTACHMENT0) {
                colorSinkIds[entry.getKey() - GL_COLOR_ATTACHMENT0] = sinkId;
            }
        }
        for (Map.Entry<Integer, Integer> entry : rec.renderbufferAttachments.entrySet()) {
            DirectGlRecords.Renderbuffer rb = this.shell.resourceStore.renderbuffers.get(entry.getValue());
            if (rb == null) {
                continue;
            }
            if (entry.getKey() == GL_DEPTH_ATTACHMENT || entry.getKey() == GL_DEPTH_STENCIL_ATTACHMENT) {
                depthSinkId = rb.sinkTextureId;
            } else if (entry.getKey() >= GL_COLOR_ATTACHMENT0) {
                colorSinkIds[entry.getKey() - GL_COLOR_ATTACHMENT0] = rb.sinkTextureId;
            }
        }
        updateFramebufferExtent(rec);
        if (rec.width <= 0 || rec.height <= 0) {
            return 0L;
        }
        rec.sinkId = this.shell.sink().framebufferOps().createFramebuffer(
                colorSinkIds, depthSinkId, rec.width, rec.height);
        rec.sinkCreated = rec.sinkId != 0L;
        if (rec.sinkCreated) {
            pushDrawRouting(rec);
        }
        return rec.sinkId;
    }

    /**
     * The framebuffer's draw buffers resolved to the sink's routing form: entry i is
     * the attachment point fragment output location i lands on, or -1 where the draw
     * buffer is GL_NONE (or names no colour point - a value GL itself rejects, answered
     * here as a discard rather than a reroute). A framebuffer whose draw buffers were
     * never set routes by GL's default: the single entry for colour attachment 0.
     */
    private static int[] drawRoutingOf(DirectGlRecords.Framebuffer rec) {
        List<Integer> buffers = rec.drawBuffers.isEmpty()
                ? List.of(GL_COLOR_ATTACHMENT0) : rec.drawBuffers;
        int[] routing = new int[buffers.size()];
        for (int i = 0; i < routing.length; i++) {
            int buffer = buffers.get(i);
            routing[i] = buffer >= GL_COLOR_ATTACHMENT0 && buffer < GL_COLOR_ATTACHMENT0 + 32
                    ? buffer - GL_COLOR_ATTACHMENT0 : -1;
        }
        return routing;
    }

    /** Pushes the framebuffer's current draw routing to its sink framebuffer, once it exists. */
    private void pushDrawRouting(DirectGlRecords.Framebuffer rec) {
        if (rec.sinkCreated && this.shell.sink() != null) {
            this.shell.sink().framebufferOps().setDrawBuffers(rec.sinkId, drawRoutingOf(rec));
        }
    }

    /** The sink texture id for a GL texture name, creating the sink texture if it has storage. */
    long sinkTextureId(int textureId) {
        DirectGlRecords.Texture rec = this.shell.resourceStore.textures.get(textureId);
        if (rec == null) {
            return 0L;
        }
        if (!rec.sinkCreated && this.shell.sink() != null && rec.width > 0) {
            rec.sinkId = this.shell.sink().textureOps().createTexture2D(rec.width, rec.height,
                    rec.internalFormat, 1);
            rec.sinkCreated = true;
        }
        return rec.sinkCreated ? rec.sinkId : 0L;
    }
}
