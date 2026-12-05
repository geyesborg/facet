package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.LinkedHashMap;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * q-facet-v040-0318: the terrain pipeline-statistics instrument (item 359) shipped with its
 * begin/end defined in {@link FrameCoordinator} and no caller anywhere in the jar, so every leg
 * filed {@code terrainStats samples=0} and FACET_TERRAIN_STATS never printed
 * (S6-BANDWIDTH-2026-12-06, bytecode-verified). These pins hold the two halves of the fix:
 * the Lane 1 layer seat in {@code VulkanBackendAdapter.facet$lane1DrawLayer} brackets its
 * recording with begin/end under the pass's lane1_* name, and a landed sample actually moves
 * the coordinator's sample counter above zero - the state the summary line reads.
 */
class TerrainStatisticsWiringContractTest {

    private static final String ADAPTER =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/VulkanBackendAdapter.java";
    private static final String COORDINATOR =
            "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java";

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
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }

    private static void setField(Object target, Class<?> owner, String name, Object value) throws Exception {
        Field field = owner.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    @Test
    void lane1LayerSeatBracketsItsRecordingWithBeginAndEnd() throws IOException {
        String source = read(ADAPTER);
        int seat = source.indexOf("public void facet$lane1DrawLayer(");
        int seatEnd = source.indexOf("void facet$lane1PrepareFrame(", seat);
        assertTrue(seat > 0 && seatEnd > seat, "the Lane 1 layer seat must exist");
        String body = source.substring(seat, seatEnd);

        int begin = body.indexOf("this.frameCoordinator.beginTerrainStatistics(statsPass)");
        int beginRendering = body.indexOf("VulkanDynamicRendering.beginRendering(");
        int record = body.indexOf("frontend.recordPass(");
        int endRendering = body.indexOf("VulkanDynamicRendering.endRendering(");
        int end = body.indexOf("this.frameCoordinator.endTerrainStatistics(statsQuery, statsPass)");

        assertTrue(body.contains(
                        "String statsPass = Lane2ImmediateRecorder.facet$lane1PassTimingName(kind);"),
                "the statistics bracket must file under the same lane1_* name as the pass timing bracket");
        assertTrue(begin > 0, "the layer seat must open the statistics query");
        assertTrue(begin < beginRendering, "begin must precede beginRendering so the query brackets the draws");
        assertTrue(record > begin && record < end, "the pass recording must sit inside the bracket");
        assertTrue(endRendering > 0 && end > endRendering,
                "end must follow endRendering, mirroring the timestamp bracket's close");
    }

    @Test
    void coordinatorStillOwnsTheInstrumentTheSeatCalls() throws IOException {
        String coordinator = read(COORDINATOR);
        assertTrue(coordinator.contains("int beginTerrainStatistics(String pass)"),
                "FrameCoordinator must keep owning beginTerrainStatistics");
        assertTrue(coordinator.contains("void endTerrainStatistics(int query, String pass)"),
                "FrameCoordinator must keep owning endTerrainStatistics");
        assertTrue(coordinator.contains("void readPipelineStatistics()"),
                "the frame-boundary readback the samples land through must stay");
    }

    @Test
    void aLandedSampleMovesTheSampleCounterAboveZero() throws Exception {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        Lane2ImmediateRecorder funnel = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setField(funnel, Lane2ImmediateRecorder.class, "statisticsTotals", new LinkedHashMap<String, long[]>());
        setField(coordinator, FrameCoordinator.class, "funnel", funnel);
        coordinator.statisticsSlotPasses[0][0] = "lane1_solid";
        coordinator.statisticsSlotDraws[0][0] = 120L;
        coordinator.statisticsSlotSections[0][0] = 40L;

        long[] values = new long[TerrainStatisticsReport.VALUES];
        values[TerrainStatisticsReport.IA_VERTICES] = 4800L;
        values[TerrainStatisticsReport.IA_PRIMITIVES] = 2400L;
        coordinator.accumulateStatistics(0, 0, values);

        assertEquals(1L, coordinator.statisticsSamples,
                "one landed sample must take statisticsSamples from 0 to 1 - the samples=0 defect state");
        long[] totals = funnel.statisticsTotals.get("lane1_solid");
        assertTrue(totals != null, "the sample must be filed under its pass name");
        assertEquals(4800L, totals[TerrainStatisticsReport.IA_VERTICES]);
        assertEquals(120L, totals[TerrainStatisticsReport.DRAWS]);
        assertEquals(40L, totals[TerrainStatisticsReport.SECTIONS]);
    }
}
