package org.soutalab.celtium.glcompat.backend;

import static org.soutalab.celtium.glcompat.backend.DirectGlRefusalCensus.Reason.*;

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
import java.util.Map;
import java.util.Set;

import org.joml.Matrix4f;
import org.soutalab.celtium.core.glcompat.ComputeProgramHandle;
import org.soutalab.celtium.core.glcompat.DirectGlDrawState;
import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink;
import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink.BlitRegion;
import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink.ClearSpec;
import org.soutalab.celtium.core.glcompat.DrawCommand;
import org.soutalab.celtium.core.glcompat.IndexSpan;
import org.soutalab.celtium.core.glcompat.PrimitiveTopology;
import org.soutalab.celtium.core.glcompat.VertexBindingSpan;
import org.soutalab.celtium.core.state.LightStateRegister;
import org.soutalab.celtium.core.state.RenderStateKey;
import org.soutalab.celtium.glcompat.GLSMMatrices;
import org.soutalab.celtium.vulkan.FramebufferBindings;

/**
 * The working half of {@link DirectGlExecutor}: the GL object records, the fixed-function state
 * the draws assemble from, and the translation of every executor call into the celtium-native
 * sink surface ({@link DirectGlVulkanSink}). The executor class itself is the supplier-shaped
 * facade GLSM calls; everything semantic lives here.
 * <p>
 * State discipline: the executor tracks its own copy of every fixed-function value its methods
 * receive (GLSM keeps its own copies for its state-machine duties; both are fed by the same
 * call stream). At a draw, the tracked state becomes a {@link DirectGlDrawState} - the
 * {@link RenderStateKey} for the packed half, the extended state channel for the rest - and the
 * current VAO's attributes become one canonical vertex span: when the VAO's buffers already
 * match the program's canonical packing the span points straight into the sink buffer; when
 * they do not, the referenced vertices are re-packed from the CPU shadows into a streaming
 * buffer. Either way the sink sees exactly one span per draw, as its contract fixes.
 * <p>
 * Known limits: {@code readPixels}/{@code getTexImage} answer zeros for content only the GPU holds, instanced
 * attributes (divisor &gt; 0) are fetched per-vertex, and compute programs are refused by the
 * inherited shader compiler.
 */
final class DirectGlRuntime {

    // GL constants (spec values; the executor speaks GL on its face and Vulkan to the sink).
    static final int GL_POINTS = 0x0000;
    static final int GL_LINES = 0x0001;
    static final int GL_LINE_LOOP = 0x0002;
    static final int GL_LINE_STRIP = 0x0003;
    static final int GL_TRIANGLES = 0x0004;
    static final int GL_TRIANGLE_STRIP = 0x0005;
    static final int GL_TRIANGLE_FAN = 0x0006;
    static final int GL_QUADS = 0x0007;
    static final int GL_TEXTURE_2D = 0x0DE1;
    static final int GL_TEXTURE_3D = 0x806F;
    static final int GL_TEXTURE_CUBE_MAP = 0x8513;
    static final int GL_ARRAY_BUFFER = 0x8892;
    static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    static final int GL_UNIFORM_BUFFER = 0x8A11;
    static final int GL_FRAMEBUFFER = 0x8D40;
    static final int GL_READ_FRAMEBUFFER = 0x8CA8;
    static final int GL_DRAW_FRAMEBUFFER = 0x8CA9;
    static final int GL_RENDERBUFFER = 0x8D41;
    static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    static final int GL_DEPTH_ATTACHMENT = 0x8D00;
    static final int GL_STENCIL_ATTACHMENT = 0x8D20;
    static final int GL_DEPTH_STENCIL_ATTACHMENT = 0x821A;
    static final int GL_VERTEX_SHADER = 0x8B31;
    static final int GL_FRAGMENT_SHADER = 0x8B30;
    static final int GL_GEOMETRY_SHADER = 0x8DD9;
    static final int GL_COMPUTE_SHADER = 0x91B9;
    static final int GL_BLEND = 0x0BE2;
    static final int GL_DEPTH_TEST = 0x0B71;
    static final int GL_CULL_FACE = 0x0B44;
    static final int GL_SCISSOR_TEST = 0x0C11;
    static final int GL_STENCIL_TEST = 0x0B90;
    static final int GL_COLOR_LOGIC_OP = 0x0BF2;
    static final int GL_TEXTURE0 = 0x84C0;
    static final int GL_UNSIGNED_BYTE = 0x1401;
    static final int GL_UNSIGNED_SHORT = 0x1403;
    static final int GL_UNSIGNED_INT = 0x1405;
    static final int GL_FLOAT = 0x1406;
    static final int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;
    static final int GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT = 0x8CD7;
    static final int GL_LINK_STATUS = 0x8B82;
    static final int GL_COMPILE_STATUS = 0x8B81;
    static final int GL_ACTIVE_UNIFORMS = 0x8B86;
    static final int GL_ACTIVE_ATTRIBUTES = 0x8B89;
    static final int GL_INFO_LOG_LENGTH = 0x8B84;
    static final int GL_SHADER_SOURCE_LENGTH = 0x8B88;
    static final int GL_TEXTURE_WIDTH = 0x1000;
    static final int GL_TEXTURE_HEIGHT = 0x1001;
    static final int GL_TEXTURE_INTERNAL_FORMAT = 0x1003;
    static final int GL_BUFFER_SIZE = 0x8764;
    static final int GL_BUFFER_USAGE = 0x8765;
    static final int GL_VERTEX_ATTRIB_ARRAY_ENABLED = 0x8622;
    static final int GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING = 0x889F;
    static final int GL_VERTEX_ATTRIB_ARRAY_SIZE = 0x8623;
    static final int GL_VERTEX_ATTRIB_ARRAY_STRIDE = 0x8624;
    static final int GL_VERTEX_ATTRIB_ARRAY_TYPE = 0x8625;
    static final int GL_VERTEX_ATTRIB_ARRAY_NORMALIZED = 0x886A;
    static final int GL_VERTEX_ATTRIB_ARRAY_DIVISOR = 0x88FE;
    static final int GL_MAX_TEXTURE_SIZE = 0x0D33;
    static final int GL_MAX_TEXTURE_IMAGE_UNITS = 0x8872;
    static final int GL_MAX_VERTEX_ATTRIBS = 0x8869;
    static final int GL_VIEWPORT = 0x0BA2;
    static final int GL_VENDOR = 0x1F00;
    static final int GL_RENDERER = 0x1F01;
    static final int GL_VERSION = 0x1F02;
    static final int GL_SHADING_LANGUAGE_VERSION = 0x8B8C;
    static final int GL_EXTENSIONS = 0x1F03;
    static final int GL_NO_ERROR = 0;
    static final int GL_ALREADY_SIGNALED = 0x911A;
    static final int GL_SYNC_GPU_COMMANDS_COMPLETE = 0x9117;

