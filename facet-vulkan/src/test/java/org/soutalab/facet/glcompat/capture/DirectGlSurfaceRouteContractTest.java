package org.soutalab.facet.glcompat.capture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlitRegion;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockBufferDesc;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.ClearSpec;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.core.shader.SpirvModuleBundle;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.DirectGlDispatcher;
import org.soutalab.facet.glcompat.GLContextState;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMPrograms;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.FramebufferBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;

/**
 * The converter-side half of the GL-less surface's execution routes (fp2
 * acceptance leg rerun 10): the capture routes the hint's new entries delegate
 * to, driven against the production executor with a recording sink. A guest
 * memory barrier reaches the sink with its bits intact; a compute dispatch
 * issued through the route reaches the sink with its block buffers resolved
 * against the bindings the bind routes supplied (base form: whole buffer;
 * range form: the caller's offset and size); an indirect draw issued through
 * the routes assembles one sink draw per command in the indirect buffer, with
 * the command's vertex count intact. The surface half (transformer rewrite to
 * the hint entries, the clip ledger) is pinned in forge122's
 * FacetGllessSurfaceExecutionRouteTest.
 */
final class DirectGlSurfaceRouteContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_ARRAY = 0x8074;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_DRAW_INDIRECT_BUFFER = 0x8F3F;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_DYNAMIC_DRAW = 0x88E8;
    private static final int GL_COMPUTE_SHADER = 0x91B9;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_SHADER_STORAGE_BARRIER_BIT = 0x00002000;
    private static final int GL_TEXTURE_FETCH_BARRIER_BIT = 0x00000008;

    private static final String COMPUTE_SOURCE = """
            #version 450
            layout(local_size_x = 8) in;
            uniform float scale;
            layout(std430, binding = 3) buffer Values {
                float data[];
            } values;
            void main() {
                values.data[gl_GlobalInvocationID.x] *= scale;
            }
            """;

    private RecordingSink sink;
    private long droppedBefore;

    @BeforeEach
    void connectProductionSink() {
        FramebufferBindings.current().reset();
        this.sink = new RecordingSink();
        DirectGlExecutor.EXECUTOR.setSink(this.sink);
        LightStateRegister register = Lane2StateMirror.current().register();
        DirectGlDispatcher.attachRegister(register);
        GLContextState ctx = GLStateManager.ctx();
        if (!ctx.vaos.isInitialized()) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
        this.droppedBefore = DirectGlExecutor.EXECUTOR.droppedDraws();
    }

    @AfterEach
    void disconnect() throws Exception {
        DirectGlDispatcher.attachRegister(null);
        uninstallEntry();
        ClientArrayRange.consumePublished();
        DirectGlExecutor.EXECUTOR.setSink(null);
        FramebufferBindings.current().reset();
    }

    @Test
    void memoryBarrierRouteReachesTheSinkWithItsBitsIntact() {
        DirectGlCaptureEntry.memoryBarrierRoute(GL_SHADER_STORAGE_BARRIER_BIT);
        assertEquals(java.util.List.of(GL_SHADER_STORAGE_BARRIER_BIT), this.sink.barrierCalls,
                "the guest barrier reaches the sink as the same bit mask the caller issued");
    }

    @Test
    void textureBarrierRouteReachesTheSinkAsTheTextureFetchBit() {
        DirectGlCaptureEntry.textureBarrierRoute();
        assertEquals(java.util.List.of(GL_TEXTURE_FETCH_BARRIER_BIT), this.sink.barrierCalls,
                "glTextureBarrier is by definition the texture-fetch ordering, and it reaches "
                        + "the sink under the bit glMemoryBarrier names for that ordering");
    }

    @Test
    void dispatchRouteReachesTheSinkWithBlocksResolvedFromTheBindRoutes() {
        int program = GLSMPrograms.glCreateProgram();
        int cs = GLSMPrograms.glCreateShader(GL_COMPUTE_SHADER);
        GLSMPrograms.glShaderSource(cs, COMPUTE_SOURCE);
        GLSMPrograms.glAttachShader(program, cs);
        GLSMPrograms.glLinkProgram(program);
        Assumptions.assumeTrue(DirectGlExecutor.EXECUTOR.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");

        int ssbo = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo);
        GLSMBuffers.glBufferData(GL_SHADER_STORAGE_BUFFER,
                ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()), GL_DYNAMIC_DRAW);
        GLSMBuffers.glBindBuffer(GL_SHADER_STORAGE_BUFFER, 0);

        GLSMPrograms.glUseProgram(program);
        DirectGlCaptureEntry.bindBufferBaseRoute(GL_SHADER_STORAGE_BUFFER, 3, ssbo);
        DirectGlCaptureEntry.dispatchComputeRoute(2, 1, 1);
        assertEquals(1, this.sink.computeDispatches,
                "the routed dispatch reaches the sink");
        BlockBufferDesc base = lastBlockBuffer();
        assertTrue(base.bufferHandle() != 0L,
                "the block resolves to the buffer the bind route supplied, not the zero stand-in");
        assertEquals(-1L, base.sizeBytes(),
                "the base form supplies the whole buffer");

        DirectGlCaptureEntry.bindBufferRangeRoute(GL_SHADER_STORAGE_BUFFER, 3, ssbo, 16L, 32L);
        DirectGlCaptureEntry.dispatchComputeRoute(1, 1, 1);
        assertEquals(2, this.sink.computeDispatches,
                "the second routed dispatch reaches the sink too");
        BlockBufferDesc range = lastBlockBuffer();
        assertEquals(base.bufferHandle(), range.bufferHandle(),
                "the range form resolves the same buffer");
        assertEquals(16L, range.offsetBytes(), "with the caller's offset intact");
        assertEquals(32L, range.sizeBytes(), "and the caller's size intact");
        GLSMPrograms.glUseProgram(0);
    }

    private BlockBufferDesc lastBlockBuffer() {
        assertTrue(!this.sink.blockBufferPushes.isEmpty(), "the dispatch pushed block buffers");
        BlockBufferDesc[] last = this.sink.blockBufferPushes.get(this.sink.blockBufferPushes.size() - 1);
        assertEquals(1, last.length, "the compute program carries the one storage block");
        return last[0];
    }

    @Test
    void indirectRoutesAssembleOneSinkDrawPerCommand() throws Exception {
        assumeShaderCompiler();
        installEntry();
        int vbo = DirectGlExecutor.EXECUTOR.genBuffers();
        DirectGlExecutor.EXECUTOR.bindBuffer(GL_ARRAY_BUFFER, vbo);
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 3 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {-1f, -1f, 0f, 1f, -1f, 0f, 0f, 1f, 0f});
        DirectGlExecutor.EXECUTOR.bufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);
        DirectGlExecutor.EXECUTOR.bindBuffer(GL_ARRAY_BUFFER, 0);

        int ibo = DirectGlExecutor.EXECUTOR.genBuffers();
        DirectGlExecutor.EXECUTOR.bindBuffer(GL_DRAW_INDIRECT_BUFFER, ibo);
        ByteBuffer commands = ByteBuffer.allocateDirect(2 * 16).order(ByteOrder.nativeOrder());
        // Two DrawArraysIndirectCommand structs: count 3, instanceCount 1, first 0, firstInstance 0.
        for (int i = 0; i < 2; i++) {
            commands.putInt(3).putInt(1).putInt(0).putInt(0);
        }
        commands.flip();
        DirectGlExecutor.EXECUTOR.bufferData(GL_DRAW_INDIRECT_BUFFER, commands, GL_STATIC_DRAW);
        DirectGlExecutor.EXECUTOR.bindBuffer(GL_DRAW_INDIRECT_BUFFER, 0);
        try {
            call("glBindBuffer", GL_ARRAY_BUFFER, vbo);
            GLStateManager.glEnableClientState(GL_VERTEX_ARRAY);
            call("glVertexPointer", 3, GL_FLOAT, 0, 0L);
            call("glBindBuffer", GL_DRAW_INDIRECT_BUFFER, ibo);
            int drawsBefore = this.sink.draws.size();
            DirectGlCaptureEntry.multiDrawArraysIndirectRoute(GL_TRIANGLES, 0L, 2, 0);
            assertEquals(drawsBefore + 2, this.sink.draws.size(),
                    "one sink draw per command in the indirect buffer");
            assertEquals(3, this.sink.draws.get(drawsBefore).command().vertexCount(),
                    "the first draw carries the command's vertex count");
            assertEquals(3, this.sink.draws.get(drawsBefore + 1).command().vertexCount(),
                    "and so does the second");
            DirectGlCaptureEntry.drawArraysIndirectRoute(GL_TRIANGLES, 0L);
            assertEquals(drawsBefore + 3, this.sink.draws.size(),
                    "the single-command form assembles exactly one more draw");
            assertEquals(this.droppedBefore, DirectGlExecutor.EXECUTOR.droppedDraws(),
                    "no indirect draw on the routed path is dropped");
        } finally {
            GLStateManager.glDisableClientState(GL_VERTEX_ARRAY);
            call("glBindBuffer", GL_ARRAY_BUFFER, 0);
            call("glBindBuffer", GL_DRAW_INDIRECT_BUFFER, 0);
        }
    }

    @Test
    void pluralBindRoutesExpandIntoTheIndexedState() {
        int buffer = GLSMBuffers.glGenBuffers();
        IntBuffer buffers = MemoryUtil.memAllocInt(2);
        LongBuffer offsets = MemoryUtil.memAllocLong(2);
        LongBuffer sizes = MemoryUtil.memAllocLong(2);
        try {
            long buffersAddress = MemoryUtil.memAddress(buffers);
            MemoryUtil.memPutInt(buffersAddress, buffer);
            MemoryUtil.memPutInt(buffersAddress + 4L, 0);
            DirectGlCaptureEntry.bindBuffersBaseRoute(GL_SHADER_STORAGE_BUFFER, 6, 2, buffersAddress);
            assertEquals(buffer, GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 6),
                    "element 0 lands at first + 0");
            assertEquals(0, GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 7),
                    "a zero element unbinds first + 1");

            MemoryUtil.memPutInt(buffersAddress, buffer);
            MemoryUtil.memPutLong(MemoryUtil.memAddress(offsets), 8L);
            MemoryUtil.memPutLong(MemoryUtil.memAddress(sizes), 16L);
            DirectGlCaptureEntry.bindBuffersRangeRoute(GL_SHADER_STORAGE_BUFFER, 8, 1, buffersAddress,
                    MemoryUtil.memAddress(offsets), MemoryUtil.memAddress(sizes));
            assertEquals(buffer, GLSMBuffers.getIndexedBufferBinding(GL_SHADER_STORAGE_BUFFER, 8),
                    "the range form's element lands at its first index");
        } finally {
            MemoryUtil.memFree(buffers);
            MemoryUtil.memFree(offsets);
            MemoryUtil.memFree(sizes);
            DirectGlCaptureEntry.bindBufferBaseRoute(GL_SHADER_STORAGE_BUFFER, 6, 0);
            DirectGlCaptureEntry.bindBufferBaseRoute(GL_SHADER_STORAGE_BUFFER, 8, 0);
        }
    }

    // ------------------------------------------------------- entry driving

    /** The graphics-draw tests need the shader compiler, the executor tests' availability gate. */
    private void assumeShaderCompiler() {
        // The executor's constructor is package-private to the backend tests, so
        // the probe runs on the production singleton with a throwaway sink; the
        // test's own sink is restored before the probe's verdict is read.
        DirectGlExecutor probe = DirectGlExecutor.EXECUTOR;
        probe.setSink(new RecordingSink());
        try {
            int program = probe.createProgram();
            int vs = probe.createShader(0x8B31);
            probe.shaderSource(vs, """
                    #version 120
                    attribute vec2 position;
                    void main() { gl_Position = vec4(position, 0.0, 1.0); }
                    """);
            probe.attachShader(program, vs);
            int fs = probe.createShader(0x8B30);
            probe.shaderSource(fs, """
                    #version 120
                    uniform sampler2D tex;
                    void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                    """);
            probe.attachShader(program, fs);
            probe.linkProgram(program);
            Assumptions.assumeTrue(probe.getProgrami(program, GL_LINK_STATUS) == 1,
                    "shader compiler unavailable or translator refused in this JVM");
        } finally {
            probe.setSink(this.sink);
        }
    }

    private static void installEntry() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        DirectGlCaptureEntry stub = ctor.newInstance();
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, stub);
    }

    private static void uninstallEntry() throws Exception {
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        installed.set(null, null);
    }

    private static void call(String name, long... callArgs) throws Exception {
        var dispatch = DirectGlCaptureEntry.class.getDeclaredMethod("dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(DirectGlCaptureEntry.installed(),
                DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }

    /**
     * A recording sink of this test's own: the backend tests' FakeSink is
     * package-private to its own package, so the capture-side contract carries
     * its own recording of the same surface (the per-test sink is the codebase's
     * own convention - the backend package keeps two more). Only the recordings
     * these tests read are kept; the ops hand out live handles and store buffer
     * bytes exactly as the backend fake does, so the executor under test runs
     * against the same sink behaviour.
     */
    static final class RecordingSink implements DirectGlVulkanSink {
        long nextTexture = 100;
        long nextBuffer = 200;
        long nextFramebuffer = 300;
        long nextProgram = 400;
        final Map<Long, ByteBuffer> bufferBytes = new HashMap<>();
        final Map<Long, int[]> textureSizes = new HashMap<>();
        final List<Draw> draws = new ArrayList<>();
        final List<BlockBufferDesc[]> blockBufferPushes = new ArrayList<>();
        int computeDispatches;
        final List<Integer> barrierCalls = new ArrayList<>();

        record Draw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices,
                    DrawCommand command) {
        }

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices,
                               DrawCommand draw) {
            this.draws.add(new Draw(state, vertices, indices, draw));
        }

        @Override
        public void dispatchCompute(ComputeProgramHandle program, int x, int y, int z) {
            this.computeDispatches++;
        }

        @Override
        public void memoryBarrier(int barrierBits) {
            this.barrierCalls.add(barrierBits);
        }

        @Override
        public TextureOps textureOps() {
            return new TextureOps() {
                @Override
                public long createTexture2D(int width, int height, int format, int mipLevels) {
                    long id = nextTexture++;
                    textureSizes.put(id, new int[] {width, height});
                    return id;
                }

                @Override
                public void writeTexture(long textureId, int level, int x, int y, int width, int height,
                                         MemorySegment pixels) {
                }

                @Override
                public void destroyTexture(long textureId) {
                    textureSizes.remove(textureId);
                }
            };
        }

        @Override
        public BufferOps bufferOps() {
            return new BufferOps() {
                @Override
                public long createBuffer(long sizeBytes, int usageFlags) {
                    long id = nextBuffer++;
                    bufferBytes.put(id, ByteBuffer.allocateDirect((int) sizeBytes)
                            .order(ByteOrder.nativeOrder()));
                    return id;
                }

                @Override
                public void writeBuffer(long bufferId, long offsetBytes, MemorySegment data) {
                    ByteBuffer target = bufferBytes.get(bufferId);
                    if (target != null && data != null) {
                        MemorySegment.copy(data, 0L,
                                MemorySegment.ofBuffer(target), offsetBytes, data.byteSize());
                    }
                }

                @Override
                public void destroyBuffer(long bufferId) {
                    bufferBytes.remove(bufferId);
                }
            };
        }

        @Override
        public FramebufferOps framebufferOps() {
            return new FramebufferOps() {
                @Override
                public long createFramebuffer(long[] colorTextureIds, long depthTextureId,
                                              int width, int height) {
                    return nextFramebuffer++;
                }

                @Override
                public void destroyFramebuffer(long framebufferId) {
                }

                @Override
                public void clearFramebuffer(long framebufferId, ClearSpec spec) {
                }

                @Override
                public void blitFramebuffer(long source, long destination, BlitRegion region) {
                }
            };
        }

        @Override
        public ShaderOps shaderOps() {
            return new ShaderOps() {
                @Override
                public long createProgram(SpirvModuleBundle bundle) {
                    return nextProgram++;
                }

                @Override
                public ComputeProgramHandle createComputeProgram(SpirvModuleBundle bundle) {
                    return new ComputeProgramHandle(nextProgram++);
                }

                @Override
                public void uploadUniforms(long programHandle, MemorySegment values) {
                }

                @Override
                public void destroyProgram(long programHandle) {
                }

                @Override
                public void registerProgramAttribs(long programHandle, AttribDesc[] attribs) {
                }

                @Override
                public void registerProgramBlocks(long programHandle, BlockDesc[] blocks) {
                }

                @Override
                public void setProgramBlockBuffers(long programHandle, BlockBufferDesc[] buffers) {
                    blockBufferPushes.add(buffers);
                }
            };
        }

        @Override
        public void setExtendedFixedState(ExtendedFixedState state) {
        }
    }
}
