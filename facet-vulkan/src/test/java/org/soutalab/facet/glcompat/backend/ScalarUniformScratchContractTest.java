package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #1822 next65 scratch contract for the scalar uniform setters in
 * {@link DirectGlProgramStore} (fresh census on main c4f52c20 after the next57
 * candidate list was exhausted by next58-next64). Every scalar setter
 * (uniform1f/1d/2f/3f/4f, uniform1i/1ui/2i/2ui/3i/3ui/4i/4ui and the DSA
 * programUniform1f..4f / 1i..4i) allocated a fresh float[] / int[] per call.
 * All of them now refill the store-owned scalarFloatScratch /
 * scalarIntScratch and pass an explicit value count.
 * <p>
 * The count must travel explicitly: putFloats / putInts size the bulk write
 * from the count (bulkCount), not from the array length, so passing the
 * length-4 scratch without its count would write four values for a 1-component
 * setter and corrupt neighbouring uniforms. The consumers copy the values
 * synchronously into the program's uniform block (putFloats / putInts) or
 * sampler table (putSamplerOrInts) and never retain the array, and no consumer
 * re-enters a scalar setter, so the shared scratches are equivalence-only.
 * <p>
 * The execution tests drive the production fills the setters call. One
 * assertion set is a source pin, and says so per AGENTS.md: which array the
 * setters pass is a wiring shape no device-free execution can observe (the
 * store itself is device-bound), so the shape itself is the contract there.
 */
class ScalarUniformScratchContractTest {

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
    void theFloatFillReturnsTheScratchCarryingTheNewValues() {
        float[] scratch = {9.0f, 8.0f, 7.0f, 6.0f};
        float[] filled = DirectGlProgramStore.fillScalarFloatScratch(scratch, 0.25f, 0.5f, 0.75f, 1.0f);
        assertSame(scratch, filled);
        assertEquals(4, filled.length);
        assertArrayEquals(new float[] {0.25f, 0.5f, 0.75f, 1.0f}, filled);
    }

    @Test
    void theIntFillReturnsTheScratchCarryingTheNewValues() {
        int[] scratch = {9, 8, 7, 6};
        int[] filled = DirectGlProgramStore.fillScalarIntScratch(scratch, 1, 2, 3, 4);
        assertSame(scratch, filled);
        assertEquals(4, filled.length);
        assertArrayEquals(new int[] {1, 2, 3, 4}, filled);
    }

    @Test
    void theScalarSettersPassTheScratchesWithExplicitCounts() throws IOException {
        String store = read(STORE);
        assertFalse(store.contains("new float[] {"),
                "no setter must allocate a fresh float array per call");
        assertFalse(store.contains("new int[] {"),
                "no setter must allocate a fresh int array per call");
        assertTrue(store.contains("fillScalarFloatScratch(this.scalarFloatScratch, v0, 0.0f, 0.0f, 0.0f), 1)"),
                "the 1-component float setters must refill the scratch with count 1");
        assertTrue(store.contains("fillScalarFloatScratch(this.scalarFloatScratch, v0, v1, v2, v3), 4)"),
                "the 4-component float setters must refill the scratch with count 4");
        assertTrue(store.contains("fillScalarIntScratch(this.scalarIntScratch, v0, 0, 0, 0), 1)"),
                "the 1-component int setters must refill the scratch with count 1");
        assertTrue(store.contains("fillScalarIntScratch(this.scalarIntScratch, v0, v1, v2, v3), 4)"),
                "the 4-component int setters must refill the scratch with count 4");
        assertTrue(store.contains("int count = bulkCount(member, valueCount);"),
                "the bulk writers must size the write from the explicit count, not the scratch length");
    }
}
