package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.glcompat.DirectGlDrawState;
import org.soutalab.facet.core.glcompat.PrimitiveTopology;
import org.soutalab.facet.core.state.RenderStateKey;

import java.io.IOException;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bundle H (rendering hunt 2, R4-15 / R4-16 / R4-25): the DirectGL program, descriptor pool,
 * and retire-queue lifetime contracts.
 * <p>
 * R4-15: {@code destroyProgram} used to destroy the shader modules and the compute pipeline
 * on the spot, while a submission recorded earlier in the frame could still name them
 * (VUID-vkDestroyPipeline-pipeline-00765), and it never touched the pipeline cache, so every
 * graphics pipeline a dead program baked leaked until sink teardown. Executed below against a
 * real {@link VulkanDirectGlSink} and {@link VulkanContext}: the record is removed from
 * {@code programs}, its uniform and program-set caches are drained, every destroy is handed
 * to {@code facet$retireCleanup} (gated by submission sequence, never run synchronously), and
 * cached graphics pipelines matching the destroyed program handle are evicted and retired.
 * <p>
 * R4-16: the sampler and program-set pools were single fixed pools of 512 sets; a many-draw
 * mod exhausted them and every later draw was refused DESCRIPTOR_EXHAUSTED. The append-only
 * pool list fields and deferred {@code retireProgramSet} (including its post-teardown no-op)
 * are executed directly on {@link VulkanDirectGlSink}. The Vulkan-device-bound creation,
 * allocation, and teardown loops ({@code ensureSamplerPool}, {@code allocateSamplerSet},
 * {@code ensureProgramSetPool}, {@code allocateProgramSet}, {@code destroyShaderResourcesIdle})
 * invoke static {@code VK10} calls on a live {@code VkDevice}, so their wiring remains a
 * structural exception under {@code docs/test-contracts.md}.
 * <p>
 * R4-25: {@link VulkanRetireQueue#dropFor(long)} and {@link VulkanRetireQueue#flushFor(long)}
 * compact surviving entries in a single pass with FIFO order preservation and linear-time
 * scaling, executed directly against {@link VulkanRetireQueue}.
 */
class DirectGlProgramPoolLifetimeContractTest {

    // -- R4-15 (executed) -------------------------------------------------------

    @Test
    void destroyProgramRemovesRecordAndDefersModuleAndComputeDestruction() throws Exception {
        long[] submitSeq = {5L};
        long[] completedSeq = {5L};
        VulkanContext context = newContext(submitSeq, completedSeq);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(context, null, null);

        Map<Long, Object> programs = programsMap(sink);
        Object target = newProgramRec(101L, 102L, 103L, 104L);
        installUniformSet(target, 0, 501L, 64, 9001L);
        installCachedProgramSet(target, 0, 601L, 9002L);
        Object survivor = newProgramRec(201L, 202L, 0L, 0L);
        programs.put(1L, target);
        programs.put(2L, survivor);

        // Sink device is null: any synchronous vkDestroyShaderModule / vkDestroyPipeline /
        // vkFreeDescriptorSets call would fault immediately instead of reaching the assertions.
        sink.shaderOps().destroyProgram(1L);

        assertFalse(programs.containsKey(1L),
                "destroyProgram removes the destroyed program's record from the map");
        assertTrue(programs.containsKey(2L),
                "unrelated programs stay registered");

        List<String> sites = retiredCleanupSites(context);
        assertEquals(List.of("Lane 3 uniform set", "Lane 3 program set", "Lane 3 program destroy"), sites,
                "uniform sets, program sets, and shader/compute destroys are all deferred via facet$retireCleanup");
        for (long sequence : retiredCleanupSequences(context)) {
            assertEquals(5L, sequence,
                    "each deferred cleanup is stamped with the current submission sequence");
        }

        // The recording that could name the program has not completed yet (sequence 5 >= completed 5).
        assertEquals(0, context.facet$runRetiredCleanups(),
                "deferred program destroys do not run before the following submission completes");
        assertEquals(3, retiredCleanupSites(context).size(),
                "unconfirmed cleanups stay queued");

        // Destroying the same handle again or an unknown handle is a safe no-op.
        sink.shaderOps().destroyProgram(1L);
        sink.shaderOps().destroyProgram(999L);
        assertEquals(3, retiredCleanupSites(context).size(),
                "unknown or already-destroyed program handles queue no cleanups");
    }

    @Test
    void destroyProgramEvictsAndRetiresOnlyMatchingCachedPipelines() throws Exception {
        long[] submitSeq = {10L};
        long[] completedSeq = {10L};
        VulkanContext context = newContext(submitSeq, completedSeq);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(context, null, null);

        Map<Long, Object> programs = programsMap(sink);
        programs.put(7L, newProgramRec(11L, 12L, 0L, 0L));
        programs.put(8L, newProgramRec(21L, 22L, 0L, 0L));

        Map<VulkanDirectGlSink.PipelineKey, Long> cache = pipelineCacheMap(sink);
        VulkanDirectGlSink.PipelineKey prog7Tri = pipelineKey(7L, PrimitiveTopology.TRIANGLES, 1);
        VulkanDirectGlSink.PipelineKey prog7Lines = pipelineKey(7L, PrimitiveTopology.LINES, 2);
        VulkanDirectGlSink.PipelineKey prog8Tri = pipelineKey(8L, PrimitiveTopology.TRIANGLES, 1);
        cache.put(prog7Tri, 7001L);
        cache.put(prog7Lines, 7002L);
        cache.put(prog8Tri, 8001L);

        sink.shaderOps().destroyProgram(7L);

        assertFalse(cache.containsKey(prog7Tri), "first cached pipeline for destroyed program is evicted");
        assertFalse(cache.containsKey(prog7Lines), "second cached pipeline for destroyed program is evicted");
        assertEquals(8001L, cache.get(prog8Tri), "cached pipelines belonging to other programs survive");
        assertEquals(1, cache.size(), "only non-matching cache entries remain");

        List<String> sites = retiredCleanupSites(context);
        long programDestroyCount = sites.stream().filter("Lane 3 program destroy"::equals).count();
        long pipelineDestroyCount = sites.stream().filter("Lane 3 program pipeline destroy"::equals).count();
        assertEquals(1L, programDestroyCount, "one deferred cleanup is queued for the program's modules");
        assertEquals(2L, pipelineDestroyCount, "each evicted cached pipeline gets its own deferred destroy");
    }

    // -- R4-16 (executed where device-free + structural exceptions for VK10 calls)

    @Test
    void poolFieldsAreAppendOnlyListsAndRetireProgramSetDefersAndNoOpsAfterClear() throws Exception {
        long[] submitSeq = {3L};
        long[] completedSeq = {3L};
        VulkanContext context = newContext(submitSeq, completedSeq);
        VulkanDirectGlSink sink = new VulkanDirectGlSink(context, null, null);

        assertThrows(NoSuchFieldException.class, () -> VulkanDirectGlSink.class.getDeclaredField("samplerPool"),
                "the single fixed sampler pool field is gone");
        assertThrows(NoSuchFieldException.class, () -> VulkanDirectGlSink.class.getDeclaredField("programSetPool"),
                "the single fixed program-set pool field is gone");

        assertInstanceOf(List.class, getField(sink, "samplerPools"),
                "sampler pools are held in an append-only list");
        assertInstanceOf(List.class, getField(sink, "samplerPoolUsed"),
                "sampler pool usage counts are tracked per pool");
        @SuppressWarnings("unchecked")
        List<Long> programSetPools = assertInstanceOf(List.class, getField(sink, "programSetPools"),
                "program-set pools are held in an append-only list");
        @SuppressWarnings("unchecked")
        List<Integer> programSetPoolUsed = assertInstanceOf(List.class, getField(sink, "programSetPoolUsed"),
                "program-set pool usage counts are tracked per pool");

        // Simulate a pool that was alive at retirement time and then cleared by teardown before
        // the deferred cleanup ran: the cleanup must no-op without calling vkFreeDescriptorSets.
        programSetPools.add(4242L);
        programSetPoolUsed.add(1);
        Object cachedEntry = newCachedProgramSet(777L, 4242L);
        Method retireProgramSet = VulkanDirectGlSink.class.getDeclaredMethod(
                "retireProgramSet", cachedEntry.getClass());
        retireProgramSet.setAccessible(true);
        retireProgramSet.invoke(sink, cachedEntry);

        assertEquals(List.of("Lane 3 program set"), retiredCleanupSites(context),
                "retireProgramSet defers the free through facet$retireCleanup");

        // Teardown clears the pool lists; once the submission completes, the pending free is a no-op.
        programSetPools.clear();
        programSetPoolUsed.clear();
        completedSeq[0] = 4L;
        assertEquals(1, context.facet$runRetiredCleanups(),
                "deferred free runs cleanly as a no-op after teardown cleared the pool list");
        assertEquals(0, context.facet$retiredCleanupCounts()[1],
                "no native failure occurs when freeing a set whose pool was already torn down");
    }

    /**
     * Structural exception ({@code docs/test-contracts.md}): {@code ensureSamplerPool} and
     * {@code allocateSamplerSet} invoke static {@code VK10.vkCreateDescriptorPool},
     * {@code vkAllocateDescriptorSets}, and {@code vkFreeDescriptorSets} on a live {@code VkDevice},
     * so pool growth and per-pool slot return cannot run without a Vulkan device.
     */
    @Test
    void samplerPoolGrowsByAppendingAndFreesReturnToTheirOwnPool() throws IOException {
        String source = sinkSource();
        String ensure = methodSlice(source, "private void ensureSamplerPool", 1400);
        assertTrue(ensure.contains("samplerPools.add("), "growth appends a fresh pool");
        assertTrue(ensure.contains("SAMPLER_SETS"), "each pool keeps the per-pool set capacity");
        String allocate = methodSlice(source, "private long allocateSamplerSet", 2200);
        assertTrue(allocate.contains("ensureSamplerPool(stack, handle)"),
                "allocation makes sure the newest pool has a free set first");
        assertTrue(allocate.contains("samplerPools.indexOf(pool)"),
                "a set's retire free looks up the pool it was allocated from");
        assertTrue(allocate.contains("samplerPoolUsed.set(idx, samplerPoolUsed.get(idx) - 1)"),
                "the free returns the slot to that pool's count");
    }

    /**
     * Structural exception ({@code docs/test-contracts.md}): {@code ensureProgramSetPool} and
     * {@code allocateProgramSet} invoke static {@code VK10} pool/set creation calls on a live
     * {@code VkDevice}.
     */
    @Test
    void programSetPoolGrowsByAppendingAndFreesReturnToTheirOwnPool() throws IOException {
        String source = sinkSource();
        String ensure = methodSlice(source, "private void ensureProgramSetPool", 1800);
        assertTrue(ensure.contains("programSetPools.add("), "growth appends a fresh pool");
        assertTrue(ensure.contains("PROGRAM_SETS"), "each pool keeps the per-pool set capacity");
        String allocate = methodSlice(source, "private ProgramSetDraw allocateProgramSet", 4800);
        assertTrue(allocate.contains("ensureProgramSetPool(stack, handle)"),
                "allocation makes sure the newest pool has a free set first");
        String retire = methodSlice(source, "private void retireProgramSet", 800);
        assertTrue(retire.contains("programSetPools.indexOf(pool)"),
                "a set's retire free looks up the pool it was allocated from");
        assertTrue(retire.contains("programSetPoolUsed.set(idx, programSetPoolUsed.get(idx) - 1)"),
                "the free returns the slot to that pool's count");
    }

    /**
     * Structural exception ({@code docs/test-contracts.md}): {@code destroyShaderResourcesIdle}
     * invokes {@code VK10.vkDestroyDescriptorPool} directly on {@code this.device}.
     */
    @Test
    void teardownDestroysEveryAppendedPool() throws IOException {
        String body = methodSlice(sinkSource(), "private void destroyShaderResourcesIdle()", 2600);
        assertTrue(body.contains("for (long pool : this.samplerPools)"),
                "teardown destroys every sampler pool, not just one");
        assertTrue(body.contains("for (long pool : this.programSetPools)"),
                "teardown destroys every program-set pool, not just one");
        assertTrue(body.contains("this.samplerPools.clear()") && body.contains("this.programSetPools.clear()"),
                "both pool lists are cleared so pending retire frees no-op afterwards");
    }

    // -- R4-25 (executed) -------------------------------------------------------

    @Test
    void retireQueueDropForCompactsMatchingDeviceWithoutRunningOrReorderingSurvivors() {
        long deviceA = 0x5245_5449_0001L;
        long deviceB = 0x5245_5449_0002L;
        long deviceC = 0x5245_5449_0003L;
        List<String> executed = new ArrayList<>();
        try {
            VulkanRetireQueue.retire(deviceA, () -> executed.add("a1"));
            VulkanRetireQueue.retire(deviceB, () -> executed.add("b1"));
            VulkanRetireQueue.retire(deviceA, () -> executed.add("a2"));
            VulkanRetireQueue.retire(deviceC, () -> executed.add("c1"));
            VulkanRetireQueue.retire(deviceB, () -> executed.add("b2"));
            VulkanRetireQueue.retire(deviceA, () -> executed.add("a3"));

            assertEquals(3, VulkanRetireQueue.pendingFor(deviceA));
            assertEquals(2, VulkanRetireQueue.pendingFor(deviceB));
            assertEquals(1, VulkanRetireQueue.pendingFor(deviceC));

            assertEquals(3, VulkanRetireQueue.dropFor(deviceA),
                    "dropFor removes every entry belonging to deviceA");
            assertTrue(executed.isEmpty(), "dropped entries are never executed");
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceA));
            assertEquals(2, VulkanRetireQueue.pendingFor(deviceB));
            assertEquals(1, VulkanRetireQueue.pendingFor(deviceC));

            assertEquals(2, VulkanRetireQueue.flushFor(deviceB),
                    "flushFor drains only deviceB's surviving entries");
            assertEquals(List.of("b1", "b2"), executed,
                    "surviving entries keep their exact FIFO insertion order after compaction");
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceB));
            assertEquals(1, VulkanRetireQueue.pendingFor(deviceC));

            assertEquals(1, VulkanRetireQueue.flushFor(deviceC));
            assertEquals(List.of("b1", "b2", "c1"), executed);
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceC));
            assertEquals(0, VulkanRetireQueue.dropFor(deviceA),
                    "dropping an already-empty device returns 0");
        } finally {
            VulkanRetireQueue.dropFor(deviceA);
            VulkanRetireQueue.dropFor(deviceB);
            VulkanRetireQueue.dropFor(deviceC);
        }
    }

    @Test
    void retireQueueFlushForIsolatesDestroyerFailuresAndPreservesOtherDevices() {
        long deviceA = 0x5245_5449_0011L;
        long deviceB = 0x5245_5449_0012L;
        List<String> executed = new ArrayList<>();
        try {
            VulkanRetireQueue.retire(deviceA, () -> executed.add("a1"));
            VulkanRetireQueue.retire(deviceB, () -> executed.add("b1"));
            VulkanRetireQueue.retire(deviceA, () -> {
                executed.add("a2-throws");
                throw new RuntimeException("simulated cleanup error");
            });
            VulkanRetireQueue.retire(deviceB, () -> executed.add("b2"));
            VulkanRetireQueue.retire(deviceA, () -> executed.add("a3"));

            assertEquals(3, VulkanRetireQueue.flushFor(deviceA),
                    "flushFor reports every matching entry even when one destroyer throws");
            assertEquals(List.of("a1", "a2-throws", "a3"), executed,
                    "a throwing destroyer does not abort later entries in the batch");
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceA));
            assertEquals(2, VulkanRetireQueue.pendingFor(deviceB),
                    "other devices' entries survive flushFor untouched");

            assertEquals(2, VulkanRetireQueue.flushFor(deviceB));
            assertEquals(List.of("a1", "a2-throws", "a3", "b1", "b2"), executed);
        } finally {
            VulkanRetireQueue.dropFor(deviceA);
            VulkanRetireQueue.dropFor(deviceB);
        }
    }

    @Test
    void retireQueueCompactsLargeInterleavedBurstInOrder() {
        long deviceA = 0x5245_5449_0021L;
        long deviceB = 0x5245_5449_0022L;
        int perDevice = 5000;
        List<Integer> ranB = new ArrayList<>(perDevice);
        try {
            for (int i = 0; i < perDevice; i++) {
                int index = i;
                VulkanRetireQueue.retire(deviceA, () -> {
                    throw new AssertionError("dropped deviceA entry must not run");
                });
                VulkanRetireQueue.retire(deviceB, () -> ranB.add(index));
            }
            assertEquals(perDevice, VulkanRetireQueue.dropFor(deviceA),
                    "single-pass dropFor compacts all 5000 interleaved deviceA entries");
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceA));
            assertEquals(perDevice, VulkanRetireQueue.pendingFor(deviceB));

            assertEquals(perDevice, VulkanRetireQueue.flushFor(deviceB),
                    "single-pass drainMatching flushes all 5000 surviving deviceB entries");
            assertEquals(perDevice, ranB.size());
            for (int i = 0; i < perDevice; i++) {
                assertEquals(i, ranB.get(i), "FIFO order preserved at index " + i);
            }
            assertEquals(0, VulkanRetireQueue.pendingFor(deviceB));
        } finally {
            VulkanRetireQueue.dropFor(deviceA);
            VulkanRetireQueue.dropFor(deviceB);
        }
    }

    // -- test helpers -----------------------------------------------------------

    private static VulkanContext newContext(long[] submitSeq, long[] completedSeq) throws Exception {
        Constructor<VulkanContext> constructor = VulkanContext.class.getDeclaredConstructor();
        constructor.setAccessible(true);
        VulkanContext context = constructor.newInstance();
        context.facet$setSequenceSources(() -> submitSeq[0], () -> completedSeq[0]);
        return context;
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, Object> programsMap(VulkanDirectGlSink sink) throws Exception {
        return (Map<Long, Object>) getField(sink, "programs");
    }

    @SuppressWarnings("unchecked")
    private static Map<VulkanDirectGlSink.PipelineKey, Long> pipelineCacheMap(VulkanDirectGlSink sink) throws Exception {
        return (Map<VulkanDirectGlSink.PipelineKey, Long>) getField(sink, "pipelineCache");
    }

    private static Object newProgramRec(long vertexModule, long fragmentModule,
                                        long geometryModule, long computePipeline) throws Exception {
        Class<?> recClass = Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$ProgramRec");
        Constructor<?> ctor = recClass.getDeclaredConstructor();
        ctor.setAccessible(true);
        Object rec = ctor.newInstance();
        setField(rec, "vertexModule", vertexModule);
        setField(rec, "fragmentModule", fragmentModule);
        setField(rec, "geometryModule", geometryModule);
        setField(rec, "computePipeline", computePipeline);
        return rec;
    }

    private static void installUniformSet(Object programRec, int slot, long handle, int bytes, long pool)
            throws Exception {
        Class<?> uniformSetClass = Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$UniformSet");
        Constructor<?> ctor = uniformSetClass.getDeclaredConstructor(long.class, int.class, long.class);
        ctor.setAccessible(true);
        Object uniformSet = ctor.newInstance(handle, bytes, pool);
        Object[] uniformSets = (Object[]) getField(programRec, "uniformSets");
        uniformSets[slot] = uniformSet;
    }

    private static Object newCachedProgramSet(long set, long pool) throws Exception {
        Class<?> cachedClass = Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$CachedProgramSet");
        Class<?> bufferRecArrayClass = Class.forName("[Lorg.soutalab.facet.vulkan.VulkanDirectGlSink$BufferRec;");
        Method create = cachedClass.getDeclaredMethod("create",
                long.class, long.class, long.class, int.class, int.class,
                bufferRecArrayClass, long[].class, long[].class, long[].class);
        create.setAccessible(true);
        Object emptyGuests = java.lang.reflect.Array.newInstance(
                Class.forName("org.soutalab.facet.vulkan.VulkanDirectGlSink$BufferRec"), 0);
        return create.invoke(null, set, pool, 0L, 0, 0, emptyGuests, new long[0], new long[0], new long[0]);
    }

    private static void installCachedProgramSet(Object programRec, int slot, long set, long pool) throws Exception {
        VulkanDirectGlSink.ProgramSetSlotCache cache = new VulkanDirectGlSink.ProgramSetSlotCache(4);
        Object entry = newCachedProgramSet(set, pool);
        Method put = VulkanDirectGlSink.ProgramSetSlotCache.class.getDeclaredMethod("put", entry.getClass());
        put.setAccessible(true);
        put.invoke(cache, entry);
        VulkanDirectGlSink.ProgramSetSlotCache[] caches =
                (VulkanDirectGlSink.ProgramSetSlotCache[]) getField(programRec, "programSetCaches");
        caches[slot] = cache;
    }

    private static VulkanDirectGlSink.PipelineKey pipelineKey(
            long programHandle, PrimitiveTopology topology, int depthFormat) {
        DirectGlDrawState state = new DirectGlDrawState(RenderStateKey.DEFAULT, programHandle, topology, 0);
        VulkanDirectGlSink.PipelineKey key = new VulkanDirectGlSink.PipelineKey(4);
        key.set(state, 0L, 1L, List.of(), depthFormat, false, 0L);
        return key.copy();
    }

    private static List<String> retiredCleanupSites(VulkanContext context) throws Exception {
        List<?> entries = (List<?>) getField(context, "retiredCleanups");
        List<String> sites = new ArrayList<>(entries.size());
        for (Object entry : entries) {
            sites.add((String) getField(entry, "site"));
        }
        return sites;
    }

    private static List<Long> retiredCleanupSequences(VulkanContext context) throws Exception {
        List<?> entries = (List<?>) getField(context, "retiredCleanups");
        List<Long> sequences = new ArrayList<>(entries.size());
        for (Object entry : entries) {
            sequences.add((Long) getField(entry, "sequence"));
        }
        return sequences;
    }

    private static Object getField(Object target, String name) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static String sinkSource() throws IOException {
        return Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java"));
    }

    /** A slice of one method, from its signature, long enough to cover the lines this pin reads. */
    private static String methodSlice(String source, String signature, int length) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "cannot find " + signature);
        return source.substring(start, Math.min(source.length(), start + length));
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
