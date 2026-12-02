package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.foreign.MemorySegment;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.ComputeProgramHandle;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.DrawCommand;
import org.soutalab.facet.core.glcompat.IndexSpan;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.FramebufferBindings;

/**
 * Contract tests for the two R-287 draw-consumption seats:
 * <ol>
 *   <li>{@code DirectGlFramebufferController.clearFramebuffer} remaps the game's
 *       main FBO ({@code boundDrawIsGameMainTarget}) onto sink target 0 so
 *       {@code glClear(GL_STENCIL_BUFFER_BIT)} clears stencil to 127 instead of
 *       dropping silently while a non-zero Minecraft main FBO is bound.</li>
 *   <li>{@code DirectGlDrawAssembler.dispatchCompute} marks bound storage buffers
 *       so CPU readers ({@code multiDrawElementsIndirect}, {@code getBufferSubData})
 *       pull GPU compute writes back into {@code buffer.shadow} before reading.</li>
 * </ol>
 */
final class DirectGlR287DrawSeatContractTest {

    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_STENCIL_BUFFER_BIT = 0x0400;
    private static final int GL_COMPUTE_SHADER = 0x91B9;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_DRAW_INDIRECT_BUFFER = 0x8F3F;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_DYNAMIC_DRAW = 0x88E8;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_TRIANGLES = 0x0004;

    private static final String CULL_COMPUTE = """
            #version 450
            layout(local_size_x = 1) in;
            struct DrawElementsIndirectCommand {
                uint count;
                uint instanceCount;
                uint firstIndex;
                uint baseVertex;
                uint baseInstance;
            };
            layout(std430, binding = 4) buffer COMMANDS {
                DrawElementsIndirectCommand commands[];
            };
            void main() {
                commands[gl_GlobalInvocationID.x].instanceCount = 0u;
            }
            """;

    private static final String SIMPLE_VS = """
            #version 450
            layout(location = 0) in vec3 in_pos;
            void main() {
                gl_Position = vec4(in_pos, 1.0);
            }
            """;

    private static final String SIMPLE_FS = """
            #version 450
            layout(location = 0) out vec4 out_color;
            void main() {
                out_color = vec4(1.0);
            }
            """;

    /** Delegating sink backed by per-buffer byte arrays so tests can simulate GPU compute writes. */
    private static final class ReadableFakeSink implements DirectGlVulkanSink {
        final FakeSink inner = new FakeSink();
        final Map<Long, byte[]> bufferMemory = new HashMap<>();
        int readBufferCalls;

        @Override
        public void submitDraw(DirectGlDrawState state, VertexBindingSpan vertices, IndexSpan indices, DrawCommand draw) {
            inner.submitDraw(state, vertices, indices, draw);
        }

        @Override
        public void dispatchCompute(ComputeProgramHandle program, int groupsX, int groupsY, int groupsZ) {
            inner.dispatchCompute(program, groupsX, groupsY, groupsZ);
        }

        @Override
        public void memoryBarrier(int barrierBits) {
            inner.memoryBarrier(barrierBits);
        }

        @Override
        public void setExtendedFixedState(ExtendedFixedState state) {
            inner.setExtendedFixedState(state);
        }

        @Override
        public TextureOps textureOps() {
            return inner.textureOps();
        }

        @Override
        public FramebufferOps framebufferOps() {
            return inner.framebufferOps();
        }

        @Override
        public ShaderOps shaderOps() {
            return inner.shaderOps();
        }

