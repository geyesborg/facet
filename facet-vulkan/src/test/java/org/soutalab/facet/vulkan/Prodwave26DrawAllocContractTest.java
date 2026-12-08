package org.soutalab.facet.vulkan;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

/**
 * Source pins for prodwave26 (DS-PRODWAVE24 candidates 5/6/7a/8): the per-draw
 * block-buffer and resolved-sampler arrays are program scratch instead of fresh
 * allocations, the draw's feedback check and sampler resolution share one
 * guest-name lookup, and the lightmap size line records on change only while
 * BackendDiagnostics retains a bounded number of lines. The retention facts these
 * rely on are pinned too: the production sink clones the block-buffer array
 * before retaining it, and the sampler-set frame cache copies resolved values
 * into its key.
 */
class Prodwave26DrawAllocContractTest {

    private static final String BLOCK_BUFFERS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlBlockBuffers.java";
    private static final String RECORDS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlRecords.java";
    private static final String ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";
    private static final String SINK =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanDirectGlSink.java";
    private static final String DIAGNOSTICS =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java";
    private static final String COPY_READ_SIDE =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/CopyReadSide.java";

    private static String read(String repoRelative) throws IOException {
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
    void blockBuffersResolveIntoProgramScratchAndSinkClonesBeforeRetaining() throws IOException {
        String resolve = read(BLOCK_BUFFERS);
        assertTrue(resolve.contains("program.blockBuffersScratch"), "candidate 5 scratch reuse");
        assertTrue(!resolve.contains("new BlockBufferDesc[blocks.size()];\n        int uniformIndex"),
                "no unconditional per-draw array");
        assertTrue(read(RECORDS).contains("BlockBufferDesc[] blockBuffersScratch;"));
        String sink = read(SINK);
        assertTrue(sink.contains("rec.blockBuffers = buffers.clone();"),
                "the sink clones before retaining, so scratch reuse cannot disturb it");
    }

    @Test
    void resolvedSamplersReuseProgramScratchAndCacheCopiesValues() throws IOException {
        String sink = read(SINK);
        assertTrue(sink.contains("program.resolvedSamplersScratch"), "candidate 6 scratch reuse");
        assertTrue(sink.contains("ResolvedSampler[] resolvedSamplersScratch;"));
        assertTrue(sink.contains("SamplerSetKey.copyOf(textures)"),
                "the frame cache copies values into its key and never retains the array");
    }

    @Test
    void drawSharesOneGuestNameLookupBetweenFeedbackCheckAndResolution() throws IOException {
        String assembler = read(ASSEMBLER);
        assertTrue(assembler.contains("int[] guestNames = program.samplerUnits.length > 0"
                + " ? samplerGuestNames(program) : null;"));
        assertTrue(assembler.contains("resolveSamplerTextures(program, guestNames)"));
        assertEquals(2, occurrences(assembler, "boundTextures.get("),
                "the shared samplerGuestNames lookup plus one unrelated seat; the feedback loop's own lookup is gone");
    }

    @Test
    void diagnosticsLinesAreBoundedAndLightmapLineRecordsOnChangeOnly() throws IOException {
        String diagnostics = read(DIAGNOSTICS);
        assertTrue(diagnostics.contains("MAX_RETAINED_LINES"), "candidate 8 bounded lines");
        assertTrue(diagnostics.contains("this.lines.remove(0);"));
        String copy = read(COPY_READ_SIDE);
        assertTrue(copy.contains("lightmapId != lastLightmapRecordedId"),
                "the per-frame lightmap line records on change only");
    }
}
