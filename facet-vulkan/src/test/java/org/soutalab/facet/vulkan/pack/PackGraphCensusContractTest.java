package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract and formatting tests for the registration-time compiled-graph
 * census instrument ({@code FACET_GRAPH_CENSUS}) in
 * {@link PackFrameExecutor} (q-0976): one line per registered program with
 * its name, ping-pong selection size k, phase count 2^k and whether the
 * phase cap excluded it from the graph - the breakdown the aggregate
 * {@code phaseOverflowSeats} counter cannot provide.
 */
class PackGraphCensusContractTest {

    private static final String EXECUTOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/pack/PackFrameExecutor.java";

    @Test
    @DisplayName("format: k=0 program renders phaseCount=1 and overflow=false")
    void formatNoPingPongTargets() {
        assertEquals(
                "[Facet] FACET_GRAPH_CENSUS program=gbuffers_basic k=0 phaseCount=1 overflow=false",
                PackFrameExecutor.formatGraphCensusLine("gbuffers_basic", 0, 1, false));
    }

    @Test
    @DisplayName("format: k=5 program renders phaseCount=32 and overflow=true")
    void formatOverflowingProgram() {
        String line = PackFrameExecutor.formatGraphCensusLine("composite", 5, 32, true);
        assertEquals(
                "[Facet] FACET_GRAPH_CENSUS program=composite k=5 phaseCount=32 overflow=true",
                line);
        assertTrue(line.startsWith("[Facet] FACET_GRAPH_CENSUS program="),
                "line starts with the [Facet] FACET_GRAPH_CENSUS tag prefix for FacetLogLimiter");
    }

    @Test
    @DisplayName("predicate: overflow is exactly phaseCount outside [1, MAX_PHASE_COUNT]")
    void overflowPredicateBoundaries() {
        assertFalse(PackFrameExecutor.graphPhaseOverflow(1));
        assertFalse(PackFrameExecutor.graphPhaseOverflow(
                CompiledPackGraph.MAX_PHASE_COUNT));
        assertTrue(PackFrameExecutor.graphPhaseOverflow(
                CompiledPackGraph.MAX_PHASE_COUNT + 1));
        assertTrue(PackFrameExecutor.graphPhaseOverflow(0));
        assertTrue(PackFrameExecutor.graphPhaseOverflow(Integer.MAX_VALUE));
    }

    @Test
    @DisplayName("predicate: k>=5 always overflows and k<=4 never does, via phaseCount=2^k")
    void overflowMatchesPhaseCapInK() {
        for (int k = 0; k <= 10; k++) {
            int phaseCount = 1 << k;
            assertEquals(k >= 5, PackFrameExecutor.graphPhaseOverflow(phaseCount),
                    "k=" + k + " phaseCount=" + phaseCount);
        }
    }

    @Test
    @DisplayName("contract: constructor emits the census after registration and the census reads phaseBits/phaseCount")
    void constructorEmitsCensusFromRegistrationShape() throws IOException {
        String source = read(EXECUTOR);
        String constructorBody = methodBody(source,
                "public PackFrameExecutor(VulkanContext context, CompiledShaderPack pack,");
        int register = constructorBody.indexOf("registerPrograms();");
        int census = constructorBody.indexOf("logGraphRegistrationCensus();");
        assertTrue(register >= 0, "constructor registers programs");
        assertTrue(census > register,
                "constructor emits the census after program registration");

        String censusBody = methodBody(source, "private void logGraphRegistrationCensus() {");
        assertTrue(censusBody.contains("programs.entrySet()"),
                "census iterates the registered programs by name");
        assertTrue(censusBody.contains("info.phaseBits.length"),
                "census derives k from the program's phase bit selection");
        assertTrue(censusBody.contains("graphPhaseOverflow(info.phaseCount)"),
                "census derives overflow from the program's phase count");
        assertTrue(censusBody.contains("formatGraphCensusLine("),
                "census emits through the census line formatter");
    }

    private static String read(String repoRelative) throws IOException {
        return Files.readString(findRepoFile(repoRelative)).replace("\r\n", "\n");
    }

    private static String methodBody(String source, String signature) {
        int start = source.indexOf(signature);
        assertTrue(start >= 0, "the method exists: " + signature);
        int end = source.indexOf("\n    }\n", start);
        assertTrue(end > start, "the method body closes: " + signature);
        return source.substring(start, end);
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
        Path fromNested = Paths.get("../..").resolve(repoRelative);
        if (Files.exists(fromNested)) {
            return fromNested;
        }
        return direct;
    }
}
