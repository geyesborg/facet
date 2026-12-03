package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Source contracts for the guest-block descriptor supply (COMPAT-LUX-SINK-BLOCKS):
 * the two push methods exist on the sink contract as defaults (so a sink without
 * blocks is untouched), the program store registers the table at link, the draw
 * assembler resolves and pushes beside the sampler push, and the production sink
 * carries the per-program layout and per-draw program set seats. The behaviour
 * itself is covered by {@link DirectGlBlockPlanTest} and the backend supply test.
 */
class DirectGlBlockWiringTest {

    private static final String CORE_SINK =
            "facet-core/src/main/java/org/soutalab/facet/core/glcompat/DirectGlVulkanSink.java";
    private static final String PROGRAM_STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java";
    private static final String DRAW_ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";
    private static final String RESOURCE_STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlResourceStore.java";
    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";

    private static String read(String repoRelative) throws IOException {
        // Windows checkouts hand back CRLF; the pins below are written against LF.
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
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

    private static int occurrences(String text, String needle) {
        int count = 0;
        int at = 0;
        while ((at = text.indexOf(needle, at)) >= 0) {
            count++;
            at += needle.length();
        }
        return count;
    }

    @Test
    void theSinkContractCarriesBothPushesAsDefaults() throws IOException {
        String core = read(CORE_SINK);
        assertTrue(core.contains("default void registerProgramBlocks(long programHandle, BlockDesc[] blocks)"),
                "registration is a default: a block-free sink keeps its exact surface");
        assertTrue(core.contains("default void setProgramBlockBuffers(long programHandle, BlockBufferDesc[] buffers)"),
                "the per-draw push is a default for the same reason");
        assertTrue(core.contains("record BlockDesc(String name, boolean storage, int set, int binding)"));
        assertTrue(core.contains("record BlockBufferDesc(int blockIndex, long bufferHandle, long offsetBytes, long sizeBytes)"));
    }

    @Test
    void linkRegistersAndDrawsPush() throws IOException {
        String store = read(PROGRAM_STORE);
        assertEquals(1, occurrences(store, "registerProgramBlocks(created, blockDescs(compiled))"),
                "the block table is registered exactly once, at link, beside attribs and resources");
        String assembler = read(DRAW_ASSEMBLER);
        assertEquals(2, occurrences(assembler, "setProgramBlockBuffers("),
                "the resolved buffers are pushed exactly once per submission: once in the draw"
                        + " submit and once in the compute dispatch (bundle I), which mirrors the"
                        + " draw's two pushes so a rebind since the last dispatch is what the sink sees");
        assertEquals(1, occurrences(assembler, "setProgramBlockBuffers(activeSinkHandle,"),
                "the draw submit pushes against the active (ClipControl-aware) graphics sink handle");
        assertEquals(1, occurrences(assembler, "setProgramBlockBuffers(program.sinkHandle,"),
                "the compute dispatch pushes against program.sinkHandle");
        assertTrue(assembler.contains("DirectGlBlockBuffers.resolve(program, this.shell.resourceStore)"),
                "resolution reads the resource store's bindings as they stand for the draw");
    }

    @Test
    void rangeBindingsKeepTheirOffsetAndSize() throws IOException {
        String store = read(RESOURCE_STORE);
        assertTrue(store.contains("this.boundIndexedRanges.put(indexedKey(target, index), new long[] {offset, size})"),
                "glBindBufferRange's offset/size are recorded, no longer dropped at the store");
        assertTrue(store.contains("public long[] getIndexedBufferRange(int target, int index)"),
                "the recorded range is readable by the draw path");
    }

    @Test
    void theProductionSinkCarriesTheBlockSeats() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("public void registerProgramBlocks(long programHandle, BlockDesc[] blocks)"),
                "the production sink records the table and plans it");
        assertTrue(sink.contains("public void setProgramBlockBuffers(long programHandle, BlockBufferDesc[] buffers)"),
                "the production sink records each draw's resolution");
        assertTrue(sink.contains("private ProgramSetDraw allocateProgramSet("),
                "a block program's set 0 is allocated per draw, like the sampler set");
        assertTrue(sink.contains("private long programLayoutFor(ProgramRec program)"),
                "the pipeline layout is per program shape, shared only by equal shapes");
        assertTrue(sink.contains("VK10.VK_BUFFER_USAGE_STORAGE_BUFFER_BIT"),
                "guest buffers carry storage usage so a storage block can name them");
    }
}
