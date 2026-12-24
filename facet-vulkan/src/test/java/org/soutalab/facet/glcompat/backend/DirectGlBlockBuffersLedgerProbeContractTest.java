package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink.BlockBufferDesc;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.shader.ModGlslTranslator.BlockBinding;

/**
 * Perf seat 59 under #1822: {@code DirectGlBlockBuffers.resolve} runs per
 * draw/dispatch and probed the uniform-block binding ledger twice per uniform
 * block ({@code containsKey} then {@code get}) only to tell an absent entry
 * from a stored binding point 0. The ledger now answers -1 for absence (its
 * default return), so one {@code get} per block is the whole question:
 * {@code guestBindingPoint} already treats every negative ledger value --
 * absent, or a stored negative binding a guest assigned -- as no entry
 * (declared point, else 0), while a stored 0 stays a real assignment that
 * beats the declared point. Every outcome below is the pre-change outcome.
 */
class DirectGlBlockBuffersLedgerProbeContractTest {

    private static final int GL_UNIFORM_BUFFER = 0x8A11;
    private static final int GL_SHADER_STORAGE_BUFFER = 0x90D2;
    private static final int GL_STATIC_DRAW = 0x88E4;

    private static ByteBuffer bytes(int size) {
        return ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder());
    }

    private static void bindSized(DirectGlResourceStore store, int target, int point, int size) {
        int buffer = store.genBuffers();
        store.bindBufferBase(target, point, buffer);
        store.bufferData(target, bytes(size), GL_STATIC_DRAW);
    }

    private static int capacity(FakeSink sink, BlockBufferDesc[] resolved, int i) {
        assertTrue(resolved[i].bufferHandle() != 0, "block " + i + " resolved to a buffer");
        return sink.bufferBytes.get(resolved[i].bufferHandle()).capacity();
    }

    @Test
    void oneLedgerProbeAnswersAbsentZeroDeclaredAndNegativeAlike() {
        DirectGlRuntime runtime = new DirectGlRuntime();
        FakeSink sink = new FakeSink();
        runtime.setSink(sink);
        DirectGlResourceStore store = runtime.resourceStore;

        // Distinct sizes name the point each block resolved through.
        bindSized(store, GL_UNIFORM_BUFFER, 0, 16);
        bindSized(store, GL_UNIFORM_BUFFER, 7, 32);
        bindSized(store, GL_UNIFORM_BUFFER, 900, 64);
        bindSized(store, GL_SHADER_STORAGE_BUFFER, 4, 96);

        // Uniform indices count uniform blocks only; the storage block between
        // them must not consume one.
        List<BlockBinding> blocks = List.of(
                new BlockBinding("absentDeclared", "uniform", 0, 1, 7),
                new BlockBinding("storage", "buffer", 0, 2, 4),
                new BlockBinding("absentNoDeclared", "uniform", 0, 3, -1),
                new BlockBinding("ledgerZero", "uniform", 0, 4, 7),
                new BlockBinding("ledgerFar", "uniform", 0, 5, 7),
                new BlockBinding("ledgerMinusOne", "uniform", 0, 6, 7),
                new BlockBinding("ledgerNegative", "uniform", 0, 7, -1));
        DirectGlRecords.Program program = new DirectGlRecords.Program();
        program.compiled = new DirectGlShaderCompiler.CompiledProgram(null, List.of(), List.of(), 0,
                List.of(), 0, blocks, null);
        program.uniformBlockBindingPoints.put(2, 0);
        program.uniformBlockBindingPoints.put(3, 900);
        program.uniformBlockBindingPoints.put(4, -1);
        program.uniformBlockBindingPoints.put(5, -5);

        // The sentinel itself: absence answers -1, a stored 0 answers 0.
        assertEquals(-1, program.uniformBlockBindingPoints.get(999),
                "an absent uniform index answers the -1 default, not point 0");
        assertEquals(0, program.uniformBlockBindingPoints.get(2),
                "a stored binding point 0 is a real assignment");
        assertEquals(-5, program.uniformBlockBindingPoints.get(5),
                "a stored negative binding is kept verbatim in the ledger");

        BlockBufferDesc[] resolved = DirectGlBlockBuffers.resolve(program, store);
        assertEquals(7, resolved.length);
        assertEquals(32, capacity(sink, resolved, 0),
                "no ledger entry falls back to the declared point 7");
        assertEquals(96, capacity(sink, resolved, 1),
                "the storage block still reads its declared SSBO point");
        assertEquals(16, capacity(sink, resolved, 2),
                "no ledger entry and no declared point falls back to point 0");
        assertEquals(16, capacity(sink, resolved, 3),
                "a ledger point of 0 beats the declared point 7");
        assertEquals(64, capacity(sink, resolved, 4),
                "a ledger point of 900 beats the declared point 7");
        assertEquals(32, capacity(sink, resolved, 5),
                "a stored -1 binding takes the same declared-point fallback as absence");
        assertEquals(16, capacity(sink, resolved, 6),
                "a stored negative binding with no declared point falls back to point 0");

        // Reassignment and removal read through the same single probe.
        program.uniformBlockBindingPoints.put(3, 0);
        resolved = DirectGlBlockBuffers.resolve(program, store);
        assertEquals(16, capacity(sink, resolved, 4),
                "reassigning the ledger point to 0 moves the block to point 0");
        program.uniformBlockBindingPoints.remove(3);
        assertEquals(-1, program.uniformBlockBindingPoints.get(3),
                "a removed entry answers the -1 default again");
        resolved = DirectGlBlockBuffers.resolve(program, store);
        assertEquals(32, capacity(sink, resolved, 4),
                "after removal the declared point 7 answers again");
    }
}