    private DirectGlVulkanSink sink;

    final DirectGlProgramStore programStore = new DirectGlProgramStore(this);
    final DirectGlFramebufferController framebufferController = new DirectGlFramebufferController(this);
    final DirectGlResourceStore resourceStore = new DirectGlResourceStore(this);
    final DirectGlStateTracker stateTracker = new DirectGlStateTracker(this);
    final DirectGlDrawAssembler drawAssembler = new DirectGlDrawAssembler(this);

    // Object spaces.

    // Fixed-function state.

    // Bindings. (Texture/sampler/buffer bindings live in DirectGlResourceStore.)

    // Streaming (repack) buffers in sink space.


    DirectGlRuntime() {
        this.drawAssembler.vertexArrays.put(0, new DirectGlRecords.VertexArray());
    }

    // -- sink management ------------------------------------------------------

    public void setSink(DirectGlVulkanSink sink) {
        this.sink = sink;
    }

    DirectGlVulkanSink sink() {
        return this.sink;
    }

    int droppedDraws() {
        return this.drawAssembler.droppedDraws;
    }

    // -- register sync / state: DirectGlStateTracker (split stage 4) ---

    void syncFromRegister(LightStateRegister register) {
        this.stateTracker.syncFromRegister(register);
    }
    void syncToRegister(LightStateRegister register) {
        this.stateTracker.syncToRegister(register);
    }
    RenderStateKey stateKey() {
        return this.stateTracker.stateKey();
    }
    int blendFactor(int gl) {
        return this.stateTracker.blendFactor(gl);
    }
    int blendOp(int gl) {
        return this.stateTracker.blendOp(gl);
    }
    int compareOp(int gl) {
        return this.stateTracker.compareOp(gl);
    }
    int stencilOp(int gl) {
        return this.stateTracker.stencilOp(gl);
    }
    int logicOpVk(int gl) {
        return this.stateTracker.logicOpVk(gl);
    }
    void pushExtendedState() {
        this.stateTracker.pushExtendedState();
    }

