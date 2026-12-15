package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.management.ThreadMXBean;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockBufferDesc;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.BlockBinding;

/**
 * The program record's uniform-block binding ledger is primitive-keyed:
 * {@code DirectGlBlockBuffers.resolve} runs once per draw/dispatch and reads the
 * ledger once per uniform block, and block indices and binding points quickly pass
 * the {@code Integer} cache, so the boxed map this replaced allocated a key and a
 * value object per lookup. Semantics must stay identical: a ledger entry wins over
 * the declared point, an absent entry falls back to the declared point or 0, and a
 * ledger entry for binding point 0 is a real assignment, not an absence.
 */
class DirectGlUniformBlockBindingPrimitiveMapTest {

    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_STATIC_DRAW = 0x88E4;

    private static ByteBuffer bytes(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }

    @Test
    void ledgerSemanticsSurvivePastTheIntegerCache() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        FakeSink sink = new FakeSink();
        runtime.setSink(sink);
        DirectGlResourceStore store = runtime.resourceStore;

        int ubo = store.genBuffers();
        store.bindBufferBase(GL_UNIFORM_BUFFER, 900, ubo);
        store.bufferData(GL_UNIFORM_BUFFER, bytes(64), GL_STATIC_DRAW);
        int zeroUbo = store.genBuffers();
        store.bindBufferBase(GL_UNIFORM_BUFFER, 0, zeroUbo);
        store.bufferData(GL_UNIFORM_BUFFER, bytes(16), GL_STATIC_DRAW);

        // 200 uniform blocks: the ledger entries that matter sit at uniform indices
        // and binding points far past the Integer cache (127).
        List<BlockBinding> blocks = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            blocks.add(new BlockBinding("b" + i, "uniform", 0, i, -1));
        }
        DirectGlRecords.Program program = new DirectGlRecords.Program();
        program.compiled = new DirectGlShaderCompiler.CompiledProgram(null, List.of(), List.of(), 0,
                List.of(), 0, blocks, null);
        program.uniformBlockBindingPoints.put(199, 900);
        program.uniformBlockBindingPoints.put(150, 0);

        assertTrue(program.uniformBlockBindingPoints.containsKey(199));
        assertTrue(program.uniformBlockBindingPoints.containsKey(150),
                "binding point 0 is a real ledger entry, not an absence");
        assertFalse(program.uniformBlockBindingPoints.containsKey(42));

        BlockBufferDesc[] resolved = DirectGlBlockBuffers.resolve(program, store);
        assertEquals(200, resolved.length);
        assertTrue(resolved[199].bufferHandle() != 0,
                "the block at index 199 resolved through its ledger point 900");
        assertEquals(64, sink.bufferBytes.get(resolved[199].bufferHandle()).capacity());
        assertTrue(resolved[150].bufferHandle() != 0,
                "the block whose ledger point is 0 resolved at point 0");
        assertEquals(16, sink.bufferBytes.get(resolved[150].bufferHandle()).capacity());
        assertEquals(resolved[150].bufferHandle(), resolved[42].bufferHandle(),
                "no ledger entry and no declared point falls back to point 0");
    }

    @Test
    void ledgerLookupStaysInsideTheAllocationBound() {
        DirectGlRecords.Program program = new DirectGlRecords.Program();
        for (int i = 0; i < 256; i++) {
            program.uniformBlockBindingPoints.put(i, 1000 + i);
        }
        ThreadMXBean bean = (ThreadMXBean) ManagementFactory.getThreadMXBean();
        long threadId = Thread.currentThread().threadId();
        // Warm the lookup path so one-time class loading stays out of the measure.
        long sinkSum = 0;
        for (int i = 0; i < 4096; i++) {
            if (program.uniformBlockBindingPoints.containsKey(i & 255)) {
                sinkSum += program.uniformBlockBindingPoints.get(i & 255);
            }
        }
        long before = bean.getThreadAllocatedBytes(threadId);
        for (int i = 0; i < 65_536; i++) {
            if (program.uniformBlockBindingPoints.containsKey(i & 255)) {
                sinkSum += program.uniformBlockBindingPoints.get(i & 255);
            }
        }
        long allocated = bean.getThreadAllocatedBytes(threadId) - before;
        assertTrue(sinkSum > 0);
        assertTrue(allocated < 65_536,
                "65,536 primitive ledger lookups allocated " + allocated + " bytes");
    }
}
