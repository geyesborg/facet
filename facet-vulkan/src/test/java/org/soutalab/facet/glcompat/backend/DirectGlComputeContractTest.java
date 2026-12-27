package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockDesc;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;

/**
 * The compute contract of the direct-GL converter (bundle I, R4-14 + the fp2 rerun-9
 * stop B): a guest compute program links through the converter compiler's compute seat -
 * not the graphics seat - carrying its blocks in the same table shape a graphics program
 * carries, and a dispatch reaches the sink with the program's block buffers resolved
 * against the bindings as they stand. A guest memory barrier reaches the sink instead of
 * dying in the state tracker. The link half needs the shader compiler in the test JVM and
 * skips without it, like the block supply tests.
 */
final class DirectGlComputeContractTest {

    private static final int GL_COMPUTE_SHADER = 0x91B9;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_DYNAMIC_DRAW = 0x88E8;
    private static final int GL_SHADER_STORAGE_BARRIER_BIT = 0x00002000;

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

    private static DirectGlExecutor executorWith(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    @Test
    void aComputeProgramLinksThroughTheComputeSeatAndDispatchesWithItsBlocksResolved() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int program = executor.createProgram();
        int cs = executor.createShader(GL_COMPUTE_SHADER);
        executor.shaderSource(cs, COMPUTE_SOURCE);
        executor.attachShader(program, cs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");

        // The compute seat, not the graphics seat, and the bundle is the compute form.
        assertEquals(0, sink.graphicsProgramsCreated);
        assertEquals(1, sink.computeProgramsCreated);
        assertEquals(1, sink.computeBundles.size());
        assertTrue(sink.computeBundles.get(0).hasCompute());

        // The SSBO reached the sink's block table as a storage block; its spelled GL
        // binding point (3) is a supply question, so the table's seat is the lowering's.
        BlockDesc[] blocks = sink.programBlocks.values().iterator().next();
        assertEquals(1, blocks.length);
        assertEquals("Values", blocks[0].name());
        assertTrue(blocks[0].storage());

        // Supply: a guest buffer bound at the spelled point, then dispatch.
        int ssbo = executor.genBuffers();
        executor.bindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo);
        executor.bufferData(GL_SHADER_STORAGE_BUFFER,
                java.nio.ByteBuffer.allocateDirect(64).order(java.nio.ByteOrder.nativeOrder()),
                GL_DYNAMIC_DRAW);
        executor.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, ssbo);
        executor.useProgram(program);
        executor.dispatchCompute(2, 1, 1);
        assertEquals(1, sink.computeDispatches);
        // The dispatch resolved the block buffers against the live bindings, the way a
        // draw does: one push, naming the sink buffer the guest buffer materialised as.
        assertEquals(1, sink.blockBufferPushes.size());
        assertEquals(1, sink.blockBufferPushes.get(0).length);
        assertTrue(sink.blockBufferPushes.get(0)[0].bufferHandle() != 0,
                "the storage block resolved to the bound guest buffer");
    }

    @Test
    void aComputeProgramRecreatesThroughTheComputeSeatAfterASinkSwap() {
        DirectGlExecutorTest.FakeSink sinkA = new DirectGlExecutorTest.FakeSink();
        sinkA.rejectComputeInGraphicsSeat = true;
        DirectGlExecutor executor = executorWith(sinkA);
        int program = executor.createProgram();
        int cs = executor.createShader(GL_COMPUTE_SHADER);
        executor.shaderSource(cs, COMPUTE_SOURCE);
        executor.attachShader(program, cs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        assertEquals(1, sinkA.computeProgramsCreated);
        assertEquals(0, sinkA.graphicsProgramsCreated);

        // Swap sinks: the runtime forgets every program's outgoing handle, so the next
        // dispatch has to re-create the sink program from the retained compute bundle.
        DirectGlExecutorTest.FakeSink sinkB = new DirectGlExecutorTest.FakeSink();
        sinkB.rejectComputeInGraphicsSeat = true;
        executor.setSink(sinkB);

        int ssbo = executor.genBuffers();
        executor.bindBuffer(GL_SHADER_STORAGE_BUFFER, ssbo);
        executor.bufferData(GL_SHADER_STORAGE_BUFFER,
                java.nio.ByteBuffer.allocateDirect(64).order(java.nio.ByteOrder.nativeOrder()),
                GL_DYNAMIC_DRAW);
        executor.bindBufferBase(GL_SHADER_STORAGE_BUFFER, 3, ssbo);
        executor.useProgram(program);
        executor.dispatchCompute(2, 1, 1);

        // Recreated on the compute seat, not the graphics seat that refuses compute bundles.
        assertEquals(1, sinkB.computeProgramsCreated);
        assertEquals(0, sinkB.graphicsProgramsCreated);
        assertEquals(1, sinkB.computeDispatches);
    }

    @Test
    void aMemoryBarrierReachesTheSink() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.memoryBarrier(GL_SHADER_STORAGE_BARRIER_BIT);
        assertEquals(java.util.List.of(GL_SHADER_STORAGE_BARRIER_BIT), sink.barrierCalls);
    }
}
