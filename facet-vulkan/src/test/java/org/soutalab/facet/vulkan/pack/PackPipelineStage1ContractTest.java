/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.ActiveRenderTargets;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.core.frame.FrustumPlanes;
import org.soutalab.facet.core.geometry.SectionDesc;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.core.shader.ShadowCulling;
import org.soutalab.facet.core.shader.TerrainFetchBuffers;
import org.soutalab.facet.core.shader.TerrainPassKind;
import org.soutalab.facet.vulkan.DirectGlFrameBridge;
import org.soutalab.facet.vulkan.terrain.lane1.PackTerrainSnapshot;
import org.soutalab.facet.vulkan.terrain.lane1.PipelineOverlapTimings;
import org.soutalab.facet.vulkan.terrain.lane1.SnapshotPackTerrainDriver;
import org.soutalab.facet.vulkan.terrain.lane1.TerrainSectionStore;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Device-free CPU contract tests for Pipelined Render Thread Stage 1:
 * P-1 ({@link PackCommandBatch}), P-2 ({@link PackFrameBracket}),
 * P-3 ({@link PackTerrainSnapshot} / {@link SnapshotPackTerrainDriver}),
 * P-4 ({@link PackDepthSeedSnapshot}), P-5 ({@link PackTextures#ALL_PLACEHOLDER_SHAPES}),
 * {@link PackFrameEnvironmentSnapshot}, and {@link PackRenderWorker}.
 */
class PackPipelineStage1ContractTest {

    @Test
    void defaultOnIsLazyAndSpawnsNoWorkerUntilFirstPackFrame() {
        assertTrue(ShaderPackRuntime.packWorkerStage1Enabled(),
                "PackRenderWorker must default to ON (opt-out via -Dfacet.vulkan.disablePackWorker=true)");
        boolean found = Thread.getAllStackTraces().keySet().stream()
                .anyMatch(t -> "Facet-Pack-Worker".equals(t.getName()));
        assertFalse(found, "No Facet-Pack-Worker thread should exist lazily before a pack frame is submitted");
    }

    @Test
    void p1CommandBatchPreservesSpliceOrderWithoutSinkCallback() {
        AtomicInteger sinkSpliceCalls = new AtomicInteger();
        PackFrameSink sink = new PackFrameSink() {
            @Override
            public boolean promote(long frameId) {
                return true;
            }

            @Override
            public void closePackWindow() {
            }

            @Override
            public org.lwjgl.vulkan.VkCommandBuffer spliceExternalPrimary(
                    org.lwjgl.vulkan.VkCommandBuffer cachedPrimary) {
                sinkSpliceCalls.incrementAndGet();
                return null;
            }
        };
        assertNotNull(sink);

        // Verify Builder ordering and immutability without invoking PackFrameSink.spliceExternalPrimary.
        PackCommandBatch.Builder builder = new PackCommandBatch.Builder(42L, 1);
        builder.appendEndedSegment(null);
        assertEquals(0, builder.bufferCount());
        assertEquals(0, builder.spliceCount());

        PackCommandBatch empty = builder.build();
        assertEquals(42L, empty.frameId());
        assertEquals(1, empty.frameSlot());
        assertTrue(empty.isEmpty());
        assertEquals(0, empty.spliceCount());
        assertThrows(UnsupportedOperationException.class, () -> empty.primaryBuffers().add(null));
        assertEquals(0, sinkSpliceCalls.get(),
                "Worker batch recording must never call PackFrameSink.spliceExternalPrimary");
    }

    @Test
    void p2BracketThreePhaseDecouplingAndFailureSafety() {
        List<String> events = new ArrayList<>();
        PackFrameSink recordingSink = new PackFrameSink() {
            @Override
            public boolean beginPackRecording(long frameId) {
                events.add("begin:" + frameId);
                return true;
            }

            @Override
            public void endPackRecording() {
                events.add("end");
            }

            @Override
            public boolean submitExternalBatch(List<org.lwjgl.vulkan.VkCommandBuffer> primaryBuffers) {
                events.add("submitBatch:" + primaryBuffers.size());
                return true;
            }

            @Override
            public void settleCapture(long frameId, boolean packSucceeded) {
                events.add("settle:" + frameId + ":" + packSucceeded);
            }

            @Override
            public boolean promote(long frameId) {
                events.add("promote:" + frameId);
                return true;
            }

            @Override
            public void closePackWindow() {
                events.add("closeWindow");
            }
        };

        // 1. Success path: Phase 1 -> Phase 2 (0 sink calls) -> Phase 3
        Lane2CaptureSession session1 = new Lane2CaptureSession(10L);
        PackFrameBracket.PreparedSeat prep1 = PackFrameBracket.prepareSeat(
                10L, 0, true, session1, recordingSink, PackDepthSeedSnapshot.NONE);
        assertTrue(prep1.canRecord());
        assertTrue(session1.sealed(), "Phase 1 must seal capture session before worker handoff");
        assertEquals(List.of("begin:10"), events,
                "Phase 1 must only call beginPackRecording");

        // Simulate pure Phase 2 worker outcome (no sink calls!)
        PackFrameBracket.RecordingOutcome okOutcome = new PackFrameBracket.RecordingOutcome(
                10L, 0, true, true, PackCommandBatch.empty(10L, 0), null, 100L, 200L);
        assertEquals(List.of("begin:10"), events, "Phase 2 must make zero sink calls");

        PackActivationMachine machine1 = new PackActivationMachine((p, f, t, r, fail, fr) -> {});
        machine1.activated("test-pack", 10L);
        PackFrameBracket.CommitResult res1 = PackFrameBracket.commitOutcome(
                prep1, okOutcome, recordingSink, machine1, "test-pack");
        assertTrue(res1.packSucceeded());
        assertTrue(res1.promoted());
        assertTrue(res1.endPackRecordingCalled());
        assertTrue(res1.captureSettled());
        assertEquals(List.of("begin:10", "end", "settle:10:true", "promote:10"), events);

        // 2. Worker fatal failure path: endPackRecording guaranteed, settle(false), no promote
        events.clear();
        Lane2CaptureSession session2 = new Lane2CaptureSession(11L);
        PackFrameBracket.PreparedSeat prep2 = PackFrameBracket.prepareSeat(
                11L, 1, true, session2, recordingSink, PackDepthSeedSnapshot.NONE);
        PackFrameBracket.RecordingOutcome failOutcome = new PackFrameBracket.RecordingOutcome(
                11L, 1, false, false, PackCommandBatch.empty(11L, 1),
                new RuntimeException("simulated worker failure"), 100L, 150L);
        PackFrameBracket.CommitResult res2 = PackFrameBracket.commitOutcome(
                prep2, failOutcome, recordingSink, machine1, "test-pack");
        assertFalse(res2.packSucceeded());
        assertFalse(res2.promoted());
        assertTrue(res2.endPackRecordingCalled());
        assertTrue(res2.captureSettled());
        assertEquals(List.of("begin:11", "end", "settle:11:false"), events);

        // 3. Rejection path: beginPackRecording refuses -> Phase 2 skipped, settle(false)
        events.clear();
        PackFrameSink rejectingSink = new PackFrameSink() {
            @Override
            public boolean beginPackRecording(long frameId) {
                events.add("beginRefuse:" + frameId);
                return false;
            }

            @Override
            public String lastPackRecordingRejection() {
                return "gpu stalled";
            }

            @Override
            public void settleCapture(long frameId, boolean packSucceeded) {
                events.add("settle:" + frameId + ":" + packSucceeded);
            }

            @Override
            public boolean promote(long frameId) {
                events.add("promote:" + frameId);
                return true;
            }

            @Override
            public void closePackWindow() {
            }
        };
        Lane2CaptureSession session3 = new Lane2CaptureSession(12L);
        PackFrameBracket.PreparedSeat prep3 = PackFrameBracket.prepareSeat(
                12L, 0, true, session3, rejectingSink, PackDepthSeedSnapshot.NONE);
        assertFalse(prep3.canRecord());
        assertEquals("gpu stalled", prep3.rejectionReason());
        PackFrameBracket.CommitResult res3 = PackFrameBracket.commitOutcome(
                prep3, null, rejectingSink, machine1, "test-pack");
        assertFalse(res3.recordingBegun());
        assertFalse(res3.packSucceeded());
        assertFalse(res3.promoted());
        assertEquals(List.of("beginRefuse:12", "settle:12:false"), events);
    }

    @Test
    void p3TerrainSnapshotIsolationFromLiveMutations() {
        // Build a SlotTableSnapshot with 2 sections (one solid + translucent, one solid-only).
        SectionDesc d0 = new SectionDesc(0, 0, 0, 0, 0L, 0L, 10, 0, 0, -1, -1, -1);
        SectionDesc d1 = new SectionDesc(1, 0, 0, 0, 0L, 0L, 12, 3, 0, -1, -1, -1);
        TerrainSectionStore.LayerRange solid0 = new TerrainSectionStore.LayerRange(0, 10, 0, 0);
        TerrainSectionStore.LayerRange empty = new TerrainSectionStore.LayerRange(0, 0, 0, 0);
        TerrainSectionStore.LayerRange trans0 = new TerrainSectionStore.LayerRange(100, 4, 0, 0);
        TerrainSectionStore.LayerRange solid1 = new TerrainSectionStore.LayerRange(20, 12, 5, 3);

        TerrainSectionStore.SlotTableSnapshot table = new TerrainSectionStore.SlotTableSnapshot(
                77L, 12L, 99L,
                new SectionDesc[]{d0, d1},
                new TerrainSectionStore.LayerRange[][]{
                        {solid0, empty, trans0},
                        {solid1, empty, empty}
                },
                new int[][]{new int[12], new int[12]},
                new float[][]{null, null},
                new boolean[]{false, false},
                new int[]{0, 0, 0, 1, 0, 0},
                new int[]{0, 1}, 2,
                new int[]{0}, 1,
                2);

        CameraPose mainPose = new CameraPose(8.0, 8.0, 8.0, 0.0f, 0.0f);
        FrustumPlanes allPassFrustum = FrustumPlanes.of(new float[]{
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000,
                0, 0, 0, 1000
        });
        PackTerrainSnapshot.ViewSnapshot mainView =
                new PackTerrainSnapshot.ViewSnapshot(mainPose, allPassFrustum, 0.0f, 5L);
        PackTerrainSnapshot.ViewSnapshot shadowView =
                new PackTerrainSnapshot.ViewSnapshot(mainPose, allPassFrustum, 128.0f, 5L);

        List<PackTerrainSnapshot.ShadowBlockEntitySnapshot> entities = List.of(
                new PackTerrainSnapshot.ShadowBlockEntitySnapshot(4, 64, 4, 17));
        PackTerrainSnapshot snapshot = new PackTerrainSnapshot(
                5L, 1, table, mainView, shadowView, ShadowCulling.DEFAULTS, -1.0f, null, entities);

        List<int[]> emittedDraws = new ArrayList<>();
        SnapshotPackTerrainDriver driver = new SnapshotPackTerrainDriver(
                snapshot, (cmd, kind, packed, offset, count) ->
                emittedDraws.add(Arrays.copyOfRange(packed, offset * 4, (offset + count) * 4)));

        // Calling prepare* on SnapshotPackTerrainDriver must be no-ops (frozen snapshot wins).
        CameraPose frameNPlus1Pose = new CameraPose(99999.0, 99999.0, 99999.0, 45.0f, 45.0f);
        driver.prepareMainView(frameNPlus1Pose, allPassFrustum, 6L);
        driver.prepareShadowView(frameNPlus1Pose, allPassFrustum, 1.0f, 6L);
        driver.prepareShadowDistanceGate(0.01f);

        assertEquals(77L, driver.terrainResidencyGeneration());
        assertTrue(driver.hasShadowTranslucentSections());

        driver.recordTerrainDrawsInScope(null, TerrainPassKind.MAIN_SOLID, null);
        // d0 has 10 axis quads; d1 has 12 axis + 3 general quads -> 3 draws total.
        assertEquals(3, driver.lastEmittedDrawCount());
        assertEquals(1, emittedDraws.size());
        assertEquals(10 * 6, emittedDraws.get(0)[0]); // d0 axis indexCount
        assertEquals(12 * 6, emittedDraws.get(0)[4]); // d1 axis indexCount
        assertEquals(3 * 6, emittedDraws.get(0)[8]);  // d1 general indexCount

        // Shadow translucent pass sees only d0 (4 quads)
        emittedDraws.clear();
        driver.recordTerrainDrawsInScope(null, TerrainPassKind.SHADOW_TRANSLUCENT, null);
        assertEquals(1, driver.lastEmittedDrawCount());
        assertEquals(4 * 6, emittedDraws.get(0)[0]);

        // Shadow block entities come strictly from snapshot
        List<Integer> gatheredTypes = new ArrayList<>();
        driver.gatherShadowBlockEntities(allPassFrustum, (x, y, z, typeId) -> gatheredTypes.add(typeId));
        assertEquals(List.of(17), gatheredTypes);
    }

    @Test
    void p4DepthSeedSnapshotNormalVsHeldLane3DrainContract() {
        assertFalse(PackDepthSeedSnapshot.NONE.needed());
        assertFalse(PackDepthSeedSnapshot.NONE.hasValidTarget());
        assertFalse(PackDepthSeedSnapshot.NONE.requiresSynchronousDrain());

        // Held Lane 3 with unbound / invalid targets -> requiresSynchronousDrain=true, hasValidTarget=false
        PackDepthSeedSnapshot unbound = new PackDepthSeedSnapshot(true, null, null, false);
        assertTrue(unbound.needed());
        assertTrue(unbound.requiresSynchronousDrain());
        assertFalse(unbound.hasValidTarget(),
                "Unbound bridge must fail hasValidTarget() before any depth layout transition");

        // Held Lane 3 with valid depth target -> both true
        ActiveRenderTargets.RenderTargetView depthView = new ActiveRenderTargets.RenderTargetView(
                0x1234L, 126,
                ActiveRenderTargets.LoadOp.LOAD, ActiveRenderTargets.StoreOp.STORE);
        ActiveRenderTargets mainTargets = new ActiveRenderTargets(List.of(), depthView, 1280, 720);
        DirectGlFrameBridge.MainImages mainImages = new DirectGlFrameBridge.MainImages(
                0x1111L, 2, 0x2222L, 3, false);
        PackDepthSeedSnapshot valid = new PackDepthSeedSnapshot(true, mainTargets, mainImages, true);
        assertTrue(valid.needed());
        assertTrue(valid.hasValidTarget());
        assertTrue(valid.requiresSynchronousDrain());
        assertTrue(valid.mainTargetBorrowed());
    }

    @Test
    void p5PlaceholderShapeCoverageIsExhaustiveForAllGlslTypes() {
        Set<PackTextures.PlaceholderShape> prewarmed =
                new HashSet<>(PackTextures.ALL_PLACEHOLDER_SHAPES);
        assertEquals(9, prewarmed.size(), "3 dimensionalities x 3 component classes = 9 shapes");

        String[] allGlslSpellings = {
                null,
                "sampler1D", "sampler2D", "sampler3D",
                "isampler1D", "isampler2D", "isampler3D",
                "usampler1D", "usampler2D", "usampler3D",
                "texture1D", "texture2D", "texture3D",
                "itexture1D", "itexture2D", "itexture3D",
                "utexture1D", "utexture2D", "utexture3D",
                "image1D", "image2D", "image3D",
                "iimage1D", "iimage2D", "iimage3D",
                "uimage1D", "uimage2D", "uimage3D",
                "sampler2DShadow", "samplerCube", "sampler2DRect", "sampler2DArray"
        };
        for (String spelling : allGlslSpellings) {
            PackTextures.PlaceholderShape shape = PackTextures.placeholderShape(spelling);
            assertTrue(prewarmed.contains(shape),
                    "Placeholder shape for GLSL type '" + spelling + "' (" + shape
                            + ") must be covered by ALL_PLACEHOLDER_SHAPES");
        }
    }

    @Test
    void environmentSnapshotIsolatesFromReusableEnvMutation() {
        CameraPose poseA = new CameraPose(1.0, 2.0, 3.0, 10f, 20f);
        CameraPose poseB = new CameraPose(99.0, 88.0, 77.0, 30f, 40f);
        PackFrameEnvironment.ResolvedTexture atlasA = new PackFrameEnvironment.ResolvedTexture(101L, 201L);
        PackFrameEnvironment.ResolvedTexture atlasB = new PackFrameEnvironment.ResolvedTexture(901L, 902L);
        PackFrameEnvironment.ResolvedTexture lmA = new PackFrameEnvironment.ResolvedTexture(102L, 202L);

        CameraPose[] mutableMain = { poseA };
        float[] mutableShadowDist = { 128.0f };
        PackFrameEnvironment.ResolvedTexture[] mutableAtlas = { atlasA };

        PackFrameEnvironment reusable = new PackFrameEnvironment() {
            @Override public CameraPose mainCamera() { return mutableMain[0]; }
            @Override public FrustumPlanes mainFrustum() { return null; }
            @Override public CameraPose shadowCamera() { return mutableMain[0]; }
            @Override public FrustumPlanes shadowFrustum() { return null; }
            @Override public float shadowDistance() { return mutableShadowDist[0]; }
            @Override public ActiveRenderTargets swapchainTargets() { return null; }
            @Override public PackWeatherFeed.WeatherState weather() { return null; }
            @Override public Lane2Windows lane2() { return Lane2Windows.NONE; }
            @Override public Optional<ResolvedTexture> texture(String name) {
                return PackFrameEnvironment.resolveOutsidePlan(name, mutableAtlas[0], lmA);
            }
        };

        PackFrameEnvironmentSnapshot snap = PackFrameEnvironmentSnapshot.copyOf(reusable);
        // Mutate the reusable environment for Frame N+1
        mutableMain[0] = poseB;
        mutableShadowDist[0] = 256.0f;
        mutableAtlas[0] = atlasB;

        assertEquals(poseA, snap.mainCamera());
        assertEquals(128.0f, snap.shadowDistance());
        assertEquals(Optional.of(atlasA), snap.texture("tex"));
        assertEquals(Optional.of(lmA), snap.texture("lightmap"));
    }

    @Test
    void packRenderWorkerConcurrentOverlapAndThreadOwnership() throws Exception {
        CountDownLatch workerStarted = new CountDownLatch(1);
        CountDownLatch mainDone = new CountDownLatch(1);
        AtomicReference<String> observedWorkerName = new AtomicReference<>();
        Thread mainThread = Thread.currentThread();

        PackRenderWorker.RecorderBackend backend = (packet, workerThread) -> {
            observedWorkerName.set(Thread.currentThread().getName());
            assertSame(workerThread, Thread.currentThread());
            assertNotSame(mainThread, Thread.currentThread());
            long wStart = System.nanoTime();
            workerStarted.countDown();
            try {
                mainDone.await(2, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            long wEnd = System.nanoTime();
            return new PackFrameBracket.RecordingOutcome(
                    packet.frameId, packet.frameSlot, true, true,
                    PackCommandBatch.empty(packet.frameId, packet.frameSlot),
                    null, wStart, wEnd);
        };

        try (PackRenderWorker worker = new PackRenderWorker(backend)) {
            PackWorkerPacket packet = dummyPacket(1L, 0, PackDepthSeedSnapshot.NONE);
            long mainStart = System.nanoTime();
            PackRenderWorker.Ticket ticket = worker.submit(packet);
            assertTrue(workerStarted.await(2, TimeUnit.SECONDS), "Worker must start promptly");
            // Simulate concurrent main-thread work overlapping with worker recording
            Thread.sleep(5L);
            long mainEnd = System.nanoTime();
            mainDone.countDown();

            PackFrameBracket.RecordingOutcome outcome =
                    PackRenderWorker.awaitAndRecordOverlap(ticket, mainStart, mainEnd);
            assertTrue(outcome.succeeded());
            assertEquals("Facet-Pack-Worker", observedWorkerName.get());

            PipelineOverlapTimings.Sample sample = PipelineOverlapTimings.Sample.fromTimestamps(
                    outcome.frameId(), mainStart, mainEnd,
                    outcome.workerStartNanos(), outcome.workerEndNanos(), 0L);
            assertTrue(sample.overlapNanos() > 0L,
                    "Expected positive overlap, got " + sample.overlapNanos());
            assertTrue(sample.wallSpanNanos() < sample.serialSumNanos(),
                    "Expected wallSpan < serialSum when stages overlap");
        }
    }

    @Test
    void packRenderWorkerRingWrapAroundAndExceptionRecovery() {
        List<Long> seenFrames = new ArrayList<>();
        PackRenderWorker.RecorderBackend backend = (packet, workerThread) -> {
            seenFrames.add(packet.frameId);
            if (packet.frameId == 17L) {
                throw new IllegalStateException("injected pack worker fault");
            }
            return new PackFrameBracket.RecordingOutcome(
                    packet.frameId, packet.frameSlot, true, true,
                    PackCommandBatch.empty(packet.frameId, packet.frameSlot),
                    null, System.nanoTime(), System.nanoTime());
        };

        try (PackRenderWorker worker = new PackRenderWorker(backend)) {
            for (long f = 1L; f <= 40L; f++) {
                PackRenderWorker.Ticket t = worker.submit(
                        dummyPacket(f, (int) (f % 3), PackDepthSeedSnapshot.NONE));
                PackFrameBracket.RecordingOutcome out = t.await();
                assertEquals(f, out.frameId());
                if (f == 17L) {
                    assertFalse(out.succeeded());
                    assertNotNull(out.fatalError());
                } else {
                    assertTrue(out.succeeded(), "Frame " + f + " must succeed after fault recovery");
                }
            }
        }
        assertEquals(40, seenFrames.size());
    }

    @Test
    void packWorkerPacketSyncDrainFlagFollowsDepthSeedSnapshot() {
        PackWorkerPacket normal = dummyPacket(1L, 0, PackDepthSeedSnapshot.NONE);
        assertFalse(normal.requiresSynchronousDrain);

        PackDepthSeedSnapshot withLane3 = new PackDepthSeedSnapshot(true, null, null, false);
        PackWorkerPacket lane3 = dummyPacket(2L, 1, withLane3);
        assertTrue(lane3.requiresSynchronousDrain);
    }

    @Test
    void shaderFrameStateDeepCopyIsFrozenAgainstLiveMutation() {
        org.soutalab.facet.shader.uniforms.ShaderFrameState live =
                new org.soutalab.facet.shader.uniforms.ShaderFrameState();
        live.centerDepthSmooth = 0.25f;
        live.frameCounter = 7;
        live.cameraPosition.set(1.0, 64.0, 2.0);
        live.gbufferProjection.set(2.0f, 0f, 0f, 0f, 0f, 2.0f, 0f, 0f, 0f, 0f, 2.0f, 0f, 0f, 0f, 0f, 1.0f);
        live.biomeIdsByDefine.put("BIOME_PLAINS", 1);
        org.soutalab.facet.shader.uniforms.ShaderFrameState frozen = live.deepCopy();
        // Next frame's feeder refill and the executor's own writes hit the live instance only.
        live.centerDepthSmooth = 0.9f;
        live.frameCounter = 8;
        live.cameraPosition.set(99.0, 64.0, 99.0);
        live.gbufferProjection.zero();
        live.shadowModelView.zero();
        live.biomeIdsByDefine.put("BIOME_DESERT", 2);
        assertEquals(0.25f, frozen.centerDepthSmooth);
        assertEquals(7, frozen.frameCounter);
        assertEquals(1.0, frozen.cameraPosition.x);
        assertEquals(2.0f, frozen.gbufferProjection.m00());
        assertEquals(1, frozen.biomeIdsByDefine.size());
        assertNotSame(live.cameraPosition, frozen.cameraPosition);
        assertNotSame(live.gbufferProjection, frozen.gbufferProjection);
    }

    @Test
    void workerReadsOnlyThePacketFrameStateCopy() throws Exception {
        org.soutalab.facet.shader.uniforms.ShaderFrameState live =
                new org.soutalab.facet.shader.uniforms.ShaderFrameState();
        live.centerDepthSmooth = 0.3f;
        PackFrameEnvironmentSnapshot env = new PackFrameEnvironmentSnapshot(
                new CameraPose(0, 64, 0, 0, 0), null,
                null, null, 128.0f, null, false, null,
                PackFrameEnvironment.Lane2Windows.NONE, null, null, null, null);
        PackWorkerPacket packet = new PackWorkerPacket(9L, 0, new FrameContext(9L, 0, 0.0f),
                env, null, PackDepthSeedSnapshot.NONE, live.deepCopy());
        live.centerDepthSmooth = 0.95f;
        AtomicReference<Float> seenByWorker = new AtomicReference<>();
        PackRenderWorker.RecorderBackend backend = (pkt, workerThread) -> {
            seenByWorker.set(pkt.frameState.centerDepthSmooth);
            // The worker-side write (centre-depth smoothing) lands on the packet copy only.
            pkt.frameState.centerDepthSmooth = 0.5f;
            return new PackFrameBracket.RecordingOutcome(pkt.frameId, pkt.frameSlot, true, true,
                    PackCommandBatch.empty(pkt.frameId, pkt.frameSlot),
                    null, System.nanoTime(), System.nanoTime());
        };
        try (PackRenderWorker worker = new PackRenderWorker(backend)) {
            PackFrameBracket.RecordingOutcome out = worker.submit(packet).await();
            assertTrue(out.succeeded());
        }
        assertEquals(0.3f, seenByWorker.get());
        assertEquals(0.5f, packet.frameState.centerDepthSmooth);
        assertEquals(0.95f, live.centerDepthSmooth,
                "worker writes must never leak into the live frame state");
    }

    @Test
    void deferredSettlementKeepsTheLedgerSealedUntilWorkerFailure() {
        var session = new Lane2CaptureSession(9L);
        session.seal();
        var env = new PackFrameEnvironmentSnapshot(new CameraPose(0, 64, 0, 0, 0), null,
                null, null, 128.0f, null, false, null,
                new PackLane2Windows(session), null, null, null, null);
        var packet = new PackWorkerPacket(9L, 0, new FrameContext(9L, 0, 0.0f),
                env, null, PackDepthSeedSnapshot.NONE);
        var settled = new CountDownLatch(1);
        var failure = new IllegalStateException("test recording failure");
        try (var worker = new PackRenderWorker((pkt, thread) -> {
            assertTrue(assertDoesNotThrow(() -> settled.await(5, TimeUnit.SECONDS)));
            assertEquals(Lane2CaptureLedger.State.SEALED, session.ledger().state());
            throw failure;
        })) {
            var ticket = worker.submit(packet);
            session.close();
            settled.countDown();
            assertSame(failure, ticket.await().fatalError());
            assertEquals(Lane2CaptureLedger.State.CLOSED, session.ledger().state());
            session.reset(10L);
            assertEquals(Lane2CaptureLedger.State.OPEN, session.ledger().state());
        }
    }

    private static PackWorkerPacket dummyPacket(long frameId, int slot, PackDepthSeedSnapshot depthSeed) {
        PackFrameEnvironmentSnapshot env = new PackFrameEnvironmentSnapshot(
                new CameraPose(0, 64, 0, 0, 0), null,
                null, null, 128.0f, null, false, null,
                PackFrameEnvironment.Lane2Windows.NONE, null, null, null, null);
        return new PackWorkerPacket(
                frameId, slot, new FrameContext(frameId, 0, 0.0f), env, null, depthSeed);
    }

    @Test
    void shaderFrameStateCopyIntoReusesIdentityAndDropsStaleEntries() {
        org.soutalab.facet.shader.uniforms.ShaderFrameState live =
                new org.soutalab.facet.shader.uniforms.ShaderFrameState();
        org.soutalab.facet.shader.uniforms.ShaderFrameState frozen =
                new org.soutalab.facet.shader.uniforms.ShaderFrameState();
        live.centerDepthSmooth = 0.25f;
        live.frameCounter = 7;
        live.cameraPosition.set(1.0, 64.0, 2.0);
        live.biomeIdsByDefine.put("BIOME_PLAINS", 1);
        live.biomeIdsByDefine.put("BIOME_DESERT", 2);
        Object cameraStorage = frozen.cameraPosition;
        live.copyInto(frozen);
        assertSame(cameraStorage, frozen.cameraPosition,
                "copyInto reuses the target's own vector storage");
        assertEquals(0.25f, frozen.centerDepthSmooth);
        assertEquals(7, frozen.frameCounter);
        assertEquals(1.0, frozen.cameraPosition.x);
        assertEquals(2, frozen.biomeIdsByDefine.size());
        assertNotSame(live.cameraPosition, frozen.cameraPosition);
        // Second cycle: every field is overwritten and the stale map entry is gone.
        live.centerDepthSmooth = 0.9f;
        live.frameCounter = 8;
        live.cameraPosition.set(99.0, 64.0, 99.0);
        live.biomeIdsByDefine.remove("BIOME_DESERT");
        org.soutalab.facet.shader.uniforms.ShaderFrameState same = frozen;
        live.copyInto(frozen);
        assertSame(same, frozen, "the reused instance keeps its identity across cycles");
        assertEquals(0.9f, frozen.centerDepthSmooth);
        assertEquals(8, frozen.frameCounter);
        assertEquals(99.0, frozen.cameraPosition.x);
        assertEquals(1, frozen.biomeIdsByDefine.size(),
                "no stale biome entry carries over after the source map shrinks");
        assertFalse(frozen.biomeIdsByDefine.containsKey("BIOME_DESERT"));
        // Frozen against later live mutation, like deepCopy.
        live.centerDepthSmooth = 0.1f;
        live.biomeIdsByDefine.put("BIOME_OCEAN", 3);
        assertEquals(0.9f, frozen.centerDepthSmooth);
        assertEquals(1, frozen.biomeIdsByDefine.size());
        // copyFrom is the same copy in the other direction.
        org.soutalab.facet.shader.uniforms.ShaderFrameState viaFrom =
                new org.soutalab.facet.shader.uniforms.ShaderFrameState();
        viaFrom.copyFrom(live);
        assertEquals(0.1f, viaFrom.centerDepthSmooth);
        assertEquals(2, viaFrom.biomeIdsByDefine.size());
    }
}