    long textureKey(int unit, int target) {
        return this.stateTracker.textureKey(unit, target);
    }
    void enable(int cap) {
        this.stateTracker.enable(cap);
    }
    void disable(int cap) {
        this.stateTracker.disable(cap);
    }
    void enablei(int cap, int index) {
        this.stateTracker.enablei(cap, index);
    }
    void disablei(int cap, int index) {
        this.stateTracker.disablei(cap, index);
    }
    boolean isEnabledIndexed(int cap, int index) {
        return this.stateTracker.isEnabledIndexed(cap, index);
    }
    void blendFunc(int sfactor, int dfactor) {
        this.stateTracker.blendFunc(sfactor, dfactor);
    }
    void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        this.stateTracker.blendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
    }
    void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        this.stateTracker.blendFuncSeparatei(buf, srcRGB, dstRGB, srcAlpha, dstAlpha);
    }
    void blendEquation(int mode) {
        this.stateTracker.blendEquation(mode);
    }
    void blendEquationSeparate(int modeRGB, int modeAlpha) {
        this.stateTracker.blendEquationSeparate(modeRGB, modeAlpha);
    }
    void blendColor(float red, float green, float blue, float alpha) {
        this.stateTracker.blendColor(red, green, blue, alpha);
    }
    void depthFunc(int func) {
        this.stateTracker.depthFunc(func);
    }
    void depthMask(boolean flag) {
        this.stateTracker.depthMask(flag);
    }
    void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        this.stateTracker.colorMask(red, green, blue, alpha);
    }
    void cullFace(int mode) {
        this.stateTracker.cullFace(mode);
    }
    void frontFace(int mode) {
        this.stateTracker.frontFace(mode);
    }
    void polygonMode(int face, int mode) {
        this.stateTracker.polygonMode(face, mode);
    }
    void polygonOffset(float factor, float units) {
        this.stateTracker.polygonOffset(factor, units);
    }
    void stencilFunc(int func, int ref, int mask) {
        this.stateTracker.stencilFunc(func, ref, mask);
    }
    void stencilFuncSeparate(int face, int func, int ref, int mask) {
        this.stateTracker.stencilFuncSeparate(face, func, ref, mask);
    }
    void stencilOp(int sfail, int dpfail, int dppass) {
        this.stateTracker.stencilOp(sfail, dpfail, dppass);
    }
    void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        this.stateTracker.stencilOpSeparate(face, sfail, dpfail, dppass);
    }
    void stencilMask(int mask) {
        this.stateTracker.stencilMask(mask);
    }
    void stencilMaskSeparate(int face, int mask) {
        this.stateTracker.stencilMaskSeparate(face, mask);
    }
    void viewport(int x, int y, int width, int height) {
        this.stateTracker.viewport(x, y, width, height);
    }
    void depthRange(double nearVal, double farVal) {
        this.stateTracker.depthRange(nearVal, farVal);
    }
    void scissor(int x, int y, int width, int height) {
        this.stateTracker.scissor(x, y, width, height);
    }
    void clearColor(float red, float green, float blue, float alpha) {
        this.stateTracker.clearColor(red, green, blue, alpha);
    }
    void clearDepth(double depth) {
        this.stateTracker.clearDepth(depth);
    }
    void clearStencil(int s) {
        this.stateTracker.clearStencil(s);
    }
    int getInteger(int pname) {
        return this.stateTracker.getInteger(pname);
    }
    void getInteger(int pname, IntBuffer params) {
        this.stateTracker.getInteger(pname, params);
    }
    int getIntegerIndexed(int pname, int index) {
        return this.stateTracker.getIntegerIndexed(pname, index);
    }
    long getInteger64Indexed(int pname, int index) {
        return this.stateTracker.getInteger64Indexed(pname, index);
    }
    float getFloat(int pname) {
        return this.stateTracker.getFloat(pname);
    }
    void getFloat(int pname, FloatBuffer params) {
        this.stateTracker.getFloat(pname, params);
    }
    boolean getBoolean(int pname) {
        return this.stateTracker.getBoolean(pname);
    }
    void getBoolean(int pname, ByteBuffer params) {
        this.stateTracker.getBoolean(pname, params);
    }
    String getString(int pname) {
        return this.stateTracker.getString(pname);
    }
    String getStringi(int name, int index) {
        return this.stateTracker.getStringi(name, index);
    }
    int getError() {
        return this.stateTracker.getError();
    }
    long fenceSync(int condition, int flags) {
        return this.stateTracker.fenceSync(condition, flags);
    }
    int clientWaitSync(long sync, int flags, long timeout) {
        return this.stateTracker.clientWaitSync(sync, flags, timeout);
    }
    void deleteSync(long sync) {
        this.stateTracker.deleteSync(sync);
    }
    void waitSync(long sync, int flags, long timeout) {
        this.stateTracker.waitSync(sync, flags, timeout);
    }
    void memoryBarrier(int barriers) {
        this.stateTracker.memoryBarrier(barriers);
    }

    // -- lifecycle / context answers ----------------------------------------------

    public void init() {
    }

    public void shutdown() {
        if (this.sink != null) {
            for (DirectGlRecords.Buffer buffer : this.resourceStore.buffers.values()) {
                if (buffer.sinkCreated) {
                    this.sink.bufferOps().destroyBuffer(buffer.sinkId);
                }
            }
            for (DirectGlRecords.Program program : this.programStore.programs.values()) {
                if (program.sinkHandle != 0L) {
                    this.sink.shaderOps().destroyProgram(program.sinkHandle);
                }
            }
        }
    }

    public boolean isAvailable() {
        return true;
    }

    public String getName() {
        return "Celtium DirectGl (Vulkan 1.3)";
    }

    public boolean hasContext() {
        return true;
    }

    public boolean isCurrent() {
        return true;
    }

    public int getMinGLSLVersion() {
        return 330;
    }

    public void flush() {
    }

    public void finish() {
    }

    public long getContextHandle() {
        return 1L;
    }

    // -- clear / blit issuance: DirectGlFramebufferController (split stage 2) ---

    public void lineWidth(float width) {
        this.stateTracker.lineWidth(width);
    }

    public void pointSize(float size) {
        this.stateTracker.pointSize(size);
    }

    public void logicOp(int opcode) {
        this.stateTracker.logicOp(opcode);
    }

    public void hint(int target, int mode) {
    }

    public void pointParameterf(int pname, float param) {
    }

    public void pointParameteri(int pname, int param) {
    }

    public void pixelStorei(int pname, int param) {
        this.stateTracker.pixelStorei(pname, param);
    }

    // -- textures / samplers / buffers: DirectGlResourceStore (split stage 3) ---

    void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, DoubleBuffer pixels) {
        this.resourceStore.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, FloatBuffer pixels) {
        this.resourceStore.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        this.resourceStore.texImage2D(target, level, internalFormat, width, height, border, format, type, pixels);
    }

    void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        this.resourceStore.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, ByteBuffer pixels) {
        this.resourceStore.textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, ByteBuffer pixels) {
        this.resourceStore.textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    void bindImageTexture(int unit, int texture, int level, boolean layered, int layer, int access, int format) {
        this.resourceStore.bindImageTexture(unit, texture, level, layered, layer, access, format);
    }

    void clearBufferSubData(int target, int internalFormat, long offset, long size, int format, int type, ByteBuffer data) {
        this.resourceStore.clearBufferSubData(target, internalFormat, offset, size, format, type, data);
    }

    void clearTexSubImage(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer data) {
        this.resourceStore.clearTexSubImage(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, data);
    }

    void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, ByteBuffer pixels) {
        this.resourceStore.compressedTexImage2D(target, level, internalFormat, width, height, border, pixels);
    }

    void compressedTexImage2D(int target, int level, int internalFormat, int width, int height, int border, int imageSize, long data) {
        this.resourceStore.compressedTexImage2D(target, level, internalFormat, width, height, border, imageSize, data);
    }

    void compressedTexImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, ByteBuffer pixels) {
        this.resourceStore.compressedTexImage3D(target, level, internalFormat, width, height, depth, border, pixels);
    }

    void compressedTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        this.resourceStore.compressedTexSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    void compressedTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, ByteBuffer pixels) {
        this.resourceStore.compressedTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, pixels);
    }

    void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset, long size) {
        this.resourceStore.copyBufferSubData(readTarget, writeTarget, readOffset, writeOffset, size);
    }

    void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY, int srcZ, int dstName, int dstTarget, int dstLevel, int dstX, int dstY, int dstZ, int srcWidth, int srcHeight, int srcDepth) {
        this.resourceStore.copyImageSubData(srcName, srcTarget, srcLevel, srcX, srcY, srcZ, dstName, dstTarget, dstLevel, dstX, dstY, dstZ, srcWidth, srcHeight, srcDepth);
    }

    void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width, int border) {
        this.resourceStore.copyTexImage1D(target, level, internalFormat, x, y, width, border);
    }

    void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width, int height, int border) {
        this.resourceStore.copyTexImage2D(target, level, internalFormat, x, y, width, height, border);
    }

    void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        this.resourceStore.copyTexSubImage2D(target, level, xoffset, yoffset, x, y, width, height);
    }

    void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        this.resourceStore.copyTexSubImage3D(target, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset, int x, int y, int width, int height) {
        this.resourceStore.copyTextureSubImage2D(texture, target, level, xoffset, yoffset, x, y, width, height);
    }

    void copyTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int x, int y, int width, int height) {
        this.resourceStore.copyTextureSubImage3D(texture, level, xoffset, yoffset, zoffset, x, y, width, height);
    }

    void texImage1D(int target, int level, int internalFormat, int width, int border, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texImage1D(target, level, internalFormat, width, border, format, type, pixels);
    }

    void texImage2D(int target, int level, int internalFormat, int width, int height, int border, int format, int type, long pixelBufferOffset) {
        this.resourceStore.texImage2D(target, level, internalFormat, width, height, border, format, type, pixelBufferOffset);
    }

    void texImage3D(int target, int level, int internalFormat, int width, int height, int depth, int border, int format, int type, IntBuffer pixels) {
        this.resourceStore.texImage3D(target, level, internalFormat, width, height, depth, border, format, type, pixels);
    }

    void texSubImage1D(int target, int level, int xoffset, int width, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texSubImage1D(target, level, xoffset, width, format, type, pixels);
    }

    void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height, int format, int type, long pixels) {
        this.resourceStore.texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        this.resourceStore.texSubImage3D(target, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    void textureImage2DEXT(int texture, int target, int level, int internalformat, int width, int height, int border, int format, int type, IntBuffer pixels) {
        this.resourceStore.textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type, pixels);
    }

    void textureStorage3D(int texture, int levels, int internalFormat, int width, int height, int depth) {
        this.resourceStore.textureStorage3D(texture, levels, internalFormat, width, height, depth);
    }

    void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width, int height, int format, int type, IntBuffer pixels) {
        this.resourceStore.textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, pixels);
    }

    void textureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset, int width, int height, int depth, int format, int type, ByteBuffer pixels) {
        this.resourceStore.textureSubImage3D(texture, level, xoffset, yoffset, zoffset, width, height, depth, format, type, pixels);
    }

    int genTextures() {
        return this.resourceStore.genTextures();
    }
    void genTextures(IntBuffer textures) {
        this.resourceStore.genTextures(textures);
    }
    int createTextures(int target) {
        return this.resourceStore.createTextures(target);
    }
    void deleteTextures(int texture) {
        this.resourceStore.deleteTextures(texture);
    }
    boolean isTexture(int texture) {
        return this.resourceStore.isTexture(texture);
    }
    void bindTexture(int target, int texture) {
        this.resourceStore.bindTexture(target, texture);
    }
    void bindTextureUnit(int unit, int texture) {
        this.resourceStore.bindTextureUnit(unit, texture);
    }
    void activeTexture(int texture) {
        this.resourceStore.activeTexture(texture);
    }
    ByteBuffer toRgba(int width, int height, int format, int type, ByteBuffer pixels) {
        return this.resourceStore.toRgba(width, height, format, type, pixels);
    }
    void texStorage1D(int target, int levels, int internalFormat, int width) {
        this.resourceStore.texStorage1D(target, levels, internalFormat, width);
    }
    void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        this.resourceStore.texStorage2D(target, levels, internalFormat, width, height);
    }
    void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        this.resourceStore.texStorage3D(target, levels, internalFormat, width, height, depth);
    }
    void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        this.resourceStore.textureStorage1D(texture, levels, internalFormat, width);
    }
    void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        this.resourceStore.textureStorage2D(texture, levels, internalFormat, width, height);
    }
    void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
        this.resourceStore.copyTexSubImage1D(target, level, xoffset, x, y, width);
    }
    void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        this.resourceStore.getTexImage(target, level, format, type, pixels);
    }
    void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        this.resourceStore.getTexImage(target, level, format, type, pixels);
    }
    void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
        this.resourceStore.getTexImage(target, level, format, type, pixelBufferOffset);
    }
    void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        this.resourceStore.getTextureImage(texture, level, format, type, pixels);
    }
    void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        this.resourceStore.getCompressedTexImage(target, level, pixels);
    }
    void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        this.resourceStore.getCompressedTextureImage(texture, level, pixels);
    }
    void texParameteri(int target, int pname, int param) {
        this.resourceStore.texParameteri(target, pname, param);
    }
    void texParameterf(int target, int pname, float param) {
        this.resourceStore.texParameterf(target, pname, param);
    }
    void texParameteriv(int target, int pname, IntBuffer params) {
        this.resourceStore.texParameteriv(target, pname, params);
    }
    void texParameterfv(int target, int pname, FloatBuffer params) {
        this.resourceStore.texParameterfv(target, pname, params);
    }
    void texParameterIiv(int target, int pname, IntBuffer params) {
        this.resourceStore.texParameterIiv(target, pname, params);
    }
    void texParameterIuiv(int target, int pname, IntBuffer params) {
        this.resourceStore.texParameterIuiv(target, pname, params);
    }
    void textureParameteri(int texture, int target, int pname, int param) {
        this.resourceStore.textureParameteri(texture, target, pname, param);
    }
    void textureParameterf(int texture, int target, int pname, float param) {
        this.resourceStore.textureParameterf(texture, target, pname, param);
    }
    void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        this.resourceStore.textureParameteriv(texture, target, pname, params);
    }
    void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        this.resourceStore.textureParameterfv(texture, target, pname, params);
    }
    void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        this.resourceStore.textureParameterIiv(texture, target, pname, params);
    }
    void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        this.resourceStore.textureParameterIuiv(texture, target, pname, params);
    }
    int getTexParameteri(int target, int pname) {
        return this.resourceStore.getTexParameteri(target, pname);
    }
    float getTexParameterf(int target, int pname) {
        return this.resourceStore.getTexParameterf(target, pname);
    }
    int getTextureParameteri(int texture, int target, int pname) {
        return this.resourceStore.getTextureParameteri(texture, target, pname);
    }
    float getTextureParameterf(int texture, int target, int pname) {
        return this.resourceStore.getTextureParameterf(texture, target, pname);
    }
    int getTexLevelParameteri(int target, int level, int pname) {
        return this.resourceStore.getTexLevelParameteri(target, level, pname);
    }
    int getTextureLevelParameteri(int texture, int level, int pname) {
        return this.resourceStore.getTextureLevelParameteri(texture, level, pname);
    }
    void generateMipmap(int target) {
        this.resourceStore.generateMipmap(target);
    }
    void generateTextureMipmap(int texture) {
        this.resourceStore.generateTextureMipmap(texture);
    }
    void clearTexImage(int texture, int level, int format, int type) {
        this.resourceStore.clearTexImage(texture, level, format, type);
    }
    int genSamplers() {
        return this.resourceStore.genSamplers();
    }
    void deleteSamplers(int sampler) {
        this.resourceStore.deleteSamplers(sampler);
    }
    boolean isSampler(int sampler) {
        return this.resourceStore.isSampler(sampler);
    }
    void bindSampler(int unit, int sampler) {
        this.resourceStore.bindSampler(unit, sampler);
    }
    void samplerParameteri(int sampler, int pname, int param) {
        this.resourceStore.samplerParameteri(sampler, pname, param);
    }
    void samplerParameterf(int sampler, int pname, float param) {
        this.resourceStore.samplerParameterf(sampler, pname, param);
    }
    int genBuffers() {
        return this.resourceStore.genBuffers();
    }
    int createBuffers() {
        return this.resourceStore.createBuffers();
    }
    void deleteBuffers(int buffer) {
        this.resourceStore.deleteBuffers(buffer);
    }
    void deleteBuffers(IntBuffer buffers) {
        this.resourceStore.deleteBuffers(buffers);
    }
    boolean isBuffer(int buffer) {
        return this.resourceStore.isBuffer(buffer);
    }
    void bindBuffer(int target, int buffer) {
        this.resourceStore.bindBuffer(target, buffer);
    }
    void bindBufferBase(int target, int index, int buffer) {
        this.resourceStore.bindBufferBase(target, index, buffer);
    }
    void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        this.resourceStore.bindBufferRange(target, index, buffer, offset, size);
    }
    int getIndexedBufferBinding(int target, int index) {
        return this.resourceStore.getIndexedBufferBinding(target, index);
    }
    void bufferData(int target, long size, int usage) {
        this.resourceStore.bufferData(target, size, usage);
    }
    void bufferData(int target, ByteBuffer data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, FloatBuffer data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, ShortBuffer data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, IntBuffer data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, DoubleBuffer data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, int[] data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void bufferData(int target, float[] data, int usage) {
        this.resourceStore.bufferData(target, data, usage);
    }
    void namedBufferData(int buffer, ByteBuffer data, int usage) {
        this.resourceStore.namedBufferData(buffer, data, usage);
    }
    void namedBufferData(int buffer, FloatBuffer data, int usage) {
        this.resourceStore.namedBufferData(buffer, data, usage);
    }
    void namedBufferData(int buffer, long size, int usage) {
        this.resourceStore.namedBufferData(buffer, size, usage);
    }
    void bufferSubData(int target, long offset, ByteBuffer data) {
        this.resourceStore.bufferSubData(target, offset, data);
    }
    void bufferSubData(int target, long offset, ShortBuffer data) {
        this.resourceStore.bufferSubData(target, offset, data);
    }
    void bufferSubData(int target, long offset, IntBuffer data) {
        this.resourceStore.bufferSubData(target, offset, data);
    }
    void bufferSubData(int target, long offset, FloatBuffer data) {
        this.resourceStore.bufferSubData(target, offset, data);
    }
    void bufferSubData(int target, long offset, DoubleBuffer data) {
        this.resourceStore.bufferSubData(target, offset, data);
    }
    void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        this.resourceStore.namedBufferSubData(buffer, offset, data);
    }
    void bufferStorage(int target, ByteBuffer data, int flags) {
        this.resourceStore.bufferStorage(target, data, flags);
    }
    void bufferStorage(int target, long size, int flags) {
        this.resourceStore.bufferStorage(target, size, flags);
    }
    ByteBuffer mapBuffer(int target, int access) {
        return this.resourceStore.mapBuffer(target, access);
    }
    ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return this.resourceStore.mapBuffer(target, access, length, old_buffer);
    }
    ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        return this.resourceStore.mapBufferRange(target, offset, length, access);
    }
    long mapBufferRangeAddress(int target, long offset, long length, int access) {
        return this.resourceStore.mapBufferRangeAddress(target, offset, length, access);
    }
    boolean unmapBuffer(int target) {
        return this.resourceStore.unmapBuffer(target);
    }
    void flushMappedBufferRange(int target, long offset, long length) {
        this.resourceStore.flushMappedBufferRange(target, offset, length);
    }
    void getBufferSubData(int target, long offset, ByteBuffer data) {
        this.resourceStore.getBufferSubData(target, offset, data);
    }
    void getBufferSubData(int target, long offset, ShortBuffer data) {
        this.resourceStore.getBufferSubData(target, offset, data);
    }
    void getBufferSubData(int target, long offset, IntBuffer data) {
        this.resourceStore.getBufferSubData(target, offset, data);
    }
    void getBufferSubData(int target, long offset, FloatBuffer data) {
        this.resourceStore.getBufferSubData(target, offset, data);
    }
    void getBufferSubData(int target, long offset, DoubleBuffer data) {
        this.resourceStore.getBufferSubData(target, offset, data);
    }
    int getBufferParameteri(int target, int pname) {
        return this.resourceStore.getBufferParameteri(target, pname);
    }
    void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        this.resourceStore.clearBufferData(target, internalformat, format, type, data);
    }

    // -- framebuffers / renderbuffers: DirectGlFramebufferController (split stage 2) ---

    void framebufferRenderbuffer(int target, int attachment, int renderbuffertarget, int renderbuffer) {
        this.framebufferController.framebufferRenderbuffer(target, attachment, renderbuffertarget, renderbuffer);
    }

    void blitFramebuffer(int srcX0, int srcY0, int srcX1, int srcY1, int dstX0, int dstY0,
                         int dstX1, int dstY1, int mask, int filter) {
        this.framebufferController.blitFramebuffer(srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    void blitNamedFramebuffer(int readFramebuffer, int drawFramebuffer, int srcX0, int srcY0,
                              int srcX1, int srcY1, int dstX0, int dstY0, int dstX1, int dstY1,
                              int mask, int filter) {
        this.framebufferController.blitNamedFramebuffer(readFramebuffer, drawFramebuffer, srcX0, srcY0, srcX1, srcY1, dstX0, dstY0, dstX1, dstY1, mask, filter);
    }

    void renderbufferStorageMultisample(int target, int samples, int internalformat, int width, int height) {
        this.framebufferController.renderbufferStorageMultisample(target, samples, internalformat, width, height);
    }

    void clear(int mask) {
        this.framebufferController.clear(mask);
    }
    void clearBufferfv(int buffer, int drawBuffer, FloatBuffer values) {
        this.framebufferController.clearBufferfv(buffer, drawBuffer, values);
    }
    void clearBufferiv(int buffer, int drawBuffer, IntBuffer values) {
        this.framebufferController.clearBufferiv(buffer, drawBuffer, values);
    }
    void clearBufferfi(int buffer, int drawBuffer, float depth, int stencil) {
        this.framebufferController.clearBufferfi(buffer, drawBuffer, depth, stencil);
    }
    void drawBuffer(int mode) {
        this.framebufferController.drawBuffer(mode);
    }
    void drawBuffers(int buffer) {
        this.framebufferController.drawBuffers(buffer);
    }
    void drawBuffers(IntBuffer bufs) {
        this.framebufferController.drawBuffers(bufs);
    }
    void drawBuffers(int[] bufs) {
        this.framebufferController.drawBuffers(bufs);
    }
    void readBuffer(int mode) {
        this.framebufferController.readBuffer(mode);
    }
    DirectGlRecords.Framebuffer currentFramebuffer(int target) {
        return this.framebufferController.currentFramebuffer(target);
    }
    int boundFramebufferId(int target) {
        return this.framebufferController.boundFramebufferId(target);
    }
    int genFramebuffers() {
        return this.framebufferController.genFramebuffers();
    }
    int createFramebuffers() {
        return this.framebufferController.createFramebuffers();
    }
    void deleteFramebuffers(int framebuffer) {
        this.framebufferController.deleteFramebuffers(framebuffer);
    }
    boolean isFramebuffer(int framebuffer) {
        return this.framebufferController.isFramebuffer(framebuffer);
    }
    void bindFramebuffer(int target, int framebuffer) {
        this.framebufferController.bindFramebuffer(target, framebuffer);
    }
    void framebufferTexture2D(int target, int attachment, int textarget, int texture, int level) {
        this.framebufferController.framebufferTexture2D(target, attachment, textarget, texture, level);
    }
    void framebufferTexture(int target, int attachment, int texture, int level) {
        this.framebufferController.framebufferTexture(target, attachment, texture, level);
    }
    void framebufferTexture1D(int target, int attachment, int textarget, int texture, int level) {
        this.framebufferController.framebufferTexture1D(target, attachment, textarget, texture, level);
    }
    void framebufferTextureLayer(int target, int attachment, int texture, int level, int layer) {
        this.framebufferController.framebufferTextureLayer(target, attachment, texture, level, layer);
    }
    void namedFramebufferTexture(int framebuffer, int attachment, int texture, int level) {
        this.framebufferController.namedFramebufferTexture(framebuffer, attachment, texture, level);
    }
    int checkFramebufferStatus(int target) {
        return this.framebufferController.checkFramebufferStatus(target);
    }
    int getFramebufferAttachmentParameteri(int target, int attachment, int pname) {
        return this.framebufferController.getFramebufferAttachmentParameteri(target, attachment, pname);
    }
    void namedFramebufferReadBuffer(int framebuffer, int mode) {
        this.framebufferController.namedFramebufferReadBuffer(framebuffer, mode);
    }
    void namedFramebufferDrawBuffers(int framebuffer, IntBuffer bufs) {
        this.framebufferController.namedFramebufferDrawBuffers(framebuffer, bufs);
    }
    void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        this.framebufferController.readPixels(x, y, width, height, format, type, pixels);
    }
    void readPixels(int x, int y, int width, int height, int format, int type, FloatBuffer pixels) {
        this.framebufferController.readPixels(x, y, width, height, format, type, pixels);
    }
    void readPixels(int x, int y, int width, int height, int format, int type, IntBuffer pixels) {
        this.framebufferController.readPixels(x, y, width, height, format, type, pixels);
    }
    int genRenderbuffers() {
        return this.framebufferController.genRenderbuffers();
    }
    void deleteRenderbuffers(int renderbuffer) {
        this.framebufferController.deleteRenderbuffers(renderbuffer);
    }
    boolean isRenderbuffer(int renderbuffer) {
        return this.framebufferController.isRenderbuffer(renderbuffer);
    }
    void bindRenderbuffer(int target, int renderbuffer) {
        this.framebufferController.bindRenderbuffer(target, renderbuffer);
    }
    void renderbufferStorage(int target, int internalformat, int width, int height) {
        this.framebufferController.renderbufferStorage(target, internalformat, width, height);
    }
    long ensureSinkFramebuffer(int fboId) {
        return this.framebufferController.ensureSinkFramebuffer(fboId);
    }
    long sinkTextureId(int textureId) {
        return this.framebufferController.sinkTextureId(textureId);
    }
    boolean boundDrawIsGameMainTarget(int fboId) {
        return this.framebufferController.boundDrawIsGameMainTarget(fboId);
    }

    // -- shaders / programs / uniforms: DirectGlProgramStore (split stage 1) ---

    int createShader(int type) {
        return this.programStore.createShader(type);
    }
    void deleteShader(int shader) {
        this.programStore.deleteShader(shader);
    }
    boolean isShader(int obj) {
        return this.programStore.isShader(obj);
    }
    void shaderSource(int shader, CharSequence source) {
        this.programStore.shaderSource(shader, source);
    }
    void compileShader(int shader) {
        this.programStore.compileShader(shader);
    }
    int getShaderi(int shader, int pname) {
        return this.programStore.getShaderi(shader, pname);
    }
    String getShaderInfoLog(int shader, int maxLength) {
        return this.programStore.getShaderInfoLog(shader, maxLength);
    }
    String getShaderInfoLog(int shader) {
        return this.programStore.getShaderInfoLog(shader);
    }
    void getShaderInfoLog(int shader, IntBuffer length, ByteBuffer infoLog) {
        this.programStore.getShaderInfoLog(shader, length, infoLog);
    }
    void getShaderInfoLog(int shader, int[] length, ByteBuffer infoLog) {
        this.programStore.getShaderInfoLog(shader, length, infoLog);
    }
    void getShaderSource(int shader, IntBuffer length, ByteBuffer source) {
        this.programStore.getShaderSource(shader, length, source);
    }
    void getShaderSource(int shader, int[] length, ByteBuffer source) {
        this.programStore.getShaderSource(shader, length, source);
    }
    String getShaderSource(int shader, int maxLength) {
        return this.programStore.getShaderSource(shader, maxLength);
    }
    int createProgram() {
        return this.programStore.createProgram();
    }
    void deleteProgram(int program) {
        this.programStore.deleteProgram(program);
    }
    boolean isProgram(int obj) {
        return this.programStore.isProgram(obj);
    }
    void attachShader(int program, int shader) {
        this.programStore.attachShader(program, shader);
    }
    void detachShader(int program, int shader) {
        this.programStore.detachShader(program, shader);
    }
    void getAttachedShaders(int program, IntBuffer count, IntBuffer shadersOut) {
        this.programStore.getAttachedShaders(program, count, shadersOut);
    }
    void getAttachedShaders(int program, int[] count, int[] shadersOut) {
        this.programStore.getAttachedShaders(program, count, shadersOut);
    }
    void linkProgram(int program) {
        this.programStore.linkProgram(program);
    }
    static int vkFormatFor(String glslType) {
        return DirectGlProgramStore.vkFormatFor(glslType);
    }
    static int componentCount(String glslType) {
        return DirectGlProgramStore.componentCount(glslType);
    }
    void validateProgram(int program) {
        this.programStore.validateProgram(program);
    }
    void programParameteri(int program, int pname, int value) {
        this.programStore.programParameteri(program, pname, value);
    }
    void programBinary(int program, int binaryFormat, ByteBuffer binary) {
        this.programStore.programBinary(program, binaryFormat, binary);
    }
    void useProgram(int program) {
        this.programStore.useProgram(program);
    }
    String getProgramInfoLog(int program, int maxLength) {
        return this.programStore.getProgramInfoLog(program, maxLength);
    }
    String getProgramInfoLog(int program) {
        return this.programStore.getProgramInfoLog(program);
    }
    void getProgramInfoLog(int program, IntBuffer length, ByteBuffer infoLog) {
        this.programStore.getProgramInfoLog(program, length, infoLog);
    }
    void getProgramInfoLog(int program, int[] length, ByteBuffer infoLog) {
        this.programStore.getProgramInfoLog(program, length, infoLog);
    }
    int getProgrami(int program, int pname) {
        return this.programStore.getProgrami(program, pname);
    }
    void getProgramiv(int program, int pname, IntBuffer params) {
        this.programStore.getProgramiv(program, pname, params);
    }
    void bindAttribLocation(int program, int index, CharSequence name) {
        this.programStore.bindAttribLocation(program, index, name);
    }
    void bindFragDataLocation(int program, int colorNumber, CharSequence name) {
        this.programStore.bindFragDataLocation(program, colorNumber, name);
    }
    int getAttribLocation(int program, CharSequence name) {
        return this.programStore.getAttribLocation(program, name);
    }
    int getAttribLocation(int program, ByteBuffer name) {
        return this.programStore.getAttribLocation(program, name);
    }
    int getUniformLocation(int program, CharSequence name) {
        return this.programStore.getUniformLocation(program, name);
    }
    int getUniformLocation(int program, ByteBuffer name) {
        return this.programStore.getUniformLocation(program, name);
    }
    void getProgramBinary(int program, IntBuffer length, IntBuffer binaryFormat, ByteBuffer binary) {
        this.programStore.getProgramBinary(program, length, binaryFormat, binary);
    }

    void getActiveUniform(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        this.programStore.getActiveUniform(program, index, length, size, type, name);
    }

    void getActiveUniform(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        this.programStore.getActiveUniform(program, index, length, size, type, name);
    }

    void getActiveAttrib(int program, int index, IntBuffer length, IntBuffer size, IntBuffer type, ByteBuffer name) {
        this.programStore.getActiveAttrib(program, index, length, size, type, name);
    }

    void getActiveAttrib(int program, int index, int[] length, int[] size, int[] type, ByteBuffer name) {
        this.programStore.getActiveAttrib(program, index, length, size, type, name);
    }

    String getActiveUniform(int program, int index, int maxLength, IntBuffer sizeType) {
        return this.programStore.getActiveUniform(program, index, maxLength, sizeType);
    }
    String getActiveAttrib(int program, int index, int maxLength, IntBuffer sizeType) {
        return this.programStore.getActiveAttrib(program, index, maxLength, sizeType);
    }
    static int glTypeFor(String glslType) {
        return DirectGlProgramStore.glTypeFor(glslType);
    }
    int getUniformBlockIndex(int program, CharSequence name) {
        return this.programStore.getUniformBlockIndex(program, name);
    }
    int getUniformBlockIndex(int program, ByteBuffer name) {
        return this.programStore.getUniformBlockIndex(program, name);
    }
    void uniformBlockBinding(int program, int blockIndex, int binding) {
        this.programStore.uniformBlockBinding(program, blockIndex, binding);
    }
    void uniform1f(int location, float v0) {
        this.programStore.uniform1f(location, v0);
    }
    void uniform1d(int location, double v0) {
        this.programStore.uniform1d(location, v0);
    }
    void uniform1i(int location, int v0) {
        this.programStore.uniform1i(location, v0);
    }
    void uniform1ui(int location, int v0) {
        this.programStore.uniform1ui(location, v0);
    }
    void uniform2f(int location, float v0, float v1) {
        this.programStore.uniform2f(location, v0, v1);
    }
    void uniform2i(int location, int v0, int v1) {
        this.programStore.uniform2i(location, v0, v1);
    }
    void uniform2ui(int location, int v0, int v1) {
        this.programStore.uniform2ui(location, v0, v1);
    }
    void uniform3f(int location, float v0, float v1, float v2) {
        this.programStore.uniform3f(location, v0, v1, v2);
    }
    void uniform3i(int location, int v0, int v1, int v2) {
        this.programStore.uniform3i(location, v0, v1, v2);
    }
    void uniform3ui(int location, int v0, int v1, int v2) {
        this.programStore.uniform3ui(location, v0, v1, v2);
    }
    void uniform4f(int location, float v0, float v1, float v2, float v3) {
        this.programStore.uniform4f(location, v0, v1, v2, v3);
    }
    void uniform4i(int location, int v0, int v1, int v2, int v3) {
        this.programStore.uniform4i(location, v0, v1, v2, v3);
    }
    void uniform4ui(int location, int v0, int v1, int v2, int v3) {
        this.programStore.uniform4ui(location, v0, v1, v2, v3);
    }
    void uniform1fv(int location, FloatBuffer values) {
        this.programStore.uniform1fv(location, values);
    }
    void uniform1fv(int location, float[] values) {
        this.programStore.uniform1fv(location, values);
    }
    void uniform1iv(int location, IntBuffer value) {
        this.programStore.uniform1iv(location, value);
    }
    void uniform2(int location, FloatBuffer value) {
        this.programStore.uniform2(location, value);
    }
    void uniform2iv(int location, IntBuffer value) {
        this.programStore.uniform2iv(location, value);
    }
    void uniform3(int location, FloatBuffer value) {
        this.programStore.uniform3(location, value);
    }
    void uniform3fv(int location, float[] values) {
        this.programStore.uniform3fv(location, values);
    }
    void uniform3iv(int location, IntBuffer value) {
        this.programStore.uniform3iv(location, value);
    }
    void uniform4(int location, FloatBuffer value) {
        this.programStore.uniform4(location, value);
    }
    void uniform4fv(int location, float[] values) {
        this.programStore.uniform4fv(location, values);
    }
    void uniform4iv(int location, IntBuffer value) {
        this.programStore.uniform4iv(location, value);
    }
    void uniformMatrix2(int location, boolean transpose, FloatBuffer matrices) {
        this.programStore.uniformMatrix2(location, transpose, matrices);
    }
    void uniformMatrix3(int location, boolean transpose, FloatBuffer matrices) {
        this.programStore.uniformMatrix3(location, transpose, matrices);
    }
    void uniformMatrix4(int location, boolean transpose, FloatBuffer matrices) {
        this.programStore.uniformMatrix4(location, transpose, matrices);
    }
    void uniformMatrix3(int location, boolean transpose, float[] matrices) {
        this.programStore.uniformMatrix3(location, transpose, matrices);
    }
    void uniformMatrix4(int location, boolean transpose, float[] matrices) {
        this.programStore.uniformMatrix4(location, transpose, matrices);
    }
    void getUniformfv(int program, int location, FloatBuffer params) {
        this.programStore.getUniformfv(program, location, params);
    }
    void getUniformiv(int program, int location, IntBuffer params) {
        this.programStore.getUniformiv(program, location, params);
    }
    void flushUniforms(DirectGlRecords.Program rec) {
        this.programStore.flushUniforms(rec);
    }

    // -- vertex arrays / draw assembly: DirectGlDrawAssembler (split stage 5) ---

    int genVertexArrays() {
        return this.drawAssembler.genVertexArrays();
    }
    void deleteVertexArrays(int array) {
        this.drawAssembler.deleteVertexArrays(array);
    }
    boolean isVertexArray(int array) {
        return this.drawAssembler.isVertexArray(array);
    }
    void bindVertexArray(int array) {
        this.drawAssembler.bindVertexArray(array);
    }
    DirectGlRecords.VertexArray currentVertexArray() {
        return this.drawAssembler.currentVertexArray();
    }
    void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long pointer) {
        this.drawAssembler.vertexAttribPointer(index, size, type, normalized, stride, pointer);
    }
    void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        this.drawAssembler.vertexAttribIPointer(index, size, type, stride, pointer);
    }
    void enableVertexAttribArray(int index) {
        this.drawAssembler.enableVertexAttribArray(index);
    }
    void disableVertexAttribArray(int index) {
        this.drawAssembler.disableVertexAttribArray(index);
    }
    void vertexAttribDivisor(int index, int divisor) {
        this.drawAssembler.vertexAttribDivisor(index, divisor);
    }
    void vertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) {
        this.drawAssembler.vertexAttribFormat(attribindex, size, type, normalized, relativeoffset);
    }
    void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        this.drawAssembler.vertexAttribIFormat(attribindex, size, type, relativeoffset);
    }
    void vertexAttribBinding(int attribindex, int bindingindex) {
        this.drawAssembler.vertexAttribBinding(attribindex, bindingindex);
    }
    void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        this.drawAssembler.bindVertexBuffer(bindingindex, buffer, offset, stride);
    }
    void getVertexAttribi(int index, int pname, IntBuffer params) {
        this.drawAssembler.getVertexAttribi(index, pname, params);
    }
    void vertexAttrib2f(int index, float v0, float v1) {
        this.drawAssembler.vertexAttrib2f(index, v0, v1);
    }
    void vertexAttrib3f(int index, float v0, float v1, float v2) {
        this.drawAssembler.vertexAttrib3f(index, v0, v1, v2);
    }
    void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        this.drawAssembler.vertexAttrib4f(index, v0, v1, v2, v3);
    }
    void primitiveRestartIndex(int index) {
        this.drawAssembler.primitiveRestartIndex(index);
    }
    void drawArrays(int mode, int first, int count) {
        this.drawAssembler.drawArrays(mode, first, count);
    }
    void drawArraysInstanced(int mode, int first, int count, int primcount) {
        this.drawAssembler.drawArraysInstanced(mode, first, count, primcount);
    }
    void drawElements(int mode, int count, int type, long indices) {
        this.drawAssembler.drawElements(mode, count, type, indices);
    }
    void drawElements(int mode, int count, int type, ByteBuffer indices) {
        this.drawAssembler.drawElements(mode, count, type, indices);
    }
    void drawElements(int mode, ByteBuffer indices) {
        this.drawAssembler.drawElements(mode, indices);
    }
    void drawElements(int mode, ShortBuffer indices) {
        this.drawAssembler.drawElements(mode, indices);
    }
    void drawElements(int mode, IntBuffer indices) {
        this.drawAssembler.drawElements(mode, indices);
    }
    void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        this.drawAssembler.drawElementsInstanced(mode, count, type, indices, primcount);
    }
    void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        this.drawAssembler.drawElementsBaseVertex(mode, count, type, indices, baseVertex);
    }
    void drawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        this.drawAssembler.drawRangeElements(mode, start, end, count, type, indices);
    }
    void drawRangeElementsBaseVertex(int mode, int start, int end, int count, int type, long indices, int baseVertex) {
        this.drawAssembler.drawRangeElementsBaseVertex(mode, start, end, count, type, indices, baseVertex);
    }
    void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        this.drawAssembler.multiDrawArrays(mode, firsts, counts);
    }
    void multiDrawArrays(int mode, int[] firsts, int[] counts) {
        this.drawAssembler.multiDrawArrays(mode, firsts, counts);
    }
    void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices, int drawcount, long pBaseVertex) {
        this.drawAssembler.multiDrawElementsBaseVertex(mode, pCount, type, pIndices, drawcount, pBaseVertex);
    }
    void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        this.drawAssembler.multiDrawArraysIndirect(mode, indirect, drawcount, stride);
    }
    void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        this.drawAssembler.multiDrawElementsIndirect(mode, type, indirect, drawcount, stride);
    }
    void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        this.drawAssembler.dispatchCompute(numGroupsX, numGroupsY, numGroupsZ);
    }
    void dispatchComputeIndirect(long offset) {
        this.drawAssembler.dispatchComputeIndirect(offset);
    }

    public void abandonTextureStaging(org.soutalab.celtium.glcompat.texture.TextureStaging staging) {
    }

}
