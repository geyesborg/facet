package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Counting behaviour of the S-2 per-pass vertex census: the sink seat splits
 * shadow from main, the stage seat carries the quad denominator of the
 * x4 / x6 ratio, and the GPU-cull seat counts issuances only (its vertex
 * volume is GPU-generated and must never be estimated into the totals).
 */
class ShadowVertexCensusTest {

    @BeforeEach
    void reset() {
        ShadowVertexCensus.resetForTest();
    }

    @Test
    void sinkNotesSplitShadowFromMain() {
        ShadowVertexCensus.noteSinkDraw(true, 3, 720L);
        ShadowVertexCensus.noteSinkDraw(true, 1, 24L);
        ShadowVertexCensus.noteSinkDraw(false, 5, 900L);

        assertEquals(744L, ShadowVertexCensus.shadowVertices());
        assertEquals(4L, ShadowVertexCensus.shadowCommands());
        assertEquals(900L, ShadowVertexCensus.mainVertices());
    }

    @Test
    void stageQuadsGiveTheVerticesPerQuadRatio() {
        // index4 form: 100 quads submit 400 vertex invocations.
        ShadowVertexCensus.noteStagePass(true, 2, 100L);
        ShadowVertexCensus.noteSinkDraw(true, 2, 400L);

        assertEquals(100L, ShadowVertexCensus.shadowQuads());
        assertEquals(4L, ShadowVertexCensus.shadowVertices() / ShadowVertexCensus.shadowQuads());
    }

    @Test
    void gpuCullNotesCountIssuancesWithoutInventingVertices() {
        ShadowVertexCensus.noteGpuCullDraw(true);
        ShadowVertexCensus.noteGpuCullDraw(true);
        ShadowVertexCensus.noteGpuCullDraw(false);

        assertEquals(2L, ShadowVertexCensus.gpuCullShadowDraws());
        assertEquals(0L, ShadowVertexCensus.shadowVertices());
    }

    @Test
    void reportLineCarriesTheVerdictKeys() {
        ShadowVertexCensus.noteSinkDraw(true, 2, 400L);
        ShadowVertexCensus.noteStagePass(true, 2, 100L);
        ShadowVertexCensus.noteSinkDraw(false, 3, 660L);
        ShadowVertexCensus.noteStagePass(false, 3, 165L);
        ShadowVertexCensus.noteGpuCullDraw(true);

        String line = ShadowVertexCensus.formatLine(200L, 200L, 400L);

        assertTrue(line.startsWith("[Facet] FACET_PASS_VERTICES frame=200"), line);
        assertTrue(line.contains("mainVertices=660"), line);
        assertTrue(line.contains("mainQuads=165"), line);
        assertTrue(line.contains("shadowVertices=400"), line);
        assertTrue(line.contains("shadowQuads=100"), line);
        assertTrue(line.contains("gpuCullShadowDraws=1"), line);
        assertTrue(line.contains("shadowPerFrame=2"), line);
    }

