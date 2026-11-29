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

    // Object spaces.
    private int nextTexture = 1;
    private int nextBuffer = 1;
    private int nextSampler = 1;
    private int nextRenderbuffer = 1;
    private int nextFramebuffer = 1;
    private int nextVertexArray = 1;
    private long nextSync = 1L;
    final Map<Integer, DirectGlRecords.Texture> textures = new HashMap<>();
    final Map<Integer, DirectGlRecords.Buffer> buffers = new HashMap<>();
    final Map<Integer, DirectGlRecords.Sampler> samplers = new HashMap<>();
    final Map<Integer, DirectGlRecords.Renderbuffer> renderbuffers = new HashMap<>();
    final Map<Integer, DirectGlRecords.Framebuffer> framebuffers = new HashMap<>();
    final Map<Integer, DirectGlRecords.VertexArray> vertexArrays = new HashMap<>();

    // Fixed-function state.
    final Set<Integer> enabledCaps = new HashSet<>();
    final Map<Integer, Set<Integer>> enabledCapsIndexed = new HashMap<>();
    int blendSrcRgb = 1, blendDstRgb = 0, blendSrcAlpha = 1, blendDstAlpha = 0; // GL_ONE, GL_ZERO
    int blendEquationRgb = 0x8006, blendEquationAlpha = 0x8006; // GL_FUNC_ADD
    final float[] blendColor = {0f, 0f, 0f, 0f};
    int depthFunc = 0x0201; // GL_LESS
    boolean depthMask = true;
    final boolean[] colorMask = {true, true, true, true};
    int cullFaceMode = 0x0405; // GL_BACK
    int frontFaceMode = 0x0901; // GL_CCW
    int polygonMode = 0x1B02; // GL_FILL
    float polygonOffsetFactor, polygonOffsetUnits;
    int stencilFunc = 0x0207, stencilRef, stencilFuncMask = 0xFFFFFFFF; // GL_ALWAYS
    int stencilWriteMask = 0xFFFFFFFF;
    int stencilFail = 0x1E00, stencilDepthFail = 0x1E00, stencilPass = 0x1E00; // GL_KEEP
    final int[] viewport = {0, 0, 0, 0};
    final int[] scissor = {0, 0, 0, 0};
    final double[] depthRange = {0.0, 1.0};
    final float[] clearColor = {0f, 0f, 0f, 0f};
    double clearDepth = 1.0;
    int clearStencil;
    float lineWidth = 1.0f;
    float pointSize = 1.0f;
    int logicOp = 0x1503; // GL_COPY
    final Map<Integer, Integer> pixelStore = new HashMap<>();

    // Bindings.
    int activeTextureUnit;
    final Map<Long, Integer> boundTextures = new HashMap<>(); // (unit, target) -> texture id
    final Map<Integer, Integer> boundSamplers = new HashMap<>(); // unit -> sampler id
    final Map<Integer, Integer> boundBuffers = new HashMap<>(); // target -> buffer id
    final Map<Long, Integer> boundIndexedBuffers = new HashMap<>(); // (target, index) -> buffer id
    int boundVertexArray;
    final Map<Integer, Integer> boundFramebuffers = new HashMap<>(); // target -> fbo id
    int boundRenderbuffer;
    int drawBufferMode = 0x8CE0;
    int readBufferMode = 0x8CE0;
    final float[][] genericAttribs = new float[16][4];

    // Streaming (repack) buffers in sink space.
    private long streamVertexSinkId;
    private long streamVertexCapacity;
    private long streamIndexSinkId;
    private long streamIndexCapacity;

    private long lastPushedExtendedHash = Long.MIN_VALUE;
    private int droppedDraws;

    DirectGlRuntime() {
        this.vertexArrays.put(0, new DirectGlRecords.VertexArray());
    }

    // -- sink management ------------------------------------------------------

    public void setSink(DirectGlVulkanSink sink) {
        this.sink = sink;
    }

    DirectGlVulkanSink sink() {
        return this.sink;
    }

    int droppedDraws() {
        return this.droppedDraws;
    }

    // -- register sync (the interface-3 contract exchange) ----------------------

    /** Register -> converter: the excursion starts from Lane 2's truth. */
    public void syncFromRegister(LightStateRegister register) {
        RenderStateKey key = register.key();
        setCap(GL_BLEND, key.blendEnabled());
        setCap(GL_DEPTH_TEST, key.depthTestEnabled());
        this.depthMask = key.depthWriteEnabled();
        setCap(GL_STENCIL_TEST, key.stencilTestEnabled());
        setCap(GL_SCISSOR_TEST, key.scissorTestEnabled());
        setCap(GL_COLOR_LOGIC_OP, key.logicOpEnabled());
        setCap(GL_CULL_FACE, key.cullMode() != RenderStateKey.CULL_OFF);
        this.cullFaceMode = switch (key.cullMode()) {
            case RenderStateKey.CULL_FRONT -> 0x0404;
            case RenderStateKey.CULL_FRONT_AND_BACK -> 0x0408;
            default -> 0x0405;
        };
        this.polygonMode = switch (key.polygonMode()) {
            case RenderStateKey.POLYGON_LINE -> 0x1B01;
            case RenderStateKey.POLYGON_POINT -> 0x1B00;
            default -> 0x1B02;
        };
        int mask = key.colorWriteMask();
        for (int i = 0; i < 4; i++) {
            this.colorMask[i] = (mask & (1 << i)) != 0;
        }
        this.activeTextureUnit = key.activeTextureUnit();
        int bound = register.boundTextureId();
        if (bound != 0) {
            this.boundTextures.put(textureKey(this.activeTextureUnit, GL_TEXTURE_2D), bound);
        }
        float[] matrix = new float[16];
        register.currentMatrix(matrix);
        GLSMMatrices.setModelViewMatrix(new Matrix4f().set(matrix));
    }

    /** Converter -> register: Lane 2 re-reads the state the excursion leaves behind. */
    public void syncToRegister(LightStateRegister register) {
        register.setKey(stateKey());
        register.setActiveProgramId(this.programStore.currentProgram);
        Integer bound = this.boundTextures.get(textureKey(this.activeTextureUnit, GL_TEXTURE_2D));
        register.setBoundTextureId(bound == null ? 0 : bound);
        float[] matrix = new float[16];
        GLSMMatrices.getModelViewMatrix().get(matrix);
        register.setCurrentMatrix(matrix);
    }

    private void setCap(int cap, boolean enabled) {
        if (enabled) {
            this.enabledCaps.add(cap);
        } else {
            this.enabledCaps.remove(cap);
        }
    }

    /** The packed half of the draw state, from the tracked fixed-function values. */
    RenderStateKey stateKey() {
        int mask = 0;
        for (int i = 0; i < 4; i++) {
            if (this.colorMask[i]) {
                mask |= 1 << i;
            }
        }
        int cull = !this.enabledCaps.contains(GL_CULL_FACE) ? RenderStateKey.CULL_OFF
                : switch (this.cullFaceMode) {
                    case 0x0404 -> RenderStateKey.CULL_FRONT;
                    case 0x0408 -> RenderStateKey.CULL_FRONT_AND_BACK;
                    default -> RenderStateKey.CULL_BACK;
                };
        int polygon = switch (this.polygonMode) {
            case 0x1B01 -> RenderStateKey.POLYGON_LINE;
            case 0x1B00 -> RenderStateKey.POLYGON_POINT;
            default -> RenderStateKey.POLYGON_FILL;
        };
        return RenderStateKey.builder()
                .blendEnabled(this.enabledCaps.contains(GL_BLEND))
                .depthTestEnabled(this.enabledCaps.contains(GL_DEPTH_TEST))
                .depthWriteEnabled(this.depthMask)
                .stencilTestEnabled(this.enabledCaps.contains(GL_STENCIL_TEST))
                .scissorTestEnabled(this.enabledCaps.contains(GL_SCISSOR_TEST))
                .logicOpEnabled(this.enabledCaps.contains(GL_COLOR_LOGIC_OP))
                .cullMode(cull)
                .polygonMode(polygon)
                .colorWriteMask(mask)
                .activeTextureUnit(this.activeTextureUnit)
                .build();
    }

    /** Pushes the extended fixed state to the sink when it (or the dynamic rects) changed. */
    private void pushExtendedState() {
        if (this.sink == null) {
            return;
        }
        DirectGlVulkanSink.ExtendedFixedState state = DirectGlVulkanSink.ExtendedFixedState.of(
                blendFactor(this.blendSrcRgb), blendFactor(this.blendDstRgb),
                blendFactor(this.blendSrcAlpha), blendFactor(this.blendDstAlpha),
                blendOp(this.blendEquationRgb), blendOp(this.blendEquationAlpha),
                this.blendColor[0], this.blendColor[1], this.blendColor[2], this.blendColor[3],
                compareOp(this.depthFunc), logicOpVk(this.logicOp),
                compareOp(this.stencilFunc), this.stencilRef, this.stencilFuncMask, this.stencilWriteMask,
                stencilOp(this.stencilFail), stencilOp(this.stencilDepthFail), stencilOp(this.stencilPass),
                this.frontFaceMode == 0x0901, this.polygonOffsetFactor, this.polygonOffsetUnits,
                this.viewport[0], this.viewport[1], this.viewport[2], this.viewport[3],
                this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3],
                this.lineWidth);
        long signature = state.hash()
                ^ ((long) this.viewport[2] << 40) ^ ((long) this.viewport[3] << 24)
                ^ ((long) this.scissor[2] << 12) ^ Float.floatToIntBits(this.lineWidth);
        if (signature != this.lastPushedExtendedHash) {
            this.lastPushedExtendedHash = signature;
            this.sink.setExtendedFixedState(state);
        }
    }

    // GL -> Vulkan enum translations.
    static int blendFactor(int gl) {
        return switch (gl) {
            case 0 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ZERO;
            case 1 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
            case 0x0300 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_COLOR;
            case 0x0301 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_COLOR;
            case 0x0302 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA;
            case 0x0303 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
            case 0x0304 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_DST_ALPHA;
            case 0x0305 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_DST_ALPHA;
            case 0x0306 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_DST_COLOR;
            case 0x0307 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_DST_COLOR;
            case 0x0308 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA_SATURATE;
            case 0x8001 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_CONSTANT_COLOR;
            case 0x8002 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_COLOR;
            case 0x8003 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_CONSTANT_ALPHA;
            case 0x8004 -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_CONSTANT_ALPHA;
            default -> org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE;
        };
    }

    static int blendOp(int gl) {
        return switch (gl) {
            case 0x800A -> org.lwjgl.vulkan.VK10.VK_BLEND_OP_SUBTRACT;
            case 0x800B -> org.lwjgl.vulkan.VK10.VK_BLEND_OP_REVERSE_SUBTRACT;
            case 0x8007 -> org.lwjgl.vulkan.VK10.VK_BLEND_OP_MIN;
            case 0x8008 -> org.lwjgl.vulkan.VK10.VK_BLEND_OP_MAX;
            default -> org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD;
        };
    }

    static int compareOp(int gl) {
        return switch (gl) {
            case 0x0200 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_NEVER;
            case 0x0201 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_LESS;
            case 0x0202 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_EQUAL;
            case 0x0203 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_LESS_OR_EQUAL;
            case 0x0204 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_GREATER;
            case 0x0205 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_NOT_EQUAL;
            case 0x0206 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_GREATER_OR_EQUAL;
            case 0x0207 -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_ALWAYS;
            default -> org.lwjgl.vulkan.VK10.VK_COMPARE_OP_LESS_OR_EQUAL;
        };
    }

    static int stencilOp(int gl) {
        return switch (gl) {
            case 0 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_ZERO;
            case 0x1E01 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_REPLACE;
            case 0x1E02 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_INCREMENT_AND_CLAMP;
            case 0x1E03 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_DECREMENT_AND_CLAMP;
            case 0x1E04 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_INVERT;
            case 0x8507 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_INCREMENT_AND_WRAP;
            case 0x8508 -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_DECREMENT_AND_WRAP;
            default -> org.lwjgl.vulkan.VK10.VK_STENCIL_OP_KEEP;
        };
    }

    static int logicOpVk(int gl) {
        return switch (gl) {
            case 0x1500 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_CLEAR;
            case 0x1501 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND;
            case 0x1502 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND_REVERSE;
            case 0x1504 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_AND_INVERTED;
            case 0x1505 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NO_OP;
            case 0x1506 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_XOR;
            case 0x1507 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR;
            case 0x1508 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NOR;
            case 0x1509 -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_EQUIVALENT;
            case 0x150A -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_INVERT;
            case 0x150B -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR_REVERSE;
            case 0x150C -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_COPY_INVERTED;
            case 0x150D -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_OR_INVERTED;
            case 0x150E -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_NAND;
            case 0x150F -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_SET;
            default -> org.lwjgl.vulkan.VK10.VK_LOGIC_OP_COPY;
        };
    }

    static long textureKey(int unit, int target) {
        return ((long) unit << 32) | (target & 0xFFFFFFFFL);
    }

    // -- lifecycle / context answers ----------------------------------------------

    public void init() {
    }

    public void shutdown() {
        if (this.sink != null) {
            for (DirectGlRecords.Buffer buffer : this.buffers.values()) {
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

    // -- fixed-function state setters ------------------------------------------------

    public void enable(int cap) {
        this.enabledCaps.add(cap);
    }

    public void disable(int cap) {
        this.enabledCaps.remove(cap);
    }

    public void enablei(int cap, int index) {
        this.enabledCapsIndexed.computeIfAbsent(cap, key -> new HashSet<>()).add(index);
    }

    public void disablei(int cap, int index) {
        Set<Integer> set = this.enabledCapsIndexed.get(cap);
        if (set != null) {
            set.remove(index);
        }
    }

    public boolean isEnabledIndexed(int cap, int index) {
        Set<Integer> set = this.enabledCapsIndexed.get(cap);
        return set != null && set.contains(index);
    }

    public void blendFunc(int sfactor, int dfactor) {
        this.blendSrcRgb = sfactor;
        this.blendDstRgb = dfactor;
        this.blendSrcAlpha = sfactor;
        this.blendDstAlpha = dfactor;
    }

    public void blendFuncSeparate(int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        this.blendSrcRgb = srcRGB;
        this.blendDstRgb = dstRGB;
        this.blendSrcAlpha = srcAlpha;
        this.blendDstAlpha = dstAlpha;
    }

    public void blendFuncSeparatei(int buf, int srcRGB, int dstRGB, int srcAlpha, int dstAlpha) {
        if (buf == 0) {
            blendFuncSeparate(srcRGB, dstRGB, srcAlpha, dstAlpha);
        }
    }

    public void blendEquation(int mode) {
        this.blendEquationRgb = mode;
        this.blendEquationAlpha = mode;
    }

    public void blendEquationSeparate(int modeRGB, int modeAlpha) {
        this.blendEquationRgb = modeRGB;
        this.blendEquationAlpha = modeAlpha;
    }

    public void blendColor(float red, float green, float blue, float alpha) {
        this.blendColor[0] = red;
        this.blendColor[1] = green;
        this.blendColor[2] = blue;
        this.blendColor[3] = alpha;
    }

    public void depthFunc(int func) {
        this.depthFunc = func;
    }

    public void depthMask(boolean flag) {
        this.depthMask = flag;
    }

    public void colorMask(boolean red, boolean green, boolean blue, boolean alpha) {
        this.colorMask[0] = red;
        this.colorMask[1] = green;
        this.colorMask[2] = blue;
        this.colorMask[3] = alpha;
    }

    public void cullFace(int mode) {
        this.cullFaceMode = mode;
    }

    public void frontFace(int mode) {
        this.frontFaceMode = mode;
    }

    public void polygonMode(int face, int mode) {
        this.polygonMode = mode;
    }

    public void polygonOffset(float factor, float units) {
        this.polygonOffsetFactor = factor;
        this.polygonOffsetUnits = units;
    }

    public void stencilFunc(int func, int ref, int mask) {
        this.stencilFunc = func;
        this.stencilRef = ref;
        this.stencilFuncMask = mask;
    }

    public void stencilFuncSeparate(int face, int func, int ref, int mask) {
        stencilFunc(func, ref, mask);
    }

    public void stencilOp(int sfail, int dpfail, int dppass) {
        this.stencilFail = sfail;
        this.stencilDepthFail = dpfail;
        this.stencilPass = dppass;
    }

    public void stencilOpSeparate(int face, int sfail, int dpfail, int dppass) {
        stencilOp(sfail, dpfail, dppass);
    }

    public void stencilMask(int mask) {
        this.stencilWriteMask = mask;
    }

    public void stencilMaskSeparate(int face, int mask) {
        stencilMask(mask);
    }

    public void viewport(int x, int y, int width, int height) {
        this.viewport[0] = x;
        this.viewport[1] = y;
        this.viewport[2] = width;
        this.viewport[3] = height;
    }

    public void depthRange(double nearVal, double farVal) {
        this.depthRange[0] = nearVal;
        this.depthRange[1] = farVal;
    }

    public void scissor(int x, int y, int width, int height) {
        this.scissor[0] = x;
        this.scissor[1] = y;
        this.scissor[2] = width;
        this.scissor[3] = height;
    }

    public void clearColor(float red, float green, float blue, float alpha) {
        this.clearColor[0] = red;
        this.clearColor[1] = green;
        this.clearColor[2] = blue;
        this.clearColor[3] = alpha;
    }

    public void clearDepth(double depth) {
        this.clearDepth = depth;
    }

    public void clearStencil(int s) {
        this.clearStencil = s;
    }

    public void clear(int mask) {
        int aspects = framebufferAspects(mask);
        clearFramebuffer(aspects, this.clearColor[0], this.clearColor[1], this.clearColor[2],
                this.clearColor[3], (float) this.clearDepth, this.clearStencil);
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
        if (!this.depthMask) {
            aspects &= ~DirectGlVulkanSink.DEPTH_ASPECT;
        }
        if (this.stencilWriteMask == 0) {
            aspects &= ~DirectGlVulkanSink.STENCIL_ASPECT;
        }
        if (!this.colorMask[0] && !this.colorMask[1] && !this.colorMask[2] && !this.colorMask[3]) {
            aspects &= ~DirectGlVulkanSink.COLOR_ASPECT;
        }
        if (this.sink == null || aspects == 0) {
            return;
        }
        int drawFramebuffer = boundFramebufferId(GL_DRAW_FRAMEBUFFER);
        long target = ensureSinkFramebuffer(drawFramebuffer);
        if (drawFramebuffer == 0 || target != 0) {
            this.sink.framebufferOps().clearFramebuffer(target, new ClearSpec(aspects, r, g, b, a,
                    Math.clamp(depth, 0.0f, 1.0f), stencil, this.enabledCaps.contains(GL_SCISSOR_TEST),
                    this.scissor[0], this.scissor[1], this.scissor[2], this.scissor[3]));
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

    public void lineWidth(float width) {
        this.lineWidth = width;
    }

    public void pointSize(float size) {
        this.pointSize = size;
    }

    public void logicOp(int opcode) {
        this.logicOp = opcode;
    }

    public void hint(int target, int mode) {
    }

    public void pointParameterf(int pname, float param) {
    }

    public void pointParameteri(int pname, int param) {
    }

    public void drawBuffer(int mode) {
        this.drawBufferMode = mode;
        DirectGlRecords.Framebuffer fbo = currentFramebuffer(GL_FRAMEBUFFER);
        if (fbo != null) {
            fbo.drawBuffers.clear();
            fbo.drawBuffers.add(mode);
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
        }
        if (bufs.length > 0) {
            this.drawBufferMode = bufs[0];
        }
    }

    public void readBuffer(int mode) {
        this.readBufferMode = mode;
    }

    public void pixelStorei(int pname, int param) {
        this.pixelStore.put(pname, param);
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
    private boolean boundDrawIsGameMainTarget(int fboId) {
        FramebufferBindings bindings = FramebufferBindings.current();
        return bindings.drawIsMain() && bindings.drawFramebuffer() == fboId;
    }

    // -- generic state queries ---------------------------------------------------------

    public int getInteger(int pname) {
        return switch (pname) {
            case GL_MAX_TEXTURE_SIZE -> 16384;
            case GL_MAX_TEXTURE_IMAGE_UNITS -> 32;
            case GL_MAX_VERTEX_ATTRIBS -> 16;
            case 0x0D32 -> this.viewport[2]; // GL_MAX_VIEWPORT_DIMS handled by the buffer form
            default -> 0;
        };
    }

    public void getInteger(int pname, IntBuffer params) {
        if (pname == GL_VIEWPORT) {
            for (int i = 0; i < 4 && params.hasRemaining(); i++) {
                params.put(params.position() + i, this.viewport[i]);
            }
            return;
        }
        if (params.hasRemaining()) {
            params.put(params.position(), getInteger(pname));
        }
    }

    public int getIntegerIndexed(int pname, int index) {
        return getInteger(pname);
    }

    public long getInteger64Indexed(int pname, int index) {
        return getInteger(pname);
    }

    public float getFloat(int pname) {
        return 0.0f;
    }

    public void getFloat(int pname, FloatBuffer params) {
        if (params.hasRemaining()) {
            params.put(params.position(), getFloat(pname));
        }
    }

    public boolean getBoolean(int pname) {
        return this.enabledCaps.contains(pname);
    }

    public void getBoolean(int pname, ByteBuffer params) {
        if (params.hasRemaining()) {
            params.put(params.position(), (byte) (getBoolean(pname) ? 1 : 0));
        }
    }

    public String getString(int pname) {
        return switch (pname) {
            case GL_VENDOR -> "Celtium";
            case GL_RENDERER -> "Celtium Vulkan (direct-GL converter)";
            case GL_VERSION -> "4.6 (Compatibility Profile) Mesa-compatible";
            case GL_SHADING_LANGUAGE_VERSION -> "4.60";
            case GL_EXTENSIONS -> "";
            default -> "";
        };
    }

    public String getStringi(int name, int index) {
        return "";
    }

    public int getError() {
        return GL_NO_ERROR;
    }

    // -- sync objects ---------------------------------------------------------------------

    public long fenceSync(int condition, int flags) {
        return this.nextSync++;
    }

    public int clientWaitSync(long sync, int flags, long timeout) {
        // The converter's submissions are frame-ordered on one queue; a fence a mod waits on is
        // reported signaled rather than stalling the render thread on a proxy object.
        return GL_ALREADY_SIGNALED;
    }

    public void deleteSync(long sync) {
    }

    public void waitSync(long sync, int flags, long timeout) {
    }

    public void memoryBarrier(int barriers) {
        // Ordering between converter draws is submission order on the frame's one command
        // buffer; barriers with image/buffer targets GLSM expresses are recorded by the sink's
        // own transitions.
    }

    // -- textures ---------------------------------------------------------------------------

    private static final int GL_RGBA = 0x1908;
    private static final int GL_BGRA = 0x80E1;
    private static final int GL_RGB = 0x1907;
    private static final int GL_BGR = 0x80E0;
    private static final int GL_RED = 0x1903;
    private static final int GL_RG = 0x8227;
    private static final int GL_LUMINANCE = 0x1909;
    private static final int GL_LUMINANCE_ALPHA = 0x190A;
    private static final int GL_ALPHA = 0x1906;
    private static final int GL_UNSIGNED_INT_8_8_8_8_REV = 0x8367;
    private static final int GL_UNSIGNED_INT_8_8_8_8 = 0x8035;

    public int genTextures() {
        int id = this.nextTexture++;
        this.textures.put(id, new DirectGlRecords.Texture());
        return id;
    }

    public void genTextures(IntBuffer textures) {
        int position = textures.position();
        int remaining = textures.remaining();
        for (int i = 0; i < remaining; i++) {
            textures.put(position + i, genTextures());
        }
    }

    public int createTextures(int target) {
        int id = genTextures();
        this.textures.get(id).target = target;
        return id;
    }

    public void deleteTextures(int texture) {
        DirectGlRecords.Texture rec = this.textures.remove(texture);
        if (rec != null && rec.sinkCreated && this.sink != null) {
            this.sink.textureOps().destroyTexture(rec.sinkId);
        }
        this.boundTextures.values().removeIf(id -> id == texture);
    }

    public boolean isTexture(int texture) {
        return this.textures.containsKey(texture);
    }

    public void bindTexture(int target, int texture) {
        this.boundTextures.put(textureKey(this.activeTextureUnit, target), texture);
        if (texture != 0) {
            DirectGlRecords.Texture rec = this.textures.get(texture);
            if (rec != null && rec.target == 0) {
                rec.target = target;
            }
        }
    }

    public void bindTextureUnit(int unit, int texture) {
        this.boundTextures.put(textureKey(unit, GL_TEXTURE_2D), texture);
    }

    public void activeTexture(int texture) {
        this.activeTextureUnit = Math.max(0, texture - GL_TEXTURE0);
    }

    private DirectGlRecords.Texture boundTexture(int target) {
        Integer id = this.boundTextures.get(textureKey(this.activeTextureUnit, target));
        return id == null || id == 0 ? null : this.textures.get(id);
    }

    /** Converts one level's pixels to the RGBA8 shape the sink's texture table carries. */
    ByteBuffer toRgba(int width, int height, int format, int type, ByteBuffer pixels) {
        if (pixels == null) {
            return null;
        }
        ByteBuffer src = pixels.duplicate();
        int count = width * height;
        ByteBuffer out = ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder());
        if (format == GL_RGBA && type == GL_UNSIGNED_BYTE) {
            int limit = Math.min(src.remaining(), count * 4);
            ByteBuffer slice = src.slice();
            slice.limit(limit);
            out.put(slice);
        } else if (format == GL_BGRA && type == GL_UNSIGNED_INT_8_8_8_8_REV) {
            // Packed BGRA in memory order B,G,R,A per pixel already equals RGBA byte order
            // on a little-endian read of the packed int; the bytes in the buffer are B,G,R,A.
            for (int i = 0; i < count && src.remaining() >= 4; i++) {
                byte b = src.get(), g = src.get(), r = src.get(), a = src.get();
                out.put(r).put(g).put(b).put(a);
            }
        } else if (format == GL_BGRA && type == GL_UNSIGNED_BYTE) {
            for (int i = 0; i < count && src.remaining() >= 4; i++) {
                byte b = src.get(), g = src.get(), r = src.get(), a = src.get();
                out.put(r).put(g).put(b).put(a);
            }
        } else if ((format == GL_RGB || format == GL_BGR) && type == GL_UNSIGNED_BYTE) {
            boolean bgr = format == GL_BGR;
            for (int i = 0; i < count && src.remaining() >= 3; i++) {
                byte c0 = src.get(), c1 = src.get(), c2 = src.get();
                if (bgr) {
                    out.put(c2).put(c1).put(c0);
                } else {
                    out.put(c0).put(c1).put(c2);
                }
                out.put((byte) 0xFF);
            }
        } else if (format == GL_RED && type == GL_UNSIGNED_BYTE) {
            for (int i = 0; i < count && src.hasRemaining(); i++) {
                byte r = src.get();
                out.put(r).put((byte) 0).put((byte) 0).put((byte) 0xFF);
            }
        } else if (format == GL_LUMINANCE && type == GL_UNSIGNED_BYTE) {
            for (int i = 0; i < count && src.hasRemaining(); i++) {
                byte l = src.get();
                out.put(l).put(l).put(l).put((byte) 0xFF);
            }
        } else if (format == GL_LUMINANCE_ALPHA && type == GL_UNSIGNED_BYTE) {
            for (int i = 0; i < count && src.remaining() >= 2; i++) {
                byte l = src.get(), a = src.get();
                out.put(l).put(l).put(l).put(a);
            }
        } else if (format == GL_ALPHA && type == GL_UNSIGNED_BYTE) {
            for (int i = 0; i < count && src.hasRemaining(); i++) {
                byte a = src.get();
                out.put((byte) 0xFF).put((byte) 0xFF).put((byte) 0xFF).put(a);
            }
        } else {
            // An unconverted shape: pass the bytes through when the size already matches
            // RGBA8; otherwise the level's content is dropped (its dimensions still record).
            if (src.remaining() < count * 4) {
                return null;
            }
            ByteBuffer slice = src.slice();
            slice.limit(count * 4);
            out.put(slice);
        }
        out.flip();
        return out;
    }

    private void texImage(int textureId, DirectGlRecords.Texture rec, int level, int internalFormat,
                          int width, int height, int format, int type, ByteBuffer pixels) {
        if (rec == null) {
            return;
        }
        if (level == 0) {
            rec.width = width;
            rec.height = height;
            rec.internalFormat = internalFormat;
        }
        if (this.sink == null) {
            return;
        }
        if (!rec.sinkCreated && level == 0) {
            rec.sinkId = this.sink.textureOps().createTexture2D(width, height, internalFormat, 1);
            rec.sinkCreated = true;
        }
        if (rec.sinkCreated && pixels != null) {
            ByteBuffer rgba = toRgba(width, height, format, type, pixels);
            if (rgba != null) {
                this.sink.textureOps().writeTexture(rec.sinkId, level, 0, 0, width, height,
                        MemorySegment.ofBuffer(rgba));
            }
        }
    }

    private void texSubImage(int textureId, DirectGlRecords.Texture rec, int level, int x, int y,
                             int width, int height, int format, int type, ByteBuffer pixels) {
        if (rec == null || this.sink == null || !rec.sinkCreated || pixels == null) {
            return;
        }
        ByteBuffer rgba = toRgba(width, height, format, type, pixels);
        if (rgba != null) {
            this.sink.textureOps().writeTexture(rec.sinkId, level, x, y, width, height,
                    MemorySegment.ofBuffer(rgba));
        }
    }

    private static ByteBuffer bufferOf(IntBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        IntBuffer view = buffer.duplicate();
        ByteBuffer out = ByteBuffer.allocateDirect(view.remaining() * 4).order(ByteOrder.nativeOrder());
        out.asIntBuffer().put(view);
        return out;
    }

    private static ByteBuffer bufferOf(FloatBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        FloatBuffer view = buffer.duplicate();
        ByteBuffer out = ByteBuffer.allocateDirect(view.remaining() * 4).order(ByteOrder.nativeOrder());
        out.asFloatBuffer().put(view);
        return out;
    }

    private static ByteBuffer bufferOf(DoubleBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        DoubleBuffer view = buffer.duplicate();
        ByteBuffer out = ByteBuffer.allocateDirect(view.remaining() * 8).order(ByteOrder.nativeOrder());
        out.asDoubleBuffer().put(view);
        return out;
    }

    private static ByteBuffer bufferOf(ShortBuffer buffer) {
        if (buffer == null) {
            return null;
        }
        ShortBuffer view = buffer.duplicate();
        ByteBuffer out = ByteBuffer.allocateDirect(view.remaining() * 2).order(ByteOrder.nativeOrder());
        out.asShortBuffer().put(view);
        return out;
    }

    public void texImage2D(int target, int level, int internalFormat, int width, int height,
                           int border, int format, int type, ByteBuffer pixels) {
        DirectGlRecords.Texture rec = boundTexture(target);
        texImage(0, rec, level, internalFormat, width, height, format, type, pixels);
    }

    public void texImage2D(int target, int level, int internalFormat, int width, int height,
                           int border, int format, int type, IntBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bufferOf(pixels));
    }

    public void texImage2D(int target, int level, int internalFormat, int width, int height,
                           int border, int format, int type, FloatBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bufferOf(pixels));
    }

    public void texImage2D(int target, int level, int internalFormat, int width, int height,
                           int border, int format, int type, DoubleBuffer pixels) {
        texImage2D(target, level, internalFormat, width, height, border, format, type, bufferOf(pixels));
    }

    public void texImage2D(int target, int level, int internalFormat, int width, int height,
                           int border, int format, int type, long pixelBufferOffset) {
        DirectGlRecords.Texture rec = boundTexture(target);
        ByteBuffer pixels = readBoundPixelBuffer(pixelBufferOffset, width, height, format, type);
        texImage(0, rec, level, internalFormat, width, height, format, type, pixels);
    }

    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height,
                              int format, int type, ByteBuffer pixels) {
        texSubImage(0, boundTexture(target), level, xoffset, yoffset, width, height, format, type, pixels);
    }

    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height,
                              int format, int type, IntBuffer pixels) {
        texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, bufferOf(pixels));
    }

    public void texSubImage2D(int target, int level, int xoffset, int yoffset, int width, int height,
                              int format, int type, long pixels) {
        ByteBuffer data = readBoundPixelBuffer(pixels, width, height, format, type);
        texSubImage2D(target, level, xoffset, yoffset, width, height, format, type, data);
    }

    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width,
                                  int height, int format, int type, ByteBuffer pixels) {
        texSubImage(texture, this.textures.get(texture), level, xoffset, yoffset, width, height,
                format, type, pixels);
    }

    public void textureSubImage2D(int texture, int level, int xoffset, int yoffset, int width,
                                  int height, int format, int type, IntBuffer pixels) {
        textureSubImage2D(texture, level, xoffset, yoffset, width, height, format, type, bufferOf(pixels));
    }

    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width,
                                  int height, int border, int format, int type, ByteBuffer pixels) {
        texImage(texture, this.textures.get(texture), level, internalformat, width, height, format, type, pixels);
    }

    public void textureImage2DEXT(int texture, int target, int level, int internalformat, int width,
                                  int height, int border, int format, int type, IntBuffer pixels) {
        textureImage2DEXT(texture, target, level, internalformat, width, height, border, format, type,
                bufferOf(pixels));
    }

    /** Reads pixels out of the bound GL_PIXEL_UNPACK_BUFFER's shadow, when one is bound. */
    private ByteBuffer readBoundPixelBuffer(long offset, int width, int height, int format, int type) {
        Integer bufferId = this.boundBuffers.get(0x88EC); // GL_PIXEL_UNPACK_BUFFER
        if (bufferId == null) {
            return null;
        }
        DirectGlRecords.Buffer buffer = this.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null) {
            return null;
        }
        ByteBuffer view = buffer.shadow.duplicate();
        if (offset >= view.capacity()) {
            return null;
        }
        view.position((int) offset);
        return view.slice();
    }

    public void texImage1D(int target, int level, int internalFormat, int width, int border,
                           int format, int type, ByteBuffer pixels) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null && level == 0) {
            rec.width = width;
            rec.height = 1;
            rec.internalFormat = internalFormat;
        }
    }

    public void texImage3D(int target, int level, int internalFormat, int width, int height,
                           int depth, int border, int format, int type, ByteBuffer pixels) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null && level == 0) {
            rec.width = width;
            rec.height = height;
            rec.depth = depth;
            rec.internalFormat = internalFormat;
        }
    }

    public void texImage3D(int target, int level, int internalFormat, int width, int height,
                           int depth, int border, int format, int type, IntBuffer pixels) {
        texImage3D(target, level, internalFormat, width, height, depth, border, format, type,
                bufferOf(pixels));
    }

    public void texSubImage1D(int target, int level, int xoffset, int width, int format, int type,
                              ByteBuffer pixels) {
    }

    public void texSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset,
                              int width, int height, int depth, int format, int type, ByteBuffer pixels) {
    }

    public void textureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset,
                                  int width, int height, int depth, int format, int type,
                                  ByteBuffer pixels) {
    }

    public void texStorage1D(int target, int levels, int internalFormat, int width) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null) {
            rec.width = width;
            rec.height = 1;
            rec.internalFormat = internalFormat;
        }
    }

    public void texStorage2D(int target, int levels, int internalFormat, int width, int height) {
        DirectGlRecords.Texture rec = boundTexture(target);
        storage(rec, internalFormat, width, height, 1);
    }

    public void texStorage3D(int target, int levels, int internalFormat, int width, int height, int depth) {
        DirectGlRecords.Texture rec = boundTexture(target);
        storage(rec, internalFormat, width, height, depth);
    }

    public void textureStorage1D(int texture, int levels, int internalFormat, int width) {
        DirectGlRecords.Texture rec = this.textures.get(texture);
        if (rec != null) {
            rec.width = width;
            rec.height = 1;
            rec.internalFormat = internalFormat;
        }
    }

    public void textureStorage2D(int texture, int levels, int internalFormat, int width, int height) {
        storage(this.textures.get(texture), internalFormat, width, height, 1);
    }

    public void textureStorage3D(int texture, int levels, int internalFormat, int width, int height,
                                 int depth) {
        storage(this.textures.get(texture), internalFormat, width, height, depth);
    }

    private void storage(DirectGlRecords.Texture rec, int internalFormat, int width, int height, int depth) {
        if (rec == null) {
            return;
        }
        rec.width = width;
        rec.height = height;
        rec.depth = depth;
        rec.internalFormat = internalFormat;
        if (this.sink != null && !rec.sinkCreated) {
            rec.sinkId = this.sink.textureOps().createTexture2D(width, height, internalFormat, 1);
            rec.sinkCreated = true;
        }
    }

    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height,
                                     int border, ByteBuffer pixels) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null && level == 0) {
            rec.width = width;
            rec.height = height;
            rec.internalFormat = internalFormat;
        }
    }

    public void compressedTexImage2D(int target, int level, int internalFormat, int width, int height,
                                     int border, int imageSize, long data) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null && level == 0) {
            rec.width = width;
            rec.height = height;
            rec.internalFormat = internalFormat;
        }
    }

    public void compressedTexImage3D(int target, int level, int internalFormat, int width, int height,
                                     int depth, int border, ByteBuffer pixels) {
    }

    public void compressedTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset,
                                        int width, int height, int depth, int format, ByteBuffer pixels) {
    }

    public void compressedTextureSubImage3D(int texture, int level, int xoffset, int yoffset,
                                            int zoffset, int width, int height, int depth, int format,
                                            ByteBuffer pixels) {
    }

    public void copyTexImage1D(int target, int level, int internalFormat, int x, int y, int width,
                               int border) {
    }

    public void copyTexImage2D(int target, int level, int internalFormat, int x, int y, int width,
                               int height, int border) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null && level == 0) {
            rec.width = width;
            rec.height = height;
            rec.internalFormat = internalFormat;
        }
    }

    public void copyTexSubImage1D(int target, int level, int xoffset, int x, int y, int width) {
    }

    public void copyTexSubImage2D(int target, int level, int xoffset, int yoffset, int x, int y,
                                  int width, int height) {
    }

    public void copyTexSubImage3D(int target, int level, int xoffset, int yoffset, int zoffset,
                                  int x, int y, int width, int height) {
    }

    public void copyTextureSubImage2D(int texture, int target, int level, int xoffset, int yoffset,
                                      int x, int y, int width, int height) {
    }

    public void copyTextureSubImage3D(int texture, int level, int xoffset, int yoffset, int zoffset,
                                      int x, int y, int width, int height) {
    }

    public void getTexImage(int target, int level, int format, int type, ByteBuffer pixels) {
        // Content the GPU holds is not read back in this stage (see the class doc); the
        // caller's buffer is zero-filled so no stale bytes leak through.
        if (pixels != null) {
            ByteBuffer view = pixels.duplicate();
            while (view.hasRemaining()) {
                view.put((byte) 0);
            }
        }
    }

    public void getTexImage(int target, int level, int format, int type, IntBuffer pixels) {
        if (pixels != null) {
            IntBuffer view = pixels.duplicate();
            while (view.hasRemaining()) {
                view.put(0);
            }
        }
    }

    public void getTexImage(int target, int level, int format, int type, long pixelBufferOffset) {
    }

    public void getTextureImage(int texture, int level, int format, int type, ByteBuffer pixels) {
        getTexImage(GL_TEXTURE_2D, level, format, type, pixels);
    }

    public void getCompressedTexImage(int target, int level, ByteBuffer pixels) {
        getTexImage(target, level, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    }

    public void getCompressedTextureImage(int texture, int level, ByteBuffer pixels) {
        getTexImage(GL_TEXTURE_2D, level, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    }

    public void texParameteri(int target, int pname, int param) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null) {
            rec.intParams.put(pname, param);
        }
    }

    public void texParameterf(int target, int pname, float param) {
        DirectGlRecords.Texture rec = boundTexture(target);
        if (rec != null) {
            rec.floatParams.put(pname, param);
        }
    }

    public void texParameteriv(int target, int pname, IntBuffer params) {
        if (params.hasRemaining()) {
            texParameteri(target, pname, params.get(params.position()));
        }
    }

    public void texParameterfv(int target, int pname, FloatBuffer params) {
        if (params.hasRemaining()) {
            texParameterf(target, pname, params.get(params.position()));
        }
    }

    public void texParameterIiv(int target, int pname, IntBuffer params) {
        texParameteriv(target, pname, params);
    }

    public void texParameterIuiv(int target, int pname, IntBuffer params) {
        texParameteriv(target, pname, params);
    }

    public void textureParameteri(int texture, int target, int pname, int param) {
        DirectGlRecords.Texture rec = this.textures.get(texture);
        if (rec != null) {
            rec.intParams.put(pname, param);
        }
    }

    public void textureParameterf(int texture, int target, int pname, float param) {
        DirectGlRecords.Texture rec = this.textures.get(texture);
        if (rec != null) {
            rec.floatParams.put(pname, param);
        }
    }

    public void textureParameteriv(int texture, int target, int pname, IntBuffer params) {
        if (params.hasRemaining()) {
            textureParameteri(texture, target, pname, params.get(params.position()));
        }
    }

    public void textureParameterfv(int texture, int target, int pname, FloatBuffer params) {
        if (params.hasRemaining()) {
            textureParameterf(texture, target, pname, params.get(params.position()));
        }
    }

    public void textureParameterIiv(int texture, int target, int pname, IntBuffer params) {
        textureParameteriv(texture, target, pname, params);
    }

    public void textureParameterIuiv(int texture, int target, int pname, IntBuffer params) {
        textureParameteriv(texture, target, pname, params);
    }

    public int getTexParameteri(int target, int pname) {
        DirectGlRecords.Texture rec = boundTexture(target);
        return rec == null ? 0 : rec.intParams.getOrDefault(pname, 0);
    }

    public float getTexParameterf(int target, int pname) {
        DirectGlRecords.Texture rec = boundTexture(target);
        return rec == null ? 0f : rec.floatParams.getOrDefault(pname, 0f);
    }

    public int getTextureParameteri(int texture, int target, int pname) {
        DirectGlRecords.Texture rec = this.textures.get(texture);
        return rec == null ? 0 : rec.intParams.getOrDefault(pname, 0);
    }

    public float getTextureParameterf(int texture, int target, int pname) {
        DirectGlRecords.Texture rec = this.textures.get(texture);
        return rec == null ? 0f : rec.floatParams.getOrDefault(pname, 0f);
    }

    public int getTexLevelParameteri(int target, int level, int pname) {
        DirectGlRecords.Texture rec = boundTexture(target);
        return levelParam(rec, level, pname);
    }

    public int getTextureLevelParameteri(int texture, int level, int pname) {
        return levelParam(this.textures.get(texture), level, pname);
    }

    private int levelParam(DirectGlRecords.Texture rec, int level, int pname) {
        if (rec == null) {
            return 0;
        }
        return switch (pname) {
            case GL_TEXTURE_WIDTH -> Math.max(1, rec.width >> level);
            case GL_TEXTURE_HEIGHT -> Math.max(1, rec.height >> level);
            case GL_TEXTURE_INTERNAL_FORMAT -> rec.internalFormat;
            default -> 0;
        };
    }

    public void generateMipmap(int target) {
        // The sink's registry textures carry level 0; mip generation for converter textures is
        // served by the registry's own upload path when it materializes the texture.
    }

    public void generateTextureMipmap(int texture) {
    }

    public void clearTexImage(int texture, int level, int format, int type) {
    }

    public void clearTexSubImage(int texture, int level, int xoffset, int yoffset, int zoffset,
                                 int width, int height, int depth, int format, int type,
                                 ByteBuffer data) {
    }

    public void bindImageTexture(int unit, int texture, int level, boolean layered, int layer,
                                 int access, int format) {
    }

    public void copyImageSubData(int srcName, int srcTarget, int srcLevel, int srcX, int srcY,
                                 int srcZ, int dstName, int dstTarget, int dstLevel, int dstX,
                                 int dstY, int dstZ, int srcWidth, int srcHeight, int srcDepth) {
    }

    // -- samplers ---------------------------------------------------------------------------------

    public int genSamplers() {
        int id = this.nextSampler++;
        this.samplers.put(id, new DirectGlRecords.Sampler());
        return id;
    }

    public void deleteSamplers(int sampler) {
        this.samplers.remove(sampler);
        this.boundSamplers.values().removeIf(id -> id == sampler);
    }

    public boolean isSampler(int sampler) {
        return this.samplers.containsKey(sampler);
    }

    public void bindSampler(int unit, int sampler) {
        if (sampler == 0) {
            this.boundSamplers.remove(unit);
        } else {
            this.boundSamplers.put(unit, sampler);
        }
    }

    public void samplerParameteri(int sampler, int pname, int param) {
        DirectGlRecords.Sampler rec = this.samplers.get(sampler);
        if (rec != null) {
            rec.intParams.put(pname, param);
        }
    }

    public void samplerParameterf(int sampler, int pname, float param) {
        DirectGlRecords.Sampler rec = this.samplers.get(sampler);
        if (rec != null) {
            rec.floatParams.put(pname, param);
        }
    }

    // -- buffers ------------------------------------------------------------------------------------

    private static final int GL_PIXEL_UNPACK_BUFFER = 0x88EC;
    private static final int GL_PIXEL_PACK_BUFFER = 0x88EB;

    public int genBuffers() {
        int id = this.nextBuffer++;
        this.buffers.put(id, new DirectGlRecords.Buffer());
        return id;
    }

    public int createBuffers() {
        return genBuffers();
    }

    public void deleteBuffers(int buffer) {
        DirectGlRecords.Buffer rec = this.buffers.remove(buffer);
        if (rec != null && rec.sinkCreated && this.sink != null) {
            this.sink.bufferOps().destroyBuffer(rec.sinkId);
        }
        this.boundBuffers.values().removeIf(id -> id == buffer);
        this.boundIndexedBuffers.values().removeIf(id -> id == buffer);
    }

    public void deleteBuffers(IntBuffer buffers) {
        IntBuffer view = buffers.duplicate();
        while (view.hasRemaining()) {
            deleteBuffers(view.get());
        }
    }

    public boolean isBuffer(int buffer) {
        return this.buffers.containsKey(buffer);
    }

    public void bindBuffer(int target, int buffer) {
        if (buffer == 0) {
            this.boundBuffers.remove(target);
        } else {
            this.boundBuffers.put(target, buffer);
        }
        if (target == GL_ELEMENT_ARRAY_BUFFER) {
            currentVertexArray().elementBuffer = buffer;
        }
    }

    public void bindBufferBase(int target, int index, int buffer) {
        bindBuffer(target, buffer);
        if (buffer == 0) {
            this.boundIndexedBuffers.remove(indexedKey(target, index));
        } else {
            this.boundIndexedBuffers.put(indexedKey(target, index), buffer);
        }
    }

    public void bindBufferRange(int target, int index, int buffer, long offset, long size) {
        bindBufferBase(target, index, buffer);
    }

    public int getIndexedBufferBinding(int target, int index) {
        return this.boundIndexedBuffers.getOrDefault(indexedKey(target, index), 0);
    }

    private static long indexedKey(int target, int index) {
        return ((long) target << 32) | (index & 0xFFFFFFFFL);
    }

    private DirectGlRecords.Buffer boundBuffer(int target) {
        Integer id = this.boundBuffers.get(target);
        return id == null || id == 0 ? null : this.buffers.get(id);
    }

    private void bufferDataImpl(DirectGlRecords.Buffer rec, ByteBuffer data, long size, int usage) {
        if (rec == null) {
            return;
        }
        rec.usage = usage;
        long capacity = data != null ? data.remaining() : Math.max(0L, size);
        ByteBuffer shadow = ByteBuffer.allocateDirect((int) Math.max(1L, capacity))
                .order(ByteOrder.nativeOrder());
        if (data != null) {
            shadow.put(data.duplicate());
        }
        // The shadow's limit is its capacity, not the written length. A flip() here left a
        // size-form shadow (glBufferData with a size and no data) at limit 0, and every
        // later bufferSubData write into it - the client-array upload does exactly that
        // pair on every draw - overflowed, because the grow check in bufferSubDataImpl
        // measures capacity while put() honours the limit.
        shadow.position(0);
        shadow.limit(shadow.capacity());
        rec.shadow = shadow;
        syncBufferToSink(rec);
    }

    private void syncBufferToSink(DirectGlRecords.Buffer rec) {
        if (this.sink == null || rec.shadow == null) {
            return;
        }
        if (!rec.sinkCreated) {
            rec.sinkId = this.sink.bufferOps().createBuffer(rec.shadow.capacity(), 0);
            rec.sinkCreated = true;
        }
        ByteBuffer view = rec.shadow.duplicate();
        view.position(0);
        this.sink.bufferOps().writeBuffer(rec.sinkId, 0L, MemorySegment.ofBuffer(view));
    }

    private void bufferSubDataImpl(DirectGlRecords.Buffer rec, long offset, ByteBuffer data) {
        if (rec == null || data == null) {
            return;
        }
        if (rec.shadow == null) {
            bufferDataImpl(rec, null, offset + data.remaining(), 0x88E4);
        }
        ByteBuffer view = rec.shadow.duplicate();
        if (offset + data.remaining() > view.capacity()) {
            // Grow: GL would error; the converter grows the shadow and the sink buffer instead,
            // which keeps a sloppy mod rendering rather than corrupting memory.
            ByteBuffer grown = ByteBuffer.allocateDirect((int) (offset + data.remaining()))
                    .order(ByteOrder.nativeOrder());
            ByteBuffer old = rec.shadow.duplicate();
            old.position(0);
            grown.put(old);
            rec.shadow = grown;
            rec.sinkCreated = false;
            view = grown.duplicate();
        }
        view.position((int) offset);
        view.put(data.duplicate());
        if (this.sink != null) {
            if (!rec.sinkCreated) {
                syncBufferToSink(rec);
            } else {
                ByteBuffer slice = rec.shadow.duplicate();
                slice.position((int) offset);
                slice.limit((int) offset + data.remaining());
                this.sink.bufferOps().writeBuffer(rec.sinkId, offset,
                        MemorySegment.ofBuffer(slice.slice()));
            }
        }
    }

    public void bufferData(int target, long size, int usage) {
        bufferDataImpl(boundBuffer(target), null, size, usage);
    }

    public void bufferData(int target, ByteBuffer data, int usage) {
        bufferDataImpl(boundBuffer(target), data, data == null ? 0 : data.remaining(), usage);
    }

    public void bufferData(int target, FloatBuffer data, int usage) {
        bufferData(target, bufferOf(data), usage);
    }

    public void bufferData(int target, ShortBuffer data, int usage) {
        bufferData(target, bufferOf(data), usage);
    }

    public void bufferData(int target, IntBuffer data, int usage) {
        bufferData(target, bufferOf(data), usage);
    }

    public void bufferData(int target, DoubleBuffer data, int usage) {
        bufferData(target, bufferOf(data), usage);
    }

    public void bufferData(int target, int[] data, int usage) {
        bufferData(target, bufferOf(IntBuffer.wrap(data)), usage);
    }

    public void bufferData(int target, float[] data, int usage) {
        bufferData(target, bufferOf(FloatBuffer.wrap(data)), usage);
    }

    public void namedBufferData(int buffer, ByteBuffer data, int usage) {
        bufferDataImpl(this.buffers.get(buffer), data, data == null ? 0 : data.remaining(), usage);
    }

    public void namedBufferData(int buffer, FloatBuffer data, int usage) {
        namedBufferData(buffer, bufferOf(data), usage);
    }

    public void namedBufferData(int buffer, long size, int usage) {
        bufferDataImpl(this.buffers.get(buffer), null, size, usage);
    }

    public void bufferSubData(int target, long offset, ByteBuffer data) {
        bufferSubDataImpl(boundBuffer(target), offset, data);
    }

    public void bufferSubData(int target, long offset, ShortBuffer data) {
        bufferSubDataImpl(boundBuffer(target), offset, bufferOf(data));
    }

    public void bufferSubData(int target, long offset, IntBuffer data) {
        bufferSubDataImpl(boundBuffer(target), offset, bufferOf(data));
    }

    public void bufferSubData(int target, long offset, FloatBuffer data) {
        bufferSubDataImpl(boundBuffer(target), offset, bufferOf(data));
    }

    public void bufferSubData(int target, long offset, DoubleBuffer data) {
        bufferSubDataImpl(boundBuffer(target), offset, bufferOf(data));
    }

    public void namedBufferSubData(int buffer, long offset, ByteBuffer data) {
        bufferSubDataImpl(this.buffers.get(buffer), offset, data);
    }

    public void bufferStorage(int target, ByteBuffer data, int flags) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        bufferDataImpl(rec, data, data == null ? 0 : data.remaining(), 0x88E4);
        if (rec != null) {
            rec.immutable = true;
        }
    }

    public void bufferStorage(int target, long size, int flags) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        bufferDataImpl(rec, null, size, 0x88E4);
        if (rec != null) {
            rec.immutable = true;
        }
    }

    public ByteBuffer mapBuffer(int target, int access) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null || rec.shadow == null) {
            return null;
        }
        ByteBuffer view = rec.shadow.duplicate();
        view.position(0);
        // duplicate() resets the byte order to BIG_ENDIAN on current JDKs; a mapped view must
        // hand the caller the shadow's (native) order or typed writes land byte-swapped.
        view.order(rec.shadow.order());
        return view;
    }

    public ByteBuffer mapBuffer(int target, int access, long length, ByteBuffer old_buffer) {
        return mapBuffer(target, access);
    }

    public ByteBuffer mapBufferRange(int target, long offset, long length, int access) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null || rec.shadow == null) {
            return null;
        }
        ByteBuffer view = rec.shadow.duplicate();
        if (offset + length > view.capacity()) {
            return null;
        }
        view.position((int) offset);
        view.limit((int) (offset + length));
        ByteBuffer slice = view.slice();
        slice.order(rec.shadow.order());
        return slice;
    }

    public long mapBufferRangeAddress(int target, long offset, long length, int access) {
        ByteBuffer mapped = mapBufferRange(target, offset, length, access);
        if (mapped == null) {
            return 0L;
        }
        return MemorySegment.ofBuffer(mapped).address();
    }

    public boolean unmapBuffer(int target) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null) {
            return false;
        }
        // The shadow is the mapped memory itself, so unmapping is the flush to the sink.
        if (rec.sinkCreated && this.sink != null && rec.shadow != null) {
            ByteBuffer view = rec.shadow.duplicate();
            view.position(0);
            this.sink.bufferOps().writeBuffer(rec.sinkId, 0L, MemorySegment.ofBuffer(view));
        } else {
            syncBufferToSink(rec);
        }
        return true;
    }

    public void flushMappedBufferRange(int target, long offset, long length) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null || this.sink == null || !rec.sinkCreated || rec.shadow == null) {
            return;
        }
        ByteBuffer view = rec.shadow.duplicate();
        view.position((int) offset);
        view.limit((int) Math.min(view.capacity(), offset + length));
        this.sink.bufferOps().writeBuffer(rec.sinkId, offset, MemorySegment.ofBuffer(view.slice()));
    }

    public void getBufferSubData(int target, long offset, ByteBuffer data) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null || rec.shadow == null || data == null) {
            return;
        }
        ByteBuffer view = rec.shadow.duplicate();
        view.position((int) Math.min(offset, view.capacity()));
        view.limit((int) Math.min(view.capacity(), offset + data.remaining()));
        data.put(view.slice());
    }

    public void getBufferSubData(int target, long offset, ShortBuffer data) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 2).order(ByteOrder.nativeOrder());
        getBufferSubData(target, offset, bytes);
        bytes.flip();
        data.put(bytes.asShortBuffer());
    }

    public void getBufferSubData(int target, long offset, IntBuffer data) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 4).order(ByteOrder.nativeOrder());
        getBufferSubData(target, offset, bytes);
        bytes.flip();
        data.put(bytes.asIntBuffer());
    }

    public void getBufferSubData(int target, long offset, FloatBuffer data) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 4).order(ByteOrder.nativeOrder());
        getBufferSubData(target, offset, bytes);
        bytes.flip();
        data.put(bytes.asFloatBuffer());
    }

    public void getBufferSubData(int target, long offset, DoubleBuffer data) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(data.remaining() * 8).order(ByteOrder.nativeOrder());
        getBufferSubData(target, offset, bytes);
        bytes.flip();
        data.put(bytes.asDoubleBuffer());
    }

    public int getBufferParameteri(int target, int pname) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec == null) {
            return 0;
        }
        return switch (pname) {
            case GL_BUFFER_SIZE -> rec.shadow == null ? 0 : rec.shadow.capacity();
            case GL_BUFFER_USAGE -> rec.usage;
            default -> 0;
        };
    }

    public void copyBufferSubData(int readTarget, int writeTarget, long readOffset, long writeOffset,
                                  long size) {
        DirectGlRecords.Buffer src = boundBuffer(readTarget);
        DirectGlRecords.Buffer dst = boundBuffer(writeTarget);
        if (src == null || dst == null || src.shadow == null) {
            return;
        }
        ByteBuffer view = src.shadow.duplicate();
        view.position((int) readOffset);
        view.limit((int) Math.min(view.capacity(), readOffset + size));
        bufferSubDataImpl(dst, writeOffset, view.slice());
    }

    public void clearBufferData(int target, int internalformat, int format, int type, ByteBuffer data) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec != null && rec.shadow != null) {
            ByteBuffer view = rec.shadow.duplicate();
            while (view.hasRemaining()) {
                view.put((byte) 0);
            }
            syncBufferToSink(rec);
        }
    }

    public void clearBufferSubData(int target, int internalFormat, long offset, long size, int format,
                                   int type, ByteBuffer data) {
        DirectGlRecords.Buffer rec = boundBuffer(target);
        if (rec != null && rec.shadow != null) {
            ByteBuffer view = rec.shadow.duplicate();
            view.position((int) Math.min(offset, view.capacity()));
            view.limit((int) Math.min(view.capacity(), offset + size));
            while (view.hasRemaining()) {
                view.put((byte) 0);
            }
            if (rec.sinkCreated && this.sink != null) {
                ByteBuffer slice = rec.shadow.duplicate();
                slice.position((int) offset);
                slice.limit((int) Math.min(slice.capacity(), offset + size));
                this.sink.bufferOps().writeBuffer(rec.sinkId, offset,
                        MemorySegment.ofBuffer(slice.slice()));
            }
        }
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
        if (rec != null && rec.sinkCreated && this.sink != null) {
            this.sink.framebufferOps().destroyFramebuffer(rec.sinkId);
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
        if (rec.sinkCreated && this.sink != null) {
            this.sink.framebufferOps().destroyFramebuffer(rec.sinkId);
        }
        rec.sinkCreated = false;
        rec.sinkId = 0L;
        updateFramebufferExtent(rec);
    }

    private void updateFramebufferExtent(DirectGlRecords.Framebuffer rec) {
        int width = Integer.MAX_VALUE, height = Integer.MAX_VALUE;
        for (int textureId : rec.textureAttachments.values()) {
            DirectGlRecords.Texture texture = this.textures.get(textureId);
            if (texture != null) {
                width = Math.min(width, texture.width);
                height = Math.min(height, texture.height);
            }
        }
        for (int rbId : rec.renderbufferAttachments.values()) {
            DirectGlRecords.Renderbuffer rb = this.renderbuffers.get(rbId);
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
        if (this.sink == null || aspects == 0 || (filter != 0x2600 && filter != 0x2601)) {
            return;
        }
        long source = ensureSinkFramebuffer(readFramebuffer);
        long destination = ensureSinkFramebuffer(drawFramebuffer);
        if ((readFramebuffer == 0 || source != 0) && (drawFramebuffer == 0 || destination != 0)) {
            this.sink.framebufferOps().blitFramebuffer(source, destination, new BlitRegion(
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
        }
    }

    public void readPixels(int x, int y, int width, int height, int format, int type, ByteBuffer pixels) {
        // GPU-held content is not read back in this stage; zero-fill (see getTexImage).
        getTexImage(GL_TEXTURE_2D, 0, format, type, pixels);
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
        int id = this.nextRenderbuffer++;
        this.renderbuffers.put(id, new DirectGlRecords.Renderbuffer());
        return id;
    }

    public void deleteRenderbuffers(int renderbuffer) {
        DirectGlRecords.Renderbuffer rec = this.renderbuffers.remove(renderbuffer);
        if (rec != null) {
            for (DirectGlRecords.Framebuffer fbo : this.framebuffers.values()) {
                if (fbo.renderbufferAttachments.values().removeIf(id -> id == renderbuffer)) {
                    invalidateFramebuffer(fbo);
                }
            }
            if (this.sink != null && rec.sinkTextureId != 0L) {
                this.sink.textureOps().destroyTexture(rec.sinkTextureId);
            }
        }
        if (this.boundRenderbuffer == renderbuffer) {
            this.boundRenderbuffer = 0;
        }
    }

    public boolean isRenderbuffer(int renderbuffer) {
        return this.renderbuffers.containsKey(renderbuffer);
    }

    public void bindRenderbuffer(int target, int renderbuffer) {
        this.boundRenderbuffer = renderbuffer;
    }

    public void renderbufferStorage(int target, int internalformat, int width, int height) {
        renderbufferStorageMultisample(target, 0, internalformat, width, height);
    }

    public void renderbufferStorageMultisample(int target, int samples, int internalformat,
                                               int width, int height) {
        DirectGlRecords.Renderbuffer rec = this.renderbuffers.get(this.boundRenderbuffer);
        if (rec == null) {
            return;
        }
        long previous = rec.sinkTextureId;
        rec.sinkTextureId = this.sink == null || width <= 0 || height <= 0 ? 0L
                : this.sink.textureOps().createTexture2D(width, height, internalformat, 1);
        rec.internalFormat = internalformat;
        rec.width = width;
        rec.height = height;
        rec.samples = samples;
        for (DirectGlRecords.Framebuffer fbo : this.framebuffers.values()) {
            if (fbo.renderbufferAttachments.containsValue(this.boundRenderbuffer)) {
                invalidateFramebuffer(fbo);
            }
        }
        if (this.sink != null && previous != 0L) {
            this.sink.textureOps().destroyTexture(previous);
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
        if (rec == null || this.sink == null) {
            return 0L;
        }
        if (rec.sinkCreated) {
            return rec.sinkId;
        }
        long colorSinkId = 0L;
        long depthSinkId = 0L;
        for (Map.Entry<Integer, Integer> entry : rec.textureAttachments.entrySet()) {
            long sinkId = sinkTextureId(entry.getValue());
            if (entry.getKey() == GL_DEPTH_ATTACHMENT || entry.getKey() == GL_DEPTH_STENCIL_ATTACHMENT) {
                depthSinkId = sinkId;
            } else if (entry.getKey() >= GL_COLOR_ATTACHMENT0 && colorSinkId == 0L) {
                colorSinkId = sinkId;
            }
        }
        for (Map.Entry<Integer, Integer> entry : rec.renderbufferAttachments.entrySet()) {
            DirectGlRecords.Renderbuffer rb = this.renderbuffers.get(entry.getValue());
            if (rb == null) {
                continue;
            }
            if (entry.getKey() == GL_DEPTH_ATTACHMENT || entry.getKey() == GL_DEPTH_STENCIL_ATTACHMENT) {
                depthSinkId = rb.sinkTextureId;
            } else if (entry.getKey() >= GL_COLOR_ATTACHMENT0 && colorSinkId == 0L) {
                colorSinkId = rb.sinkTextureId;
            }
        }
        updateFramebufferExtent(rec);
        if (rec.width <= 0 || rec.height <= 0) {
            return 0L;
        }
        rec.sinkId = this.sink.framebufferOps().createFramebuffer(
                colorSinkId == 0L ? new long[0] : new long[] {colorSinkId},
                depthSinkId, rec.width, rec.height);
        rec.sinkCreated = rec.sinkId != 0L;
        return rec.sinkId;
    }

    /** The sink texture id for a GL texture name, creating the sink texture if it has storage. */
    long sinkTextureId(int textureId) {
        DirectGlRecords.Texture rec = this.textures.get(textureId);
        if (rec == null) {
            return 0L;
        }
        if (!rec.sinkCreated && this.sink != null && rec.width > 0) {
            rec.sinkId = this.sink.textureOps().createTexture2D(rec.width, rec.height,
                    rec.internalFormat, 1);
            rec.sinkCreated = true;
        }
        return rec.sinkCreated ? rec.sinkId : 0L;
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

    // -- vertex arrays --------------------------------------------------------------------------------

    public int genVertexArrays() {
        int id = this.nextVertexArray++;
        this.vertexArrays.put(id, new DirectGlRecords.VertexArray());
        return id;
    }

    public void deleteVertexArrays(int array) {
        this.vertexArrays.remove(array);
        if (this.boundVertexArray == array) {
            this.boundVertexArray = 0;
        }
    }

    public boolean isVertexArray(int array) {
        return this.vertexArrays.containsKey(array);
    }

    public void bindVertexArray(int array) {
        this.boundVertexArray = array;
        if (array != 0 && !this.vertexArrays.containsKey(array)) {
            this.vertexArrays.put(array, new DirectGlRecords.VertexArray());
        }
        Integer element = this.boundBuffers.get(GL_ELEMENT_ARRAY_BUFFER);
        DirectGlRecords.VertexArray vao = currentVertexArray();
        if (element != null) {
            vao.elementBuffer = element;
        }
    }

    DirectGlRecords.VertexArray currentVertexArray() {
        return this.vertexArrays.computeIfAbsent(this.boundVertexArray,
                key -> new DirectGlRecords.VertexArray());
    }

    private DirectGlRecords.Attrib attrib(int index) {
        return currentVertexArray().attribs.computeIfAbsent(index, key -> new DirectGlRecords.Attrib());
    }

    public void vertexAttribPointer(int index, int size, int type, boolean normalized, int stride,
                                    long pointer) {
        DirectGlRecords.Attrib attrib = attrib(index);
        attrib.size = size;
        attrib.type = type;
        attrib.normalized = normalized;
        attrib.stride = stride;
        attrib.offset = pointer;
        attrib.integer = false;
        Integer buffer = this.boundBuffers.get(GL_ARRAY_BUFFER);
        attrib.buffer = buffer == null ? 0 : buffer;
    }

    public void vertexAttribIPointer(int index, int size, int type, int stride, long pointer) {
        vertexAttribPointer(index, size, type, false, stride, pointer);
        attrib(index).integer = true;
    }

    public void enableVertexAttribArray(int index) {
        attrib(index).enabled = true;
    }

    public void disableVertexAttribArray(int index) {
        attrib(index).enabled = false;
    }

    public void vertexAttribDivisor(int index, int divisor) {
        attrib(index).divisor = divisor;
    }

    public void vertexAttribFormat(int attribindex, int size, int type, boolean normalized,
                                   int relativeoffset) {
        DirectGlRecords.Attrib attrib = attrib(attribindex);
        attrib.size = size;
        attrib.type = type;
        attrib.normalized = normalized;
        attrib.offset = relativeoffset;
        attrib.integer = false;
    }

    public void vertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) {
        vertexAttribFormat(attribindex, size, type, false, relativeoffset);
        attrib(attribindex).integer = true;
    }

    public void vertexAttribBinding(int attribindex, int bindingindex) {
        attrib(attribindex).bindingIndex = bindingindex;
    }

    public void bindVertexBuffer(int bindingindex, int buffer, long offset, int stride) {
        DirectGlRecords.Binding binding = currentVertexArray().bindings
                .computeIfAbsent(bindingindex, key -> new DirectGlRecords.Binding());
        binding.buffer = buffer;
        binding.offset = offset;
        binding.stride = stride;
    }

    public void getVertexAttribi(int index, int pname, IntBuffer params) {
        DirectGlRecords.Attrib attrib = currentVertexArray().attribs.get(index);
        int value = 0;
        if (attrib != null) {
            value = switch (pname) {
                case GL_VERTEX_ATTRIB_ARRAY_ENABLED -> attrib.enabled ? 1 : 0;
                case GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING -> attrib.buffer;
                case GL_VERTEX_ATTRIB_ARRAY_SIZE -> attrib.size;
                case GL_VERTEX_ATTRIB_ARRAY_STRIDE -> attrib.stride;
                case GL_VERTEX_ATTRIB_ARRAY_TYPE -> attrib.type;
                case GL_VERTEX_ATTRIB_ARRAY_NORMALIZED -> attrib.normalized ? 1 : 0;
                case GL_VERTEX_ATTRIB_ARRAY_DIVISOR -> attrib.divisor;
                default -> 0;
            };
        }
        if (params.hasRemaining()) {
            params.put(params.position(), value);
        }
    }

    public void vertexAttrib2f(int index, float v0, float v1) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
    }

    public void vertexAttrib3f(int index, float v0, float v1, float v2) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
        this.genericAttribs[index][2] = v2;
    }

    public void vertexAttrib4f(int index, float v0, float v1, float v2, float v3) {
        this.genericAttribs[index][0] = v0;
        this.genericAttribs[index][1] = v1;
        this.genericAttribs[index][2] = v2;
        this.genericAttribs[index][3] = v3;
    }

    public void primitiveRestartIndex(int index) {
    }

    public void abandonTextureStaging(org.soutalab.celtium.glcompat.texture.TextureStaging staging) {
    }

    // -- draw assembly -----------------------------------------------------------------------------------

    private static int typeSize(int glType) {
        return switch (glType) {
            case 0x1400, 0x1401 -> 1; // BYTE, UNSIGNED_BYTE
            case 0x1402, 0x1403 -> 2; // SHORT, UNSIGNED_SHORT
            case 0x1404, 0x1405, 0x1406 -> 4; // INT, UNSIGNED_INT, FLOAT
            case 0x140A -> 8; // DOUBLE
            default -> 4;
        };
    }

    private static PrimitiveTopology topologyOf(int mode) {
        return switch (mode) {
            case GL_POINTS -> PrimitiveTopology.POINTS;
            case GL_LINES -> PrimitiveTopology.LINES;
            case GL_LINE_STRIP, GL_LINE_LOOP -> PrimitiveTopology.LINE_STRIP;
            case GL_TRIANGLE_STRIP -> PrimitiveTopology.TRIANGLE_STRIP;
            case GL_TRIANGLE_FAN -> PrimitiveTopology.TRIANGLE_FAN;
            default -> PrimitiveTopology.TRIANGLES;
        };
    }

    /** One enabled per-vertex attribute, resolved against its binding. */
    private record ResolvedAttrib(int index, int buffer, int size, int type, boolean normalized,
                                  int stride, long offset) {
        int byteSize() {
            return size * typeSize(type);
        }

        int effectiveStride() {
            return stride == 0 ? byteSize() : stride;
        }
    }

    private java.util.List<ResolvedAttrib> resolvedAttribs() {
        DirectGlRecords.VertexArray vao = currentVertexArray();
        java.util.List<ResolvedAttrib> out = new java.util.ArrayList<>();
        java.util.List<Integer> indices = new java.util.ArrayList<>(vao.attribs.keySet());
        java.util.Collections.sort(indices);
        for (int index : indices) {
            DirectGlRecords.Attrib attrib = vao.attribs.get(index);
            if (!attrib.enabled || attrib.divisor > 0) {
                continue; // instanced attributes are a recorded limitation (class doc)
            }
            int buffer = attrib.buffer;
            long offset = attrib.offset;
            int stride = attrib.stride;
            if (attrib.bindingIndex >= 0) {
                DirectGlRecords.Binding binding = vao.bindings.get(attrib.bindingIndex);
                if (binding != null) {
                    buffer = binding.buffer;
                    offset += binding.offset;
                    if (binding.stride != 0) {
                        stride = binding.stride;
                    }
                }
            }
            out.add(new ResolvedAttrib(index, buffer, attrib.size, attrib.type, attrib.normalized,
                    stride, offset));
        }
        return out;
    }

    public void drawArrays(int mode, int first, int count) {
        assembleDraw(mode, first, count, false, 0, 0L, null, 1, 0, 0);
    }

    public void drawArraysInstanced(int mode, int first, int count, int primcount) {
        assembleDraw(mode, first, count, false, 0, 0L, null, primcount, 0, 0);
    }

    public void drawElements(int mode, int count, int type, long indices) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, 0, 0);
    }

    public void drawElements(int mode, int count, int type, ByteBuffer indices) {
        assembleDraw(mode, 0, count, true, type, 0L, indices, 1, 0, 0);
    }

    public void drawElements(int mode, ByteBuffer indices) {
        int type = GL_UNSIGNED_INT;
        int count = indices == null ? 0 : indices.remaining() / 4;
        assembleDraw(mode, 0, count, true, type, 0L, indices, 1, 0, 0);
    }

    public void drawElements(int mode, ShortBuffer indices) {
        ByteBuffer bytes = bufferOf(indices);
        int count = indices == null ? 0 : indices.remaining();
        assembleDraw(mode, 0, count, true, GL_UNSIGNED_SHORT, 0L, bytes, 1, 0, 0);
    }

    public void drawElements(int mode, IntBuffer indices) {
        ByteBuffer bytes = bufferOf(indices);
        int count = indices == null ? 0 : indices.remaining();
        assembleDraw(mode, 0, count, true, GL_UNSIGNED_INT, 0L, bytes, 1, 0, 0);
    }

    public void drawElementsInstanced(int mode, int count, int type, long indices, int primcount) {
        assembleDraw(mode, 0, count, true, type, indices, null, primcount, 0, 0);
    }

    public void drawElementsBaseVertex(int mode, int count, int type, long indices, int baseVertex) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, baseVertex, 0);
    }

    public void drawRangeElements(int mode, int start, int end, int count, int type, long indices) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, 0, 0);
    }

    public void drawRangeElementsBaseVertex(int mode, int start, int end, int count, int type,
                                            long indices, int baseVertex) {
        assembleDraw(mode, 0, count, true, type, indices, null, 1, baseVertex, 0);
    }

    public void multiDrawArrays(int mode, IntBuffer firsts, IntBuffer counts) {
        if (firsts == null || counts == null) {
            return;
        }
        IntBuffer f = firsts.duplicate();
        IntBuffer c = counts.duplicate();
        while (f.hasRemaining() && c.hasRemaining()) {
            drawArrays(mode, f.get(), c.get());
        }
    }

    public void multiDrawArrays(int mode, int[] firsts, int[] counts) {
        int n = Math.min(firsts.length, counts.length);
        for (int i = 0; i < n; i++) {
            drawArrays(mode, firsts[i], counts[i]);
        }
    }

    public void multiDrawElementsBaseVertex(int mode, long pCount, int type, long pIndices,
                                            int drawcount, long pBaseVertex) {
        // The arrays live at native addresses (LWJGL callers); read them through FFM.
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment counts = MemorySegment.ofAddress(pCount)
                    .reinterpret((long) drawcount * 4, arena, null);
            MemorySegment indices = MemorySegment.ofAddress(pIndices)
                    .reinterpret((long) drawcount * 8, arena, null);
            MemorySegment bases = MemorySegment.ofAddress(pBaseVertex)
                    .reinterpret((long) drawcount * 4, arena, null);
            for (int i = 0; i < drawcount; i++) {
                int count = counts.get(java.lang.foreign.ValueLayout.JAVA_INT, (long) i * 4);
                long indexPtr = indices.get(java.lang.foreign.ValueLayout.JAVA_LONG, (long) i * 8);
                int base = bases.get(java.lang.foreign.ValueLayout.JAVA_INT, (long) i * 4);
                assembleDraw(mode, 0, count, true, type, indexPtr, null, 1, base, 0);
            }
        } catch (RuntimeException failure) {
            this.droppedDraws++;
        }
    }

    public void multiDrawArraysIndirect(int mode, long indirect, int drawcount, int stride) {
        Integer bufferId = this.boundBuffers.get(0x8F3F); // GL_DRAW_INDIRECT_BUFFER
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null) {
            this.droppedDraws++;
            return;
        }
        int step = stride == 0 ? 16 : stride;
        for (int i = 0; i < drawcount; i++) {
            long at = indirect + (long) i * step;
            if (at + 16 > buffer.shadow.capacity()) {
                break;
            }
            int count = buffer.shadow.getInt((int) at);
            int instances = buffer.shadow.getInt((int) at + 4);
            int first = buffer.shadow.getInt((int) at + 8);
            int firstInstance = buffer.shadow.getInt((int) at + 12);
            assembleDraw(mode, first, count, false, 0, 0L, null, instances, 0, firstInstance);
        }
    }

    public void multiDrawElementsIndirect(int mode, int type, long indirect, int drawcount, int stride) {
        Integer bufferId = this.boundBuffers.get(0x8F3F);
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null) {
            this.droppedDraws++;
            return;
        }
        int step = stride == 0 ? 20 : stride;
        for (int i = 0; i < drawcount; i++) {
            long at = indirect + (long) i * step;
            if (at + 20 > buffer.shadow.capacity()) {
                break;
            }
            int count = buffer.shadow.getInt((int) at);
            int instances = buffer.shadow.getInt((int) at + 4);
            int firstIndex = buffer.shadow.getInt((int) at + 8);
            int baseVertex = buffer.shadow.getInt((int) at + 12);
            int firstInstance = buffer.shadow.getInt((int) at + 16);
            assembleDraw(mode, 0, count, true, type,
                    (long) firstIndex * typeSize(type), null, instances, baseVertex, firstInstance);
        }
    }

    public void dispatchCompute(int numGroupsX, int numGroupsY, int numGroupsZ) {
        DirectGlRecords.Program program = this.programStore.programs.get(this.programStore.currentProgram);
        if (program == null || !program.linked || program.sinkHandle == 0L || this.sink == null) {
            return;
        }
        flushUniforms(program);
        this.sink.dispatchCompute(new ComputeProgramHandle(program.sinkHandle),
                numGroupsX, numGroupsY, numGroupsZ);
    }

    public void dispatchComputeIndirect(long offset) {
        Integer bufferId = this.boundBuffers.get(0x8F3F);
        DirectGlRecords.Buffer buffer = bufferId == null ? null : this.buffers.get(bufferId);
        if (buffer == null || buffer.shadow == null || offset + 12 > buffer.shadow.capacity()) {
            return;
        }
        dispatchCompute(buffer.shadow.getInt((int) offset), buffer.shadow.getInt((int) offset + 4),
                buffer.shadow.getInt((int) offset + 8));
    }

    /**
     * The one draw path every draw variant funnels into: resolve the program, the canonical
     * vertex span (direct or re-packed), the index span, the render target, and submit.
     */
    private void assembleDraw(int mode, int first, int count, boolean indexed, int indexType,
                              long indexOffset, ByteBuffer clientIndices, int instanceCount,
                              int baseVertex, int firstInstance) {
        DirectGlRecords.Program program = this.programStore.programs.get(this.programStore.currentProgram);
        if (program == null || !program.linked || program.failed || program.sinkHandle == 0L
                || this.sink == null || count <= 0) {
            this.droppedDraws++;
            return;
        }
        java.util.List<ResolvedAttrib> attribs = resolvedAttribs();
        if (attribs.isEmpty()) {
            this.droppedDraws++;
            return;
        }
        for (ResolvedAttrib attrib : attribs) {
            DirectGlRecords.Buffer buffer = this.buffers.get(attrib.buffer());
            if (attrib.buffer() == 0 || buffer == null || buffer.shadow == null || !buffer.sinkCreated) {
                this.droppedDraws++;
                return;
            }
        }
        flushUniforms(program);
        pushExtendedState();

        int canonicalStride = 0;
        for (ResolvedAttrib attrib : attribs) {
            canonicalStride += attrib.byteSize();
        }

        // The vertex range the draw touches.
        int rangeStart;
        int rangeCount;
        int[] indexValues = null;
        if (indexed) {
            indexValues = readIndices(indexType, indexOffset, clientIndices, count);
            if (indexValues == null) {
                this.droppedDraws++;
                return;
            }
            int min = Integer.MAX_VALUE, max = Integer.MIN_VALUE;
            for (int value : indexValues) {
                min = Math.min(min, value);
                max = Math.max(max, value);
            }
            rangeStart = min == Integer.MAX_VALUE ? 0 : min;
            rangeCount = max == Integer.MIN_VALUE ? 0 : max - min + 1;
        } else {
            rangeStart = first;
            rangeCount = count;
        }
        if (rangeCount <= 0) {
            this.droppedDraws++;
            return;
        }

        boolean canonical = isCanonical(attribs, canonicalStride);
        VertexBindingSpan span;
        int drawFirstVertex;
        int drawVertexOffset;
        if (canonical) {
            ResolvedAttrib firstAttrib = attribs.get(0);
            DirectGlRecords.Buffer buffer = this.buffers.get(firstAttrib.buffer());
            long base = firstAttrib.offset();
            int capacity = (int) ((buffer.shadow.capacity() - base) / canonicalStride);
            span = new VertexBindingSpan(buffer.sinkId, base, canonicalStride, Math.max(0, capacity));
            drawFirstVertex = indexed ? 0 : first;
            drawVertexOffset = baseVertex;
        } else {
            span = repack(attribs, canonicalStride, rangeStart, rangeCount);
            if (span == null) {
                this.droppedDraws++;
                return;
            }
            drawFirstVertex = 0;
            drawVertexOffset = baseVertex - rangeStart;
        }

        IndexSpan indexSpan = null;
        DrawCommand command;
        if (indexed) {
            if (mode == GL_QUADS) {
                indexSpan = quadIndices(indexValues, canonical ? 0 : rangeStart);
                if (indexSpan == null) {
                    this.droppedDraws++;
                    return;
                }
                command = DrawCommand.drawIndexedInstanced(indexSpan.indexCount(), 0, 0,
                        instanceCount, firstInstance);
                submit(program, PrimitiveTopology.TRIANGLES, span, indexSpan, command);
                return;
            }
            if (!canonical || clientIndices != null) {
                // On the repack path the indices are rebased (range start folded in); on the
                // canonical path client indices upload as they are. Either way they ride the
                // streaming index buffer.
                indexSpan = streamIndices(indexValues, canonical ? 0 : rangeStart, indexType);
            } else {
                DirectGlRecords.Buffer element = this.buffers.get(currentVertexArray().elementBuffer);
                if (element == null || !element.sinkCreated) {
                    this.droppedDraws++;
                    return;
                }
                indexSpan = new IndexSpan(element.sinkId, indexOffset, count,
                        indexType == GL_UNSIGNED_INT ? IndexSpan.IndexType.UINT32
                                : IndexSpan.IndexType.UINT16);
            }
            if (indexSpan == null) {
                this.droppedDraws++;
                return;
            }
            command = DrawCommand.drawIndexedInstanced(count, 0, drawVertexOffset,
                    instanceCount, firstInstance);
        } else if (mode == GL_QUADS) {
            int[] sequential = new int[count];
            for (int i = 0; i < count; i++) {
                sequential[i] = rangeStart + i;
            }
            indexSpan = quadIndices(sequential, canonical ? 0 : rangeStart);
            if (indexSpan == null) {
                this.droppedDraws++;
                return;
            }
            command = DrawCommand.drawIndexedInstanced(indexSpan.indexCount(), 0, 0,
                    instanceCount, firstInstance);
            submit(program, PrimitiveTopology.TRIANGLES, span, indexSpan, command);
            return;
        } else {
            command = DrawCommand.drawInstanced(count, drawFirstVertex, instanceCount, firstInstance);
        }
        submit(program, topologyOf(mode), span, indexSpan, command);
    }

    private void submit(DirectGlRecords.Program program, PrimitiveTopology topology,
                        VertexBindingSpan span, IndexSpan indexSpan, DrawCommand command) {
        int fboId = boundFramebufferId(GL_DRAW_FRAMEBUFFER);
        int renderTargetId = 0;
        if (fboId != 0) {
            DirectGlRecords.Framebuffer fbo = this.framebuffers.get(fboId);
            if (fbo != null) {
                for (int unit : program.samplerUnits) {
                    Integer texture = this.boundTextures.get(textureKey(unit, GL_TEXTURE_2D));
                    if (texture != null && texture != 0 && fbo.textureAttachments.containsValue(texture)) {
                        this.droppedDraws++;
                        DirectGlRefusalCensus.note(FEEDBACK, "draw samples its framebuffer attachment");
                        return;
                    }
                }
            }
            if (boundDrawIsGameMainTarget(fboId)) {
                // The bound framebuffer is the game's main render target: submit against the
                // sink's main target (id 0) instead of realizing it as a side target. Game-created
                // framebuffers have no record at this seat (their names come from the capture
                // window and their attachments are never forwarded here), so realization refused
                // every world-phase draw under the main binding; and realizing the main target as
                // a side target would land the draw in a copy of the game's colour texture, not in
                // the presented frame. The classification is the backend's own, reused as-is.
                DirectGlRefusalCensus.noteMainTargetRemap();
            } else {
                long sinkFbo = ensureSinkFramebuffer(fboId);
                if (sinkFbo == 0L) {
                    this.droppedDraws++;
                    DirectGlRefusalCensus.note(TARGET_INCOMPATIBLE, "draw framebuffer could not be realized");
                    return;
                }
                renderTargetId = (int) sinkFbo;
            }
        }
        if (program.samplerUnits.length > 0) {
            long[] samplerTextures = new long[program.samplerUnits.length];
            for (int i = 0; i < samplerTextures.length; i++) {
                if (!"sampler2D".equals(program.compiled.samplers().get(i).type())) continue;
                Integer name = this.boundTextures.get(textureKey(program.samplerUnits[i], GL_TEXTURE_2D));
                if (name != null) {
                    long texture = sinkTextureId(name);
                    samplerTextures[i] = texture == 0 ? name : texture;
                }
            }
            this.sink.shaderOps().setProgramSamplerTextures(program.sinkHandle, samplerTextures);
        }
        DirectGlDrawState state = new DirectGlDrawState(stateKey(), program.sinkHandle, topology,
                renderTargetId);
        this.sink.submitDraw(state, span, indexSpan, command);
    }

    private boolean isCanonical(java.util.List<ResolvedAttrib> attribs, int canonicalStride) {
        int buffer = attribs.get(0).buffer();
        long cumulative = 0L;
        long base = attribs.get(0).offset();
        for (ResolvedAttrib attrib : attribs) {
            if (attrib.buffer() != buffer) {
                return false;
            }
            if (attrib.offset() - base != cumulative) {
                return false;
            }
            if (attribs.size() > 1 && attrib.effectiveStride() != canonicalStride) {
                return false;
            }
            cumulative += attrib.byteSize();
        }
        return true;
    }

    /** Re-packs the touched vertex range into the streaming buffer in canonical order. */
    private VertexBindingSpan repack(java.util.List<ResolvedAttrib> attribs, int canonicalStride,
                                     int rangeStart, int rangeCount) {
        long needed = (long) canonicalStride * rangeCount;
        ByteBuffer stream = streamVertexShadow(needed);
        if (stream == null) {
            return null;
        }
        for (int v = 0; v < rangeCount; v++) {
            int srcVertex = rangeStart + v;
            int dstBase = v * canonicalStride;
            int cursor = dstBase;
            for (ResolvedAttrib attrib : attribs) {
                DirectGlRecords.Buffer buffer = this.buffers.get(attrib.buffer());
                ByteBuffer shadow = buffer.shadow.duplicate();
                long src = attrib.offset() + (long) srcVertex * attrib.effectiveStride();
                if (src + attrib.byteSize() > shadow.capacity()) {
                    return null;
                }
                for (int i = 0; i < attrib.byteSize(); i++) {
                    stream.put(cursor + i, shadow.get((int) src + i));
                }
                cursor += attrib.byteSize();
            }
        }
        stream.position(0);
        this.sink.bufferOps().writeBuffer(this.streamVertexSinkId, 0L, MemorySegment.ofBuffer(stream));
        return new VertexBindingSpan(this.streamVertexSinkId, 0L, canonicalStride, rangeCount);
    }

    private ByteBuffer streamVertexShadow(long needed) {
        if (this.streamVertexCapacity < needed) {
            long capacity = Math.max(needed, 1L << 16);
            if (this.streamVertexSinkId != 0L) {
                this.sink.bufferOps().destroyBuffer(this.streamVertexSinkId);
            }
            this.streamVertexSinkId = this.sink.bufferOps().createBuffer(capacity, 0);
            this.streamVertexCapacity = capacity;
        }
        return ByteBuffer.allocateDirect((int) needed).order(ByteOrder.nativeOrder());
    }

    /** Writes rebased indices into the streaming index buffer and returns their span. */
    private IndexSpan streamIndices(int[] values, int subtract, int glType) {
        boolean wide = glType == GL_UNSIGNED_INT;
        long bytes = (long) values.length * (wide ? 4 : 2);
        if (this.streamIndexCapacity < bytes) {
            long capacity = Math.max(bytes, 1L << 15);
            if (this.streamIndexSinkId != 0L) {
                this.sink.bufferOps().destroyBuffer(this.streamIndexSinkId);
            }
            this.streamIndexSinkId = this.sink.bufferOps().createBuffer(capacity, 0);
            this.streamIndexCapacity = capacity;
        }
        ByteBuffer shadow = ByteBuffer.allocateDirect((int) bytes).order(ByteOrder.nativeOrder());
        for (int value : values) {
            if (wide) {
                shadow.putInt(value - subtract);
            } else {
                shadow.putShort((short) (value - subtract));
            }
        }
        shadow.flip();
        this.sink.bufferOps().writeBuffer(this.streamIndexSinkId, 0L, MemorySegment.ofBuffer(shadow));
        return new IndexSpan(this.streamIndexSinkId, 0L, values.length,
                wide ? IndexSpan.IndexType.UINT32 : IndexSpan.IndexType.UINT16);
    }

    /** Expands quad indices (four per quad) into triangle indices (six per quad). */
    private IndexSpan quadIndices(int[] quadVertices, int subtract) {
        int quads = quadVertices.length / 4;
        if (quads == 0) {
            return null;
        }
        int[] triangles = new int[quads * 6];
        for (int q = 0; q < quads; q++) {
            int a = quadVertices[q * 4], b = quadVertices[q * 4 + 1];
            int c = quadVertices[q * 4 + 2], d = quadVertices[q * 4 + 3];
            triangles[q * 6] = a;
            triangles[q * 6 + 1] = b;
            triangles[q * 6 + 2] = c;
            triangles[q * 6 + 3] = a;
            triangles[q * 6 + 4] = c;
            triangles[q * 6 + 5] = d;
        }
        return streamIndices(triangles, subtract, GL_UNSIGNED_INT);
    }

    private int[] readIndices(int type, long offset, ByteBuffer clientIndices, int count) {
        int[] out = new int[count];
        if (clientIndices != null) {
            ByteBuffer view = clientIndices.duplicate();
            for (int i = 0; i < count; i++) {
                if (type == GL_UNSIGNED_INT) {
                    if (view.remaining() < 4) {
                        return null;
                    }
                    out[i] = view.getInt();
                } else if (type == GL_UNSIGNED_SHORT) {
                    if (view.remaining() < 2) {
                        return null;
                    }
                    out[i] = view.getShort() & 0xFFFF;
                } else {
                    if (!view.hasRemaining()) {
                        return null;
                    }
                    out[i] = view.get() & 0xFF;
                }
            }
            return out;
        }
        DirectGlRecords.Buffer element = this.buffers.get(currentVertexArray().elementBuffer);
        if (element == null || element.shadow == null) {
            return null;
        }
        ByteBuffer shadow = element.shadow.duplicate();
        for (int i = 0; i < count; i++) {
            long at = offset + (long) i * typeSize(type);
            if (at + typeSize(type) > shadow.capacity()) {
                return null;
            }
            if (type == GL_UNSIGNED_INT) {
                out[i] = shadow.getInt((int) at);
            } else if (type == GL_UNSIGNED_SHORT) {
                out[i] = shadow.getShort((int) at) & 0xFFFF;
            } else {
                out[i] = shadow.get((int) at) & 0xFF;
            }
        }
        return out;
    }
}
