package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next85 scratch contract for the bound-program Buffer-form
 * uniform setters in {@link DirectGlProgramStore} (fresh census on main
 * 433392b86, after the next76-next84 seats landed; distinct from next84,
 * which covered the DSA programUniformFloatv / Intv entry points).
 * uniform1fv / uniform1iv / uniform2 / uniform2iv / uniform3 /
 * uniform3iv / uniform4 / uniform4iv allocated a fresh array on every
 * call through readFloats / readInts; they now refill the store-owned
 * grow-only buffer scratches and pass an explicit value count.
 * <p>
 * The count must travel explicitly: putFloats / putInts /
 * putSamplerOrInts size the bulk write from the count (bulkCount), not
 * from the array length, so passing a grown scratch without its count
 * would write stale tail values into neighbouring uniforms. The
 * consumers copy the values synchronously into the program's uniform
 * block (putFloats / putInts) or sampler table (putSamplerOrInts) and
 * never retain the array, and no consumer re-enters a Buffer-form
 * setter, so the shared scratches are equivalence-only - the same
 * discipline as the next65 scalar and next84 bulk scratches.
 * <p>
 * The execution tests drive the production grow and fill helpers the
 * setters call. One assertion set is a source pin, and says so per
 * AGENTS.md: which array the setters pass is a wiring shape no
 * device-free execution can observe (the store itself is device-bound),
 * so the shape itself is the contract there.
 */
class ProgramUniformBufferScratchContractTest {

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
        assertSame(scratch, DirectGlProgramStore.growBufferFloatScratch(scratch, 8));
        assertSame(scratch, DirectGlProgramStore.growBufferFloatScratch(scratch, 3));
    }

    @Test
    void theIntGrowReplacesOnlyWhenMoreRoomIsNeeded() {
        int[] scratch = new int[0];
        int[] grown = DirectGlProgramStore.growBufferIntScratch(scratch, 4);
        assertEquals(4, grown.length);
        assertSame(grown, DirectGlProgramStore.growBufferIntScratch(grown, 2));
    }

    @Test
    void theFloatFillCopiesTheRemainingValuesAndLeavesTheSourcePositionAlone() {
        FloatBuffer source = FloatBuffer.wrap(new float[] {9.0f, 1.5f, 2.5f, 3.5f, 4.5f});
        source.position(1);
        float[] scratch = new float[8];
        int count = DirectGlProgramStore.fillBufferFloatScratch(scratch, source, 4);
        assertEquals(4, count);
        assertEquals(1.5f, scratch[0]);
        assertEquals(2.5f, scratch[1]);
        assertEquals(3.5f, scratch[2]);
        assertEquals(4.5f, scratch[3]);
        assertEquals(1, source.position(), "the fill reads through a duplicate, as readFloats did");
    }

    @Test
    void theIntFillCapsAtComponentsTimes256LikeTheOldRead() {
        IntBuffer source = IntBuffer.wrap(new int[600]);
        for (int i = 0; i < 600; i++) {
            source.put(i, i + 7);
        }
        int[] scratch = new int[512];
        int count = DirectGlProgramStore.fillBufferIntScratch(scratch, source, 2);
        assertEquals(512, count);
        assertEquals(7, scratch[0]);
        assertEquals(7 + 511, scratch[511]);
    }

    @Test
    void theFillsAnswerZeroForANullBuffer() {
        assertEquals(0, DirectGlProgramStore.fillBufferFloatScratch(new float[4], null, 4));
        assertEquals(0, DirectGlProgramStore.fillBufferIntScratch(new int[4], null, 4));
    }

    @Test
    void theBufferFormSettersRefillTheScratchesWithExplicitCounts() throws IOException {
        String store = read(STORE);
        assertFalse(store.contains("private static float[] readFloats("),
                "the allocating readFloats helper must be gone");
        assertFalse(store.contains("private static int[] readInts("),
                "the allocating readInts helper must be gone");
        assertTrue(store.contains(
                "putFloats(this.programs.get(this.currentProgram), location, this.bufferFloatScratch, count);"),
                "the float Buffer-form setters must pass the scratch with its explicit count");
        assertTrue(store.contains(
                "putInts(this.programs.get(this.currentProgram), location, this.bufferIntScratch, count);"),
                "the multi-component int Buffer-form setters must pass the scratch with its explicit count");
        assertTrue(store.contains(
                "putSamplerOrInts(this.programs.get(this.currentProgram), location, this.bufferIntScratch, count);"),
                "uniform1iv must pass the scratch with its explicit count");
        assertTrue(store.contains(
                "this.bufferFloatScratch = growBufferFloatScratch(this.bufferFloatScratch, needed);"),
                "the float read must refill the grow-only float scratch");
        assertTrue(store.contains(
                "this.bufferIntScratch = growBufferIntScratch(this.bufferIntScratch, needed);"),
                "the int read must refill the grow-only int scratch");
    }
}