        @Override
        public BufferOps bufferOps() {
            BufferOps delegate = inner.bufferOps();
            return new BufferOps() {
                @Override
                public long createBuffer(long sizeBytes, int usageFlags) {
                    long id = delegate.createBuffer(sizeBytes, usageFlags);
                    bufferMemory.put(id, new byte[(int) Math.max(1L, sizeBytes)]);
                    return id;
                }

                @Override
                public void writeBuffer(long bufferId, long offsetBytes, MemorySegment data) {
                    delegate.writeBuffer(bufferId, offsetBytes, data);
                    byte[] backing = bufferMemory.get(bufferId);
                    if (backing != null && data != null) {
                        int len = (int) Math.min(data.byteSize(), Math.max(0L, backing.length - offsetBytes));
                        if (len > 0) {
                            MemorySegment.copy(data, 0L, MemorySegment.ofArray(backing), offsetBytes, len);
                        }
                    }
                }

                @Override
                public boolean readBuffer(long bufferId, long offsetBytes, MemorySegment destination) {
                    readBufferCalls++;
                    byte[] backing = bufferMemory.get(bufferId);
                    if (backing == null || destination == null) {
                        return false;
                    }
                    int len = (int) Math.min(destination.byteSize(), Math.max(0L, backing.length - offsetBytes));
                    if (len <= 0) {
                        return false;
                    }
                    MemorySegment.copy(MemorySegment.ofArray(backing), offsetBytes, destination, 0L, len);
                    return true;
                }

                @Override
                public void destroyBuffer(long bufferId) {
                    delegate.destroyBuffer(bufferId);
                    bufferMemory.remove(bufferId);
                }
            };
        }
    }

