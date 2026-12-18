package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next84 scratch contract for the DSA bulk uniform setters in
 * {@link DirectGlProgramStore} (fresh census on main ef9af4483, after the
 * next76-next83 seats landed). programUniformFloatv / programUniformIntv
 * allocated a fresh flat float[] / int[] on every call; both now refill the
 * store-owned grow-only bulk scratches and pass an explicit value count.
 * <p>
 * The count must travel explicitly: putFloats / putInts / putSamplerOrInts
 * size the bulk write from the count (bulkCount), not from the array
 * length, so passing a grown scratch without its count would write stale
 * tail values into neighbouring uniforms. The consumers copy the values
 * synchronously into the program's uniform block (putFloats / putInts) or
 * sampler table (putSamplerOrInts) and never retain the array, and no
 * consumer re-enters a bulk setter, so the shared scratches are
 * equivalence-only - the same discipline as the next65 scalar scratches.
 * <p>
 * The execution tests drive the production grow helpers the setters call.
 * One assertion set is a source pin, and says so per AGENTS.md: which array
 * the setters pass is a wiring shape no device-free execution can observe
 * (the store itself is device-bound), so the shape itself is the contract
 * there.
 */
class ProgramUniformBulkScratchContractTest {

    private static final String STORE =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlProgramStore.java";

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
        return direct;
    }

    @Test
    void theFloatGrowKeepsTheSameInstanceWhenItAlreadyFits() {
        float[] scratch = new float[8];
        assertSame(scratch, DirectGlProgramStore.growBulkFloatScratch(scratch, 8));
        assertSame(scratch, DirectGlProgramStore.growBulkFloatScratch(scratch, 3));
    }

    @Test
    void theFloatGrowReplacesOnlyWhenMoreRoomIsNeeded() {
        float[] scratch = new float[2];
        float[] grown = DirectGlProgramStore.growBulkFloatScratch(scratch, 5);
        assertEquals(5, grown.length);
        assertSame(grown, DirectGlProgramStore.growBulkFloatScratch(grown, 5));
    }

    @Test
    void theIntGrowKeepsTheSameInstanceWhenItAlreadyFits() {
        int[] scratch = new int[8];
        assertSame(scratch, DirectGlProgramStore.growBulkIntScratch(scratch, 8));
        assertSame(scratch, DirectGlProgramStore.growBulkIntScratch(scratch, 1));
    }

    @Test
    void theIntGrowReplacesOnlyWhenMoreRoomIsNeeded() {
        int[] scratch = new int[0];
        int[] grown = DirectGlProgramStore.growBulkIntScratch(scratch, 4);
        assertEquals(4, grown.length);
        assertSame(grown, DirectGlProgramStore.growBulkIntScratch(grown, 2));
    }

    @Test
    void theBulkSettersRefillTheScratchesWithExplicitCounts() throws IOException {
        String store = read(STORE);
        assertFalse(store.contains("float[] flat = new float["),
                "programUniformFloatv must not allocate a fresh flat array per call");
        assertFalse(store.contains("int[] flat = new int["),
                "programUniformIntv must not allocate a fresh flat array per call");
        assertTrue(store.contains(
                "this.bulkFloatScratch = growBulkFloatScratch(this.bulkFloatScratch, flatCount);"),
                "the float bulk setter must refill the grow-only float scratch");
        assertTrue(store.contains(
                "putFloats(this.programs.get(program), location, this.bulkFloatScratch, flatCount);"),
                "the float bulk setter must pass the scratch with its explicit count");
        assertTrue(store.contains(
                "this.bulkIntScratch = growBulkIntScratch(this.bulkIntScratch, flatCount);"),
                "the int bulk setter must refill the grow-only int scratch");
        assertTrue(store.contains(
                "putSamplerOrInts(this.programs.get(program), location, this.bulkIntScratch, flatCount);"),
                "the 1-component int bulk setter must pass the scratch with its explicit count");
        assertTrue(store.contains(
                "putInts(this.programs.get(program), location, this.bulkIntScratch, flatCount);"),
                "the multi-component int bulk setter must pass the scratch with its explicit count");
    }
}
