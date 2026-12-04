package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Bundle H (rendering hunt 2, R4-15 / R4-16 / R4-25): the DirectGL program and descriptor
 * lifetime shapes, pinned as source contracts because the paths need a device to run.
 * <p>
 * R4-15: {@code destroyProgram} used to destroy the shader modules and the compute pipeline
 * on the spot, while a submission recorded earlier in the frame could still name them
 * (VUID-vkDestroyPipeline-pipeline-00765), and it never touched the pipeline cache, so every
 * graphics pipeline a dead program baked leaked until sink teardown. The pinned shape: the
 * record is removed first, every destroy goes through {@code facet$retireCleanup} (which runs
 * it only once the submission sequence that could name it has completed), and the cache
 * entries keyed by the program's handle are evicted and retired with it.
 * <p>
 * R4-16: the sampler and program-set pools were single fixed pools of 512 sets; a many-draw
 * mod exhausted them and every later draw was refused DESCRIPTOR_EXHAUSTED. The pinned shape
 * is the uniform pools' own discipline ({@code ensureDescriptorPool}): pools are appended on
 * growth and never replaced, new sets come from the newest pool, and a set's retire free
 * returns its slot to the pool it was allocated from.
 * <p>
 * R4-25: {@code VulkanRetireQueue.dropFor} / {@code drainMatching} removed entries with
 * {@code Iterator.remove()} in a loop - O(N^2) array shifts on the longest queues. The pinned
 * shape is a single write-index compaction pass with one tail truncation.
 */
class DirectGlProgramPoolLifetimeContractTest {

    private static String sinkSource() throws IOException {
        return Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java"));
    }

    private static String retireQueueSource() throws IOException {
        return Files.readString(findRepoFile(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanRetireQueue.java"));
    }

    // -- R4-15 ------------------------------------------------------------------

    @Test
    void destroyProgramRemovesTheRecordBeforeRetiringItsDestroys() throws IOException {
        String body = methodSlice(sinkSource(), "public void destroyProgram(long programHandle)", 2400);
        int removed = body.indexOf("programs.remove(programHandle)");
        int retired = body.indexOf("facet$retireCleanup");
        assertTrue(removed >= 0, "the program record is removed from the map");
        assertTrue(retired > removed, "the destroys are handed to the retire cleanup after the removal");
    }

    @Test
    void destroyProgramDefersModuleAndComputeDestruction() throws IOException {
        String body = methodSlice(sinkSource(), "public void destroyProgram(long programHandle)", 2400);
        assertTrue(body.contains("vkDestroyShaderModule(device, vertexModule"),
                "the vertex module is destroyed inside the deferred cleanup");
        assertTrue(body.contains("vkDestroyShaderModule(device, fragmentModule"),
                "the fragment module is destroyed inside the deferred cleanup");
        assertTrue(body.contains("vkDestroyPipeline(device, computePipeline"),
                "the compute pipeline is destroyed inside the deferred cleanup");
        assertFalse(body.contains("vkDestroyShaderModule(VulkanDirectGlSink.this.device, rec."),
                "no module is destroyed immediately off the record");
        assertFalse(body.contains("vkDestroyPipeline(VulkanDirectGlSink.this.device, rec."),
                "the compute pipeline is not destroyed immediately off the record");
    }

    @Test
    void destroyProgramEvictsAndRetiresTheProgramsCachedPipelines() throws IOException {
        String body = methodSlice(sinkSource(), "public void destroyProgram(long programHandle)", 3000);
        assertTrue(body.contains("pipelineCache.entrySet().iterator()"),
                "the pipeline cache is walked on program destruction");
        assertTrue(body.contains("entry.getKey().state().programHandle() != programHandle"),
                "cache entries are matched by the program handle in their key's draw state");
        assertTrue(body.contains("cacheIt.remove()"), "matching entries are evicted, not left to leak");
        assertTrue(body.contains("\"Lane 3 program pipeline destroy\""),
                "evicted pipelines are destroyed through the retire cleanup");
    }

    // -- R4-16 ------------------------------------------------------------------

    @Test
    void theSingleFixedPoolsAreGone() throws IOException {
        String source = sinkSource();
        assertFalse(source.contains("private long samplerPool;"),
                "the single fixed sampler pool field is gone");
        assertFalse(source.contains("private long programSetPool;"),
                "the single fixed program-set pool field is gone");
        assertTrue(source.contains("private final List<Long> samplerPools"),
                "sampler pools are an append-only list");
        assertTrue(source.contains("private final List<Long> programSetPools"),
                "program-set pools are an append-only list");
    }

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

    // -- R4-25 ------------------------------------------------------------------

    @Test
    void retireQueueCompactsInOnePassWithoutIteratorRemoval() throws IOException {
        String source = retireQueueSource();
        assertFalse(source.contains("iterator.remove()"),
                "no Iterator.remove() loop remains in the retire queue");
        assertFalse(source.contains("Iterator<Entry>"),
                "the entry iterator is gone from dropFor / drainMatching");
        assertEquals(2, countOccurrences(source, "truncateTo(write);"),
                "dropFor and drainMatching both finish with the single tail truncation");
    }

    private static int countOccurrences(String text, String needle) {
        int count = 0;
        int from = 0;
        while (true) {
            int at = text.indexOf(needle, from);
            if (at < 0) {
                return count;
            }
            count++;
            from = at + needle.length();
        }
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
