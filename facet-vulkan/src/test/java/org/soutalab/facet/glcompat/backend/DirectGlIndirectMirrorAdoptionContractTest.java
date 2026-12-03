package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.BufferStorageRecord;

/**
 * The indirect-source adoption contract behind R-287 (DIAG-R287-DROPCENSUS
 * 2026-12-02 §4, fix lane A): in fp2's CPU-culling configuration the guest's
 * indirect command array lives only in the capture mirror - the bytes were
 * written on the raw route, so {@code DirectGlResourceStore} holds no record
 * for the name and no shadow exists until a reader adopts one. The two
 * multidraw decoders and {@code dispatchComputeIndirect} resolved the bound
 * command buffer with a raw {@code buffers.get}, so the gate saw no shadow
 * and dropped every command (the compute seat silently), while every other
 * reader of store buffers goes through the point-of-need adoption in
 * {@code recordWithShadow} - the index reader in this same assembler is the
 * in-file precedent. Pinned here: a mirror-only command buffer is adopted at
 * the decoder and its commands execute, on all three seats; a bound name
 * with no bytes anywhere still refuses at the gate.
 */
final class DirectGlIndirectMirrorAdoptionContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_DRAW_INDIRECT_BUFFER = 0x8F3F;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_COMPUTE_SHADER = 0x91B9;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** Ids far outside every counter in play: never gen'd through the store. */
    private static final int ELEMENTS_COMMANDS = 1_700_511;
    private static final int ARRAYS_COMMANDS = 1_700_512;
    private static final int COMPUTE_COMMANDS = 1_700_513;
    private static final int EMPTY_COMMANDS = 1_700_514;

    private static DirectGlExecutor executorWith(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static int linkGraphicsProgram(DirectGlExecutor executor) {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        return program;
    }

    private static int linkComputeProgram(DirectGlExecutor executor) {
        int program = executor.createProgram();
        int cs = executor.createShader(GL_COMPUTE_SHADER);
        executor.shaderSource(cs, """
                #version 450
                layout(local_size_x = 8) in;
                uniform float scale;
                void main() { }
                """);
        executor.attachShader(program, cs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        return program;
    }

    /** One float3 attribute over {@code vertices} vertices, plus the given uint index buffer. */
    private static void bindSimpleGeometry(DirectGlExecutor executor, int vertices, int[] indices) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        ByteBuffer data = ByteBuffer.allocateDirect(vertices * 12).order(ByteOrder.nativeOrder());
        for (int v = 0; v < vertices; v++) {
            data.putFloat(v * 12, v * 10f + 1f);
            data.putFloat(v * 12 + 4, v * 10f + 2f);
            data.putFloat(v * 12 + 8, v * 10f + 3f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, data, GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        int element = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, element);
        ByteBuffer indexData = ByteBuffer.allocateDirect(indices.length * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < indices.length; i++) {
            indexData.putInt(i * 4, indices[i]);
        }
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indexData, GL_STATIC_DRAW);
    }

    /** Writes bytes exactly where the raw-LWJGL route writes them: the capture mirror. */
    private static void mirrorUpload(int name, ByteBuffer bytes) {
        BufferStorageRecord.current().bufferDataFor(name, bytes.remaining(), MemoryUtil.memAddress(bytes));
    }

    /** Binds a foreign command buffer whose bytes exist only in the capture mirror. */
    private static void bindMirrorOnlyCommands(DirectGlExecutor executor, int name, ByteBuffer commands) {
        executor.bindBuffer(GL_DRAW_INDIRECT_BUFFER, name);
        mirrorUpload(name, commands);
    }

    @Test
    void mirrorOnlyElementsCommandsAreAdoptedAndDrawn() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkGraphicsProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2, 3, 4, 5});

        ByteBuffer commands = ByteBuffer.allocateDirect(2 * 20).order(ByteOrder.nativeOrder());
        // Two live elements commands (count, instanceCount, firstIndex, baseVertex, baseInstance).
        commands.putInt(0, 3);
        commands.putInt(4, 1);
        commands.putInt(8, 0);
        commands.putInt(20, 3);
        commands.putInt(24, 1);
        commands.putInt(28, 3);
        bindMirrorOnlyCommands(executor, ELEMENTS_COMMANDS, commands);

        executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 2, 20);

        assertEquals(0, executor.droppedDraws(),
                "a mirror-only command buffer is adopted at the gate, not dropped");
        assertEquals(2, sink.draws.size(), "both commands in the adopted array submit");
    }

    @Test
    void mirrorOnlyArraysCommandsAreAdoptedAndDrawn() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkGraphicsProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2, 3, 4, 5});

        ByteBuffer commands = ByteBuffer.allocateDirect(16).order(ByteOrder.nativeOrder());
        // One live arrays command (count, instanceCount, first, firstInstance).
        commands.putInt(0, 3);
        commands.putInt(4, 1);
        commands.putInt(8, 0);
        commands.putInt(12, 0);
        bindMirrorOnlyCommands(executor, ARRAYS_COMMANDS, commands);

        executor.multiDrawArraysIndirect(GL_TRIANGLES, 0L, 1, 16);

        assertEquals(0, executor.droppedDraws(),
                "a mirror-only command buffer is adopted at the gate, not dropped");
        assertEquals(1, sink.draws.size(), "the command in the adopted array submits");
    }

    @Test
    void mirrorOnlyComputeIndirectDispatches() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkComputeProgram(executor));

        ByteBuffer commands = ByteBuffer.allocateDirect(12).order(ByteOrder.nativeOrder());
        commands.putInt(0, 2);
        commands.putInt(4, 3);
        commands.putInt(8, 4);
        bindMirrorOnlyCommands(executor, COMPUTE_COMMANDS, commands);

        executor.dispatchComputeIndirect(0L);

        assertEquals(1, sink.computeDispatches,
                "the dispatch encoded in the adopted command buffer reaches the sink");
    }

    @Test
    void aCommandBufferWithNoBytesAnywhereStillDrops() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkGraphicsProgram(executor));
        bindSimpleGeometry(executor, 8, new int[] {0, 1, 2, 3, 4, 5});

        // Bound, but no bytes in the store and none in the mirror either:
        // adoption has nothing to adopt, so the gate keeps its refusal.
        executor.bindBuffer(GL_DRAW_INDIRECT_BUFFER, EMPTY_COMMANDS);

        executor.multiDrawElementsIndirect(GL_TRIANGLES, GL_UNSIGNED_INT, 0L, 1, 20);

        assertEquals(1, executor.droppedDraws(),
                "a command buffer with no bytes anywhere still drops at the gate");
        assertEquals(0, sink.draws.size());
    }
}
