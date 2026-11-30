package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockBufferDesc;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockDesc;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.BlockBinding;

/**
 * The guest-block supply contract, store side: linking a program registers its block
 * table with the sink (Fix D's table, carried verbatim), and every draw resolves the
 * blocks against the indexed bindings as they stand for that draw - the ledger point
 * glUniformBlockBinding assigned, else the GL binding point the source declared (a
 * piece of GL state the table carries separately from the descriptor seat), else 0 -
 * and pushes the resolved sink buffers beside the sampler push. Colored Lux's light
 * buffers are the measured shape: named std140 blocks with no declared binding,
 * rebound per frame.
 */
class DirectGlBlockSupplyTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    private static final String BLOCK_VERTEX = """
            #version 120
            attribute vec2 position;
            void main() { gl_Position = vec4(position, 0.0, 1.0); }
            """;

    private static final String TWO_BLOCK_FRAGMENT = """
            #version 120
            layout(std140) uniform lightBuffer0 { vec4 lights0[2]; };
            layout(std140) uniform lightBuffer1 { vec4 lights1[2]; };
            void main() { gl_FragColor = lights0[0] + lights1[0]; }
            """;

    private static final String NO_BLOCK_FRAGMENT = """
            #version 120
            void main() { gl_FragColor = vec4(1.0); }
            """;

    private static final String SPELLED_ZERO_FRAGMENT = """
            #version 120
            layout(std140, binding = 0) uniform State { vec4 tint; };
            void main() { gl_FragColor = tint; }
            """;

    private static ByteBuffer bytes(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }

    private static ByteBuffer vertices() {
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 2 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {-1f, -1f, 1f, -1f, 0f, 1f});
        return vertices;
    }

    private static int link(DirectGlExecutor executor, String fragmentSource) {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, BLOCK_VERTEX);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, fragmentSource);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        return program;
    }

    /** The draw vehicle: one canonical VBO triangle under the given program. */
    private static void drawOnce(DirectGlExecutor executor, int program) {
        int vbo = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, vbo);
        executor.bufferData(GL_ARRAY_BUFFER, vertices(), GL_STATIC_DRAW);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        executor.useProgram(program);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
    }

    private static BlockDesc[] onlyRegistration(FakeSink sink) {
        assertEquals(1, sink.programBlocks.size(), "exactly one program was registered");
        return sink.programBlocks.values().iterator().next();
    }

    @Test
    void linkingRegistersTheBlockTableWithTheSink() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        link(executor, TWO_BLOCK_FRAGMENT);
        BlockDesc[] blocks = onlyRegistration(sink);
        assertEquals(2, blocks.length);
        assertEquals("lightBuffer0", blocks[0].name());
        assertEquals("lightBuffer1", blocks[1].name());
        assertEquals(0, blocks[0].set());
        assertEquals(1, blocks[0].binding(),
                "the packed block owns binding 0; the first guest block takes the next free seat");
        assertEquals(2, blocks[1].binding());
        assertTrue(!blocks[0].storage() && !blocks[1].storage(), "std140 blocks are uniform storage");
    }

    /**
     * fp2's seat in miniature: a block spelling {@code binding = 0} used to die at link
     * (the spelled point read as a claim on the packed block's descriptor seat). It now
     * links, registers at the first free descriptor seat, and its draw resolves the
     * buffer bound at GL point 0 - the declared point - not at the seat.
     */
    @Test
    void aBlockSpellingBindingZeroLinksAndResolvesAtPointZero() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, SPELLED_ZERO_FRAGMENT);
        BlockDesc[] blocks = onlyRegistration(sink);
        assertEquals(1, blocks.length);
        assertEquals("State", blocks[0].name());
        assertEquals(1, blocks[0].binding(),
                "the descriptor seat is the translator's assignment; the packed block keeps binding 0");

        int ubo = executor.genBuffers();
        executor.bindBufferBase(GL_UNIFORM_BUFFER, 0, ubo);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(64), GL_STATIC_DRAW);
        drawOnce(executor, program);
        assertEquals(1, sink.blockBufferPushes.size());
        BlockBufferDesc[] push = sink.blockBufferPushes.get(0);
        assertEquals(1, push.length);
        assertTrue(push[0].bufferHandle() != 0, "the block's buffer resolved");
        assertEquals(64, sink.bufferBytes.get(push[0].bufferHandle()).capacity(),
                "the buffer bound at the declared GL point 0 feeds the block");
    }

    @Test
    void aProgramWithoutBlocksRegistersAnEmptyTableAndPushesNothing() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, NO_BLOCK_FRAGMENT);
        assertEquals(0, onlyRegistration(sink).length);
        drawOnce(executor, program);
        assertEquals(1, sink.draws.size(), "the draw still reaches the sink");
        assertTrue(sink.blockBufferPushes.isEmpty(),
                "an empty table keeps the block-free identity: no per-draw block push at all");
    }

    @Test
    void aDrawPushesTheResolvedBuffersWithTheirRanges() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, TWO_BLOCK_FRAGMENT);

        // Neither block declares a binding, so block 0 listens at GL's default point 0
        // until the guest assigns one; block 1 is assigned point 2 through the ledger,
        // the call a real guest (Lux's HammerLib among them) makes every frame.
        int uboA = executor.genBuffers();
        executor.bindBufferBase(GL_UNIFORM_BUFFER, 0, uboA);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(64), GL_STATIC_DRAW);
        int uboB = executor.genBuffers();
        executor.bindBufferRange(GL_UNIFORM_BUFFER, 2, uboB, 16, 32);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(128), GL_STATIC_DRAW);
        executor.uniformBlockBinding(program,
                executor.getUniformBlockIndex(program, "lightBuffer1"), 2);

        drawOnce(executor, program);
        assertEquals(1, sink.draws.size());
        assertEquals(1, sink.blockBufferPushes.size(), "one push for the one draw");
        BlockBufferDesc[] push = sink.blockBufferPushes.get(0);
        assertEquals(2, push.length);
        assertEquals(0, push[0].blockIndex());
        assertTrue(push[0].bufferHandle() != 0, "block 0's buffer resolved");
        assertEquals(64, sink.bufferBytes.get(push[0].bufferHandle()).capacity(),
                "block 0 reads the buffer bound at its default point 0");
        assertEquals(0, push[0].offsetBytes());
        assertEquals(-1, push[0].sizeBytes(), "a base binding is the whole buffer");
        assertEquals(1, push[1].blockIndex());
        assertEquals(128, sink.bufferBytes.get(push[1].bufferHandle()).capacity(),
                "block 1 reads the buffer bound at its ledger-assigned point 2");
        assertEquals(16, push[1].offsetBytes(), "the range binding's offset is carried, not dropped");
        assertEquals(32, push[1].sizeBytes(), "the range binding's size is carried, not dropped");
    }

    @Test
    void theLedgerPointWinsAndARebindAppliesToTheNextDraw() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, TWO_BLOCK_FRAGMENT);

        int atDefaultPoint = executor.genBuffers();
        executor.bindBufferBase(GL_UNIFORM_BUFFER, 0, atDefaultPoint);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(64), GL_STATIC_DRAW);
        int atLedgerPoint = executor.genBuffers();
        executor.bindBufferBase(GL_UNIFORM_BUFFER, 7, atLedgerPoint);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(256), GL_STATIC_DRAW);
        executor.uniformBlockBinding(program,
                executor.getUniformBlockIndex(program, "lightBuffer0"), 7);

        drawOnce(executor, program);
        BlockBufferDesc[] first = sink.blockBufferPushes.get(sink.blockBufferPushes.size() - 1);
        assertEquals(256, sink.bufferBytes.get(first[0].bufferHandle()).capacity(),
                "glUniformBlockBinding's point outranks the block's default point");

        int rebound = executor.genBuffers();
        executor.bindBufferBase(GL_UNIFORM_BUFFER, 7, rebound);
        executor.bufferData(GL_UNIFORM_BUFFER, bytes(512), GL_STATIC_DRAW);
        drawOnce(executor, program);
        BlockBufferDesc[] second = sink.blockBufferPushes.get(sink.blockBufferPushes.size() - 1);
        assertEquals(512, sink.bufferBytes.get(second[0].bufferHandle()).capacity(),
                "resolution is per draw: the rebind is what the next draw's push names");
    }

    @Test
    void anUnboundBlockPushesHandleZeroAndTheDrawStillLands() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = link(executor, TWO_BLOCK_FRAGMENT);
        drawOnce(executor, program);
        assertEquals(1, sink.draws.size(), "an unbound block never drops the draw");
        BlockBufferDesc[] push = sink.blockBufferPushes.get(0);
        assertEquals(0, push[0].bufferHandle(), "nothing bound at the point: handle 0, the sink's stand-in seat");
        assertEquals(0, push[1].bufferHandle());
    }

    @Test
    void bindingPointPrecedenceIsLedgerThenDeclaredThenZero() {
        // The descriptor seats (1 and 2) are the translator's private allocation and
        // play no part here: supply speaks only of GL binding points.
        BlockBinding declared = new BlockBinding("b", "uniform", 0, 1, 3);
        BlockBinding undeclared = new BlockBinding("b", "uniform", 0, 2, -1);
        assertEquals(7, DirectGlBlockBuffers.guestBindingPoint(declared, 7));
        assertEquals(3, DirectGlBlockBuffers.guestBindingPoint(declared, null),
                "the declared GL point 3, not the descriptor seat 1 the translator assigned");
        assertEquals(0, DirectGlBlockBuffers.guestBindingPoint(undeclared, null),
                "an undeclared block with no ledger entry listens at point 0");
    }

    @Test
    void resolveReadsStorageBlocksFromTheStorageTarget() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        FakeSink sink = new FakeSink();
        runtime.setSink(sink);
        DirectGlResourceStore store = runtime.resourceStore;

        int ssbo = store.genBuffers();
        store.bindBufferRange(GL_SHADER_STORAGE_BUFFER, 4, ssbo, 8, 48);
        store.bufferData(GL_SHADER_STORAGE_BUFFER, bytes(96), GL_STATIC_DRAW);
        int ubo = store.genBuffers();
        store.bindBufferBase(GL_UNIFORM_BUFFER, 9, ubo);
        store.bufferData(GL_UNIFORM_BUFFER, bytes(32), GL_STATIC_DRAW);

        DirectGlRecords.Program program = new DirectGlRecords.Program();
        program.compiled = new DirectGlShaderCompiler.CompiledProgram(null, List.of(), List.of(), 0,
                List.of(), 0, List.of(
                        new BlockBinding("weights", "buffer", 0, 5, 4),
                        new BlockBinding("plain", "buffer", 0, 6, -1),
                        new BlockBinding("uni", "uniform", 0, 1, -1)),
                null);
        program.uniformBlockBindingPoints.put(0, 9);

        BlockBufferDesc[] resolved = DirectGlBlockBuffers.resolve(program, store);
        assertEquals(3, resolved.length);
        assertTrue(resolved[0].bufferHandle() != 0, "the storage block resolved");
        assertEquals(96, sink.bufferBytes.get(resolved[0].bufferHandle()).capacity(),
                "a storage block reads the GL_SHADER_STORAGE_BUFFER target, not the uniform one");
        assertEquals(8, resolved[0].offsetBytes());
        assertEquals(48, resolved[0].sizeBytes());
        assertEquals(0, resolved[1].bufferHandle(),
                "a storage block with no explicit binding listens at point 0, where nothing is bound");
        assertTrue(resolved[2].bufferHandle() != 0, "the uniform block resolved through its ledger point");
        assertEquals(32, sink.bufferBytes.get(resolved[2].bufferHandle()).capacity());
        assertNotNull(resolved[2]);
    }
}
