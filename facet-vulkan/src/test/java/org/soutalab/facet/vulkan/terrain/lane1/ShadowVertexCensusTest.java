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
        assertTrue(line.contains("cullPath=gpu"), line);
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

        // Suppressed until SHADOW_PASS_LOG_CADENCE more samples arrive, except on
        // the frame-cadence fallback (frame 200, q-facet-shadow-0110): the sample
        // count moved since the first line, so the fallback fires exactly there.
        for (int i = 0; i < ShadowVertexCensus.SHADOW_PASS_LOG_CADENCE - 1; i++) {
            ShadowVertexCensus.noteGpuShadowCullSample(1807, 400L, 500L, 50_000L);
            long frame = 3L + i;
            assertEquals(frame == 200L, ShadowVertexCensus.reportShadowPassIfDue(frame),
                    "frame " + frame);
        }

        // The frame-200 fallback re-based the report, so sample 301 alone is not
        // a sample-cadence event; the frame-400 fallback fires because the count
        // moved again since frame 200.
        ShadowVertexCensus.noteGpuShadowCullSample(1807, 400L, 500L, 50_000L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(400L));
    }

    @Test
    void shadowPassFrameCadenceFallbackReportsSlowSampleGrowth() {
        // q-facet-shadow-0110: completed samples are counted per shadow-cull
        // (re)dispatch, rationed by shadow-map reuse, so a leg may collect only
        // a handful of samples in hundreds of frames. The frame-cadence fallback
        // must still surface a late-run line carrying the current sample values.
        ShadowVertexCensus.noteGpuShadowCullSample(256, 1L, 2L, 1094L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(6L));

        ShadowVertexCensus.noteGpuShadowCullSample(256, 300L, 500L, 60_000L);
        ShadowVertexCensus.noteGpuShadowCullSample(256, 310L, 520L, 62_000L);
        assertEquals(false, ShadowVertexCensus.reportShadowPassIfDue(199L));
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(200L));
        assertTrue(ShadowVertexCensus.formatShadowPassLine(200L).contains("samples=3"));
        assertTrue(ShadowVertexCensus.formatShadowPassLine(200L).contains("shadowSections=310"));

        // No new sample: the next frame-cadence point stays silent.
        assertEquals(false, ShadowVertexCensus.reportShadowPassIfDue(400L));
    }

    @Test
    void cpuShadowCullSampleAggregatesOpaqueLayersPerFrameAndFormatsLine() {
        // One shadow pass on CPU path (iGPU K3 retreat): SHADOW_SOLID + SHADOW_CUTOUT share frameId=10.
        ShadowVertexCensus.noteCpuShadowCullSample(10L, 422, 180L, 300L, 50_000L);
        ShadowVertexCensus.noteCpuShadowCullSample(10L, 422, 180L, 120L, 11_852L);
        ShadowVertexCensus.noteStagePass(true, 420, 61_852L);
        ShadowVertexCensus.noteSinkDraw(true, 420, 371_112L);
        ShadowVertexCensus.noteMeasuredShadowPipelineStats(371_112L, 123_704L, 247_408L);

        assertEquals(1L, ShadowVertexCensus.cpuShadowSamples());
        assertEquals(422L, ShadowVertexCensus.lastCpuShadowResidentSections());
        assertEquals(180L, ShadowVertexCensus.lastCpuShadowSections());
        assertEquals(180L, ShadowVertexCensus.cpuShadowSectionsTotal());
        assertEquals(420L, ShadowVertexCensus.lastCpuShadowCommands());
        assertEquals(61_852L, ShadowVertexCensus.lastCpuShadowQuads());
        assertEquals(247_408L, ShadowVertexCensus.lastCpuShadowVertices4x());
        assertEquals(371_112L, ShadowVertexCensus.lastCpuShadowIndices6x());

        String line = ShadowVertexCensus.formatShadowPassLine(10L);
        assertTrue(line.startsWith("[Facet] FACET_SHADOW_PASS frame=10"), line);
        assertTrue(line.contains("samples=1"), line);
        assertTrue(line.contains("residentSections=422"), line);
        assertTrue(line.contains("shadowSections=180"), line);
        assertTrue(line.contains("shadowSectionsMean=180"), line);
        assertTrue(line.contains("shadowCommands=420"), line);
        assertTrue(line.contains("shadowQuads=61852"), line);
        assertTrue(line.contains("shadowVertices4x=247408"), line);
        assertTrue(line.contains("shadowIndices6x=371112"), line);
        assertTrue(line.contains("verticesPerQuad=4"), line);
        assertTrue(line.contains("indexed=true"), line);
        assertTrue(line.contains("gpuCullShadowDraws=0"), line);
        assertTrue(line.contains("measuredSamples=1"), line);
        assertTrue(line.contains("gpuShadowVsPerQuadMeasured=4.000"), line);
        assertTrue(line.contains("cullPath=cpu"), line);

        // Next shadow frame advances samples and mean; negative inputs clamp to zero.
        ShadowVertexCensus.noteCpuShadowCullSample(11L, 422, 200L, 450L, 70_000L);
        assertEquals(2L, ShadowVertexCensus.cpuShadowSamples());
        assertEquals(380L, ShadowVertexCensus.cpuShadowSectionsTotal());
        assertTrue(ShadowVertexCensus.formatShadowPassLine(11L).contains("shadowSectionsMean=190"));

        ShadowVertexCensus.noteCpuShadowCullSample(12L, -5, -1L, -2L, -3L);
        assertEquals(3L, ShadowVertexCensus.cpuShadowSamples());
        assertEquals(0L, ShadowVertexCensus.lastCpuShadowResidentSections());
        assertEquals(0L, ShadowVertexCensus.lastCpuShadowSections());
        assertEquals(0L, ShadowVertexCensus.lastCpuShadowCommands());
        assertEquals(0L, ShadowVertexCensus.lastCpuShadowQuads());
    }

    @Test
    void cpuShadowPassCadenceFiresUnconditionallyWithoutGpuSamples() {
        // Silent when neither GPU nor CPU shadow pass has run (vanilla).
        assertEquals(false, ShadowVertexCensus.reportShadowPassIfDue(1L));

        // Fires unconditionally on the first CPU opaque shadow pass (iGPU K3 retreat).
        ShadowVertexCensus.noteCpuShadowCullSample(2L, 422, 180L, 300L, 50_000L);
        ShadowVertexCensus.noteCpuShadowCullSample(2L, 422, 180L, 120L, 11_852L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(2L));

        // Suppressed until SHADOW_PASS_LOG_CADENCE more CPU shadow frames arrive,
        // except on the frame-cadence fallback (frame 200, q-facet-shadow-0110).
        for (int i = 0; i < ShadowVertexCensus.SHADOW_PASS_LOG_CADENCE - 1; i++) {
            long frame = 3L + i;
            ShadowVertexCensus.noteCpuShadowCullSample(frame, 422, 180L, 420L, 61_852L);
            assertEquals(frame == 200L, ShadowVertexCensus.reportShadowPassIfDue(frame),
                    "frame " + frame);
        }

        // Sample 301 after the frame-200 fallback: the frame-400 fallback fires
        // because the count moved since frame 200.
        ShadowVertexCensus.noteCpuShadowCullSample(400L, 422, 180L, 420L, 61_852L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(400L));

        // Switching to GPU cull path reports immediately on first GPU sample and prefers cullPath=gpu.
        ShadowVertexCensus.noteGpuShadowCullSample(422, 175L, 410L, 60_000L);
        assertTrue(ShadowVertexCensus.reportShadowPassIfDue(401L));
        assertTrue(ShadowVertexCensus.formatShadowPassLine(401L).contains("cullPath=gpu"));
    }
}