    @Test
    void gpuShadowCullSampleTracksSectionsAndIndexed4xVertices() {
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 420L, 610L, 125_000L);
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 460L, 640L, 150_000L);

        assertEquals(2L, ShadowVertexCensus.gpuShadowSamples());
        assertEquals(1807L, ShadowVertexCensus.lastGpuShadowResidentSections());
        assertEquals(460L, ShadowVertexCensus.lastGpuShadowSections());
        assertEquals(880L, ShadowVertexCensus.gpuShadowSectionsTotal());
        assertEquals(640L, ShadowVertexCensus.lastGpuShadowCommands());
        assertEquals(150_000L, ShadowVertexCensus.lastGpuShadowQuads());
        assertEquals(275_000L, ShadowVertexCensus.gpuShadowQuadsTotal());
        assertEquals(600_000L, ShadowVertexCensus.lastGpuShadowVertices4x());
        assertEquals(1_100_000L, ShadowVertexCensus.gpuShadowVertices4xTotal());
        assertEquals(900_000L, ShadowVertexCensus.lastGpuShadowIndices6x());
        assertEquals(4, ShadowVertexCensus.gpuShadowVerticesPerQuad());
    }

    @Test
    void shadowPassLineCarriesS1AndS2VerdictKeys() {
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 412L, 580L, 100_000L);
        ShadowVertexCensus.noteStagePass(true, 4, 250L);
        ShadowVertexCensus.noteSinkDraw(true, 4, 1500L);
        ShadowVertexCensus.noteGpuCullDraw(true);

        String line = ShadowVertexCensus.formatShadowPassLine(301L);

        assertTrue(line.startsWith("[Facet] FACET_SHADOW_PASS frame=301"), line);
        assertTrue(line.contains("samples=1"), line);
        assertTrue(line.contains("residentSections=1807"), line);
        assertTrue(line.contains("shadowSections=412"), line);
        assertTrue(line.contains("shadowSectionsMean=412"), line);
        assertTrue(line.contains("shadowCommands=580"), line);
        assertTrue(line.contains("shadowQuads=100000"), line);
        assertTrue(line.contains("shadowVertices4x=400000"), line);
        assertTrue(line.contains("shadowIndices6x=600000"), line);
        assertTrue(line.contains("verticesPerQuad=4"), line);
        assertTrue(line.contains("indexed=true"), line);
        assertTrue(line.contains("cpuShadowQuads=250"), line);
        assertTrue(line.contains("cpuShadowVertices4x=1000"), line);
        assertTrue(line.contains("cpuShadowIndices6x=1500"), line);
        assertTrue(line.contains("gpuCullShadowDraws=1"), line);
    }

    @Test
    void measuredPipelineStatsStaySeparateFromDerived4x() {
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 412L, 580L, 100_000L);
        // GPU-counted sample: 100,000 quads = 200,000 IA primitives; VS ran 600,000 times
        // (measured 6.0/quad - deliberately NOT the derived 4, so the two cannot be conflated).
        ShadowVertexCensus.noteMeasuredShadowPipelineStats(400_000L, 200_000L, 600_000L);

        assertEquals(1L, ShadowVertexCensus.measuredShadowSamples());
        assertEquals(400_000L, ShadowVertexCensus.lastMeasuredShadowIaVertices());
        assertEquals(600_000L, ShadowVertexCensus.lastMeasuredShadowVsInvocations());
        assertEquals(6.0, ShadowVertexCensus.measuredShadowVsPerQuad(), 1e-9);
        assertEquals(400_000L, ShadowVertexCensus.lastGpuShadowVertices4x());

        String line = ShadowVertexCensus.formatShadowPassLine(302L);
        assertTrue(line.contains("shadowVertices4x=400000"), line);
        assertTrue(line.contains("verticesPerQuad=4"), line);
        assertTrue(line.contains("measuredSamples=1"), line);
        assertTrue(line.contains("gpuShadowIaVerticesMeasured=400000"), line);
        assertTrue(line.contains("gpuShadowVsInvocationsMeasured=600000"), line);
        assertTrue(line.contains("gpuShadowVsPerQuadMeasured=6.000"), line);
    }

    @Test
    void passVerticesCadenceFiresUnconditionallyEvery200Frames() {
        ShadowVertexCensus.noteSinkDraw(false, 5, 900L);
        ShadowVertexCensus.noteStagePass(false, 5, 225L);

        assertEquals(900L, ShadowVertexCensus.mainVertices());
        assertEquals(225L, ShadowVertexCensus.mainQuads());

        // No -D flag arms this line: it is purely frame-cadence driven.
        assertEquals(false, ShadowVertexCensus.reportPassVerticesIfDue(0L));
        assertEquals(false, ShadowVertexCensus.reportPassVerticesIfDue(199L));
        assertTrue(ShadowVertexCensus.reportPassVerticesIfDue(200L));
        // The same frame never reports twice, and the next cadence frame fires again.
        assertEquals(false, ShadowVertexCensus.reportPassVerticesIfDue(200L));
        assertEquals(false, ShadowVertexCensus.reportPassVerticesIfDue(399L));
        assertTrue(ShadowVertexCensus.reportPassVerticesIfDue(400L));
    }

    @Test
    void shadowPassCadenceFiresUnconditionallyOnFirstSampleAndEvery300th() {
        // Silent when no shadow pass has run (vanilla).
        assertEquals(false, ShadowVertexCensus.reportShadowPassIfDue(1L));

        // Fires on the very first GPU shadow sample.
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 400L, 500L, 50_000L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(2L));

        // Suppressed until SHADOW_PASS_LOG_CADENCE more samples arrive.
        for (int i = 0; i < ShadowVertexCensus.SHADOW_PASS_LOG_CADENCE - 1; i++) {
            ShadowVertexCensus.noteGpuShadowCullSample(1807, 400L, 500L, 50_000L);
            assertEquals(false, ShadowVertexCensus.reportShadowPassIfDue(3L + i));
        }

        // Fires again on sample 301.
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 400L, 500L, 50_000L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(400L));
    }
}