    @Test
    void mainTargetStencilClearReachesSinkWhenGameMainFboIsBound() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        FramebufferBindings bindings = FramebufferBindings.current();
        bindings.reset();
        try {
            // Game-created main FBO (id 7): not in DirectGlFramebufferController.framebuffers,
            // classified as main by FramebufferBindings.
            bindings.bind(GL_FRAMEBUFFER, 7);
            bindings.noteDrawIsMain(true);
            executor.bindFramebuffer(GL_FRAMEBUFFER, 7);
            executor.stencilMask(0xFF);
            executor.clearStencil(127);
            executor.clear(GL_STENCIL_BUFFER_BIT);

            assertEquals(1, sink.clears.size(), "stencil clear on game main FBO must reach sink");
            assertEquals(0L, sink.clears.get(0).target(), "game main FBO remaps to sink target 0");
            assertEquals(DirectGlVulkanSink.STENCIL_ASPECT, sink.clears.get(0).spec().clearMask());
            assertEquals(127, sink.clears.get(0).spec().stencil());
        } finally {
            bindings.reset();
        }
    }

    @Test
    void unregisteredNonMainFboClearDoesNotClobberMainTarget() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        FramebufferBindings bindings = FramebufferBindings.current();
        bindings.reset();
        try {
            bindings.bind(GL_FRAMEBUFFER, 9);
            bindings.noteDrawIsMain(false);
            executor.bindFramebuffer(GL_FRAMEBUFFER, 9);
            executor.stencilMask(0xFF);
            executor.clearStencil(127);
            executor.clear(GL_STENCIL_BUFFER_BIT);

            assertEquals(0, sink.clears.size(), "non-main unregistered FBO must not clear sink target 0");
        } finally {
            bindings.reset();
        }
    }

    @Test
    void computeWriteToIndirectCommandBufferSyncsBeforeMultiDrawElementsIndirect() {
        ReadableFakeSink sink = new ReadableFakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);

        int computeProgram = executor.createProgram();
        int cs = executor.createShader(GL_COMPUTE_SHADER);
        executor.shaderSource(cs, CULL_COMPUTE);
        executor.attachShader(computeProgram, cs);
        executor.linkProgram(computeProgram);
        Assumptions.assumeTrue(executor.getProgrami(computeProgram, GL_LINK_STATUS) == 1,
                "shader compiler unavailable in this JVM");

        int drawProgram = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(vs, SIMPLE_VS);
        executor.shaderSource(fs, SIMPLE_FS);
        executor.attachShader(drawProgram, vs);
        executor.attachShader(drawProgram, fs);
        executor.linkProgram(drawProgram);
        Assumptions.assumeTrue(executor.getProgrami(drawProgram, GL_LINK_STATUS) == 1,
                "graphics shader compiler unavailable in this JVM");

        // Geometry: 3 vertices, 3 uint16 indices.
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int vbo = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, vbo);
        ByteBuffer verts = ByteBuffer.allocateDirect(3 * 12).order(ByteOrder.nativeOrder());
        for (int i = 0; i < 9; i++) {
            verts.putFloat(i);
        }
        verts.flip();
        executor.bufferData(GL_ARRAY_BUFFER, verts, GL_STATIC_DRAW);
        executor.enableVertexAttribArray(0);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0L);

        int ebo = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, ebo);
        ByteBuffer idx = ByteBuffer.allocateDirect(6).order(ByteOrder.nativeOrder());
        idx.putShort((short) 0).putShort((short) 1).putShort((short) 2).flip();
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, idx, GL_STATIC_DRAW);

        // Indirect command buffer: 2 commands, both initially instanceCount = 1.
        int cmdBuf = executor.genBuffers();
        executor.bindBuffer(GL_DRAW_INDIRECT_BUFFER, cmdBuf);
        ByteBuffer cmds = ByteBuffer.allocateDirect(40).order(ByteOrder.nativeOrder());
        // Command 0: count=3, instanceCount=1, firstIndex=0, baseVertex=0, baseInstance=0
        cmds.putInt(3).putInt(1).putInt(0).putInt(0).putInt(0);
        // Command 1: count=3, instanceCount=1, firstIndex=0, baseVertex=0, baseInstance=1
        cmds.putInt(3).putInt(1).putInt(0).putInt(0).putInt(1);
        cmds.flip();
        executor.bufferData(GL_DRAW_INDIRECT_BUFFER, cmds, GL_DYNAMIC_DRAW);

        // Dispatch compute bound to COMMANDS (binding 4).
        executor.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, cmdBuf);
        executor.useProgram(computeProgram);
        executor.dispatchCompute(2, 1, 1);

        // Simulate GPU compute culling command 0 (setting instanceCount=0 in sink memory).
        long cmdSinkId = sink.inner.blockBufferPushes.get(0)[0].bufferHandle();
        assertTrue(cmdSinkId != 0L);
        byte[] gpuBytes = sink.bufferMemory.get(cmdSinkId);
        ByteBuffer.wrap(gpuBytes).order(ByteOrder.nativeOrder()).putInt(4, 0);

        // Now draw via multiDrawElementsIndirect: command 0 must be culled, only command 1 submitted.
        executor.useProgram(drawProgram);
        executor.bindBuffer(GL_DRAW_INDIRECT_BUFFER, cmdBuf);
        executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_SHORT, 0L, 2, 20);

        assertEquals(1, sink.readBufferCalls, "indirect decode must sync GPU compute writes once");
        assertEquals(1, sink.inner.draws.size(), "culled command 0 must be skipped, live command 1 submitted");
        assertEquals(1, sink.inner.draws.get(0).command().firstInstance(), "surviving draw must be command 1");
    }

    @Test
    void computeWriteToStorageBufferSyncsBeforeGetBufferSubData() {
        ReadableFakeSink sink = new ReadableFakeSink();
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);

        int computeProgram = executor.createProgram();
        int cs = executor.createShader(GL_COMPUTE_SHADER);
        executor.shaderSource(cs, CULL_COMPUTE);
        executor.attachShader(computeProgram, cs);
        executor.linkProgram(computeProgram);
        Assumptions.assumeTrue(executor.getProgrami(computeProgram, GL_LINK_STATUS) == 1,
                "shader compiler unavailable in this JVM");

        int ssbo = executor.genBuffers();
        executor.bindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo);
        ByteBuffer initial = ByteBuffer.allocateDirect(20).order(ByteOrder.nativeOrder());
        initial.putInt(12).putInt(1).putInt(0).putInt(0).putInt(0).flip();
        executor.bufferData(GL_SHADER_STORAGE_BUFFER, initial, GL_DYNAMIC_DRAW);
        executor.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 4, ssbo);
        executor.useProgram(computeProgram);
        executor.dispatchCompute(1, 1, 1);

        long sinkId = sink.inner.blockBufferPushes.get(0)[0].bufferHandle();
        ByteBuffer.wrap(sink.bufferMemory.get(sinkId)).order(ByteOrder.nativeOrder()).putInt(4, 0);

        ByteBuffer readback = ByteBuffer.allocateDirect(20).order(ByteOrder.nativeOrder());
        executor.getBufferSubData(GL_SHADER_STORAGE_BUFFER, 0L, readback);
        assertEquals(12, readback.getInt(0));
        assertEquals(0, readback.getInt(4), "getBufferSubData must observe GPU compute write");
    }
}
