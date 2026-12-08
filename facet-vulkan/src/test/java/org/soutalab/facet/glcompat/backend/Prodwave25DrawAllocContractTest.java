package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

/**
 * Production wave 25 (DS-PRODWAVE24 residual scan, bundle A + excursion scratch):
 * the per-draw allocation seats on the Lane 3 draw path stay in their reduced
 * forms - the declared-types table is cached on the program record keyed by the
 * compiled instance, the fed-location set is a bitmask, the render state key is
 * assembled directly in its documented bit layout, the excursion-exit matrices
 * reuse tracker scratch, and the indexed-draw branch resolves its vertex array
 * once.
 */
final class Prodwave25DrawAllocContractTest {

    private static final String ASSEMBLER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlDrawAssembler.java";
    private static final String RECORDS =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlRecords.java";
    private static final String TRACKER =
            "facet-vulkan/src/main/java/org/soutalab/facet/glcompat/backend/DirectGlStateTracker.java";

    @Test
    void declaredTypesAreCachedOnTheProgramRecord() throws IOException {
        String records = Files.readString(findRepoFile(RECORDS)).replace("\r\n", "\n");
        assertTrue(records.contains("DirectGlShaderCompiler.CompiledProgram declaredTypesCompiled;"),
                "the program record carries the compiled-instance key for the declared-types cache");
        String assembler = Files.readString(findRepoFile(ASSEMBLER)).replace("\r\n", "\n");
        assertTrue(assembler.contains("program.declaredTypesCompiled == program.compiled"),
                "declaredTypesOf reuses the cache while the compiled program is unchanged");
    }

    @Test
    void fedLocationsAreABitmaskNotAHashSet() throws IOException {
        String assembler = Files.readString(findRepoFile(ASSEMBLER)).replace("\r\n", "\n");
        int start = assembler.indexOf("private java.util.List<ResolvedAttrib> withGenericColumns");
        int end = assembler.indexOf("declaredTypesOf(DirectGlRecords.Program program)", start);
        String body = assembler.substring(start, end);
        assertTrue(body.contains("int fedMask = 0;"), "the fed set is a bitmask");
        assertFalse(body.contains("new java.util.HashSet"), "no per-draw HashSet for the fed set");
    }

    @Test
    void stateKeyIsAssembledDirectlyAndExcursionMatricesReuseScratch() throws IOException {
        String tracker = Files.readString(findRepoFile(TRACKER)).replace("\r\n", "\n");
        int start = tracker.indexOf("RenderStateKey stateKey()");
        int end = tracker.indexOf("void invalidatePushedExtendedState()", start);
        String body = tracker.substring(start, end);
        assertFalse(body.contains("RenderStateKey.builder()"), "stateKey no longer allocates a builder");
        assertTrue(body.contains("return new RenderStateKey(value);"),
                "stateKey packs the documented bit layout directly");
        assertTrue(tracker.contains("private final float[] excursionModelView = new float[16];"),
                "the excursion model-view matrix reuses tracker scratch");
        assertTrue(tracker.contains("private final float[] excursionProjection = new float[16];"),
                "the excursion projection matrix reuses tracker scratch");
    }

    @Test
    void indexedBranchResolvesTheVertexArrayOnce() throws IOException {
        String assembler = Files.readString(findRepoFile(ASSEMBLER)).replace("\r\n", "\n");
        assertTrue(assembler.contains("DirectGlRecords.VertexArray vao = currentVertexArray();\n"
                        + "                if (!this.shell.resourceStore.ensureBufferInSink(vao.elementBuffer))"),
                "the element-buffer branch hoists the vertex array lookup");
        assertFalse(assembler.contains("buffers.get(currentVertexArray().elementBuffer)"),
                "no second currentVertexArray() lookup for the element buffer record");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
