/*
 * Built-in shader pack engine for Facet (LGPL-3.0).
 */
package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.lwjgl.vulkan.VkDevice;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrameContext;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Deferred worker outcome contract: promotion, capture settlement and activation
 * accounting wait for the actual worker outcome. Success promotes and settles once;
 * failed, mismatched or empty outcomes settle failure/backoff and never promote; an
 * unresolved ticket still owns its slot's frozen frame state; and a pending failure is
 * never lost across a deactivation or a synchronous frame.
 */
class PackDeferredWorkerPromoteOrderTest {

    @TempDir
    Path shaderpacksRoot;

    private static VkCommandBuffer dummy(long handle) throws Exception {
        return new VkCommandBuffer(handle, TestInstances.allocate(VkDevice.class));
    }

    private static PackFrameEnvironmentSnapshot environment() {
        return new PackFrameEnvironmentSnapshot(
                new CameraPose(0, 64, 0, 0, 0), null,
                null, null, 128.0f, null, false, null,
                PackFrameEnvironment.Lane2Windows.NONE, null, null, null, null);
    }

    private static PackActivationMachine activeMachine(ShaderPackRuntime runtime) {
        PackActivationMachine machine = runtime.activationMachine();
        machine.activated("test-pack", 0L);
        return machine;
    }

    private static PackFrameBracket.PreparedSeat prepared(long frameId, int frameSlot) {
        return new PackFrameBracket.PreparedSeat(
                frameId, frameSlot, true, true, null,
                new Lane2CaptureSession(frameId), PackDepthSeedSnapshot.NONE);
    }

    private static PackFrameBracket.RecordingOutcome outcome(long frameId, int frameSlot,
                                                             PackCommandBatch batch,
                                                             Throwable fatalError) {
        return new PackFrameBracket.RecordingOutcome(
                frameId, frameSlot, fatalError == null, fatalError == null,
                batch, fatalError, 10L, 20L);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = ShaderPackRuntime.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static Object invoke(ShaderPackRuntime runtime, String name, Class<?>[] types,
                                 Object... args) throws Exception {
        Method method = ShaderPackRuntime.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method.invoke(runtime, args);
    }

    private static final class StubSink implements PackFrameSink {
        final List<String> events = new ArrayList<>();
        Supplier<List<VkCommandBuffer>> lastResolver;
        boolean supportsDeferred = true;
        boolean acceptsDeferred = true;

        @Override
        public boolean supportsDeferredPackBatch() {
            return supportsDeferred;
        }

        @Override
        public boolean submitDeferredPackBatch(
                Supplier<List<VkCommandBuffer>> batchResolver) {
            events.add("defer");
            lastResolver = batchResolver;
            return acceptsDeferred;
        }

        @Override
        public void endPackRecording() {
            events.add("end");
        }

        @Override
        public boolean submitExternalBatch(List<VkCommandBuffer> primaryBuffers) {
            events.add("submitExternal:" + primaryBuffers.size());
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
        }
    }

    @Test
    void deferredSuccessPromotesAndSettlesOnceFromBackoff() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameFailed(0L));
        long frameId = 1L;
        while (!machine.frameAttemptDue(frameId)) {
            frameId++;
        }
        assertTrue(machine.attemptOutstanding());
        StubSink sink = new StubSink();
        VkCommandBuffer buffer = dummy(11L);
        PackCommandBatch batch = PackCommandBatch.single(frameId, 1, buffer);
        PackFrameBracket.PreparedSeat prepared = prepared(frameId, 1);

        boolean ok = runtime.completeDeferredPackFrame(
                prepared, outcome(frameId, 1, batch, null), sink);

        assertTrue(ok);
        assertEquals(List.of("defer", "end", "settle:" + frameId + ":true",
                "promote:" + frameId), sink.events);
        assertNotNull(sink.lastResolver);
        assertEquals(List.of(buffer), sink.lastResolver.get());
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state());
        assertEquals("retry_succeeded", machine.lastTransitionReason());
        assertFalse(machine.attemptOutstanding());
        assertEquals(1, machine.frameFailures(), "only the earlier failure is counted");
    }

    @Test
    void deferredSuccessFallsBackToExternalBatchWhenSinkRefusesDeferral() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(14L));
        StubSink sink = new StubSink();
        sink.acceptsDeferred = false;
        VkCommandBuffer buffer = dummy(31L);

        boolean ok = runtime.completeDeferredPackFrame(prepared(14L, 0),
                outcome(14L, 0, PackCommandBatch.single(14L, 0, buffer), null), sink);

        assertTrue(ok);
        assertEquals(List.of("defer", "submitExternal:1", "end", "settle:14:true",
                "promote:14"), sink.events);
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state());
        assertFalse(machine.attemptOutstanding());
    }

    @Test
    void deferredFatalFailureSettlesBackoffAndNeverPromotes() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(10L));
        StubSink sink = new StubSink();
        PackFrameBracket.RecordingOutcome failed = outcome(10L, 0,
                PackCommandBatch.empty(10L, 0), new IllegalStateException("worker failed"));

        boolean ok = runtime.completeDeferredPackFrame(prepared(10L, 0), failed, sink);

        assertFalse(ok);
        assertEquals(List.of("end", "settle:10:false"), sink.events);
        assertTrue(sink.events.stream().noneMatch(event -> event.startsWith("promote")));
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
        assertEquals(1, machine.frameFailures());
        assertFalse(machine.attemptOutstanding());
    }

    @Test
    void deferredEmptyOutcomeSettlesBackoffAndNeverPromotes() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(12L));
        StubSink sink = new StubSink();
        PackFrameBracket.RecordingOutcome empty = outcome(12L, 0,
                PackCommandBatch.empty(12L, 0), null);

        boolean ok = runtime.completeDeferredPackFrame(prepared(12L, 0), empty, sink);

        assertFalse(ok);
        assertEquals(List.of("end", "settle:12:false"), sink.events);
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
        assertEquals(1, machine.frameFailures());
        assertFalse(machine.attemptOutstanding());
    }

    @Test
    void deferredMismatchedOutcomeSettlesBackoffAndNeverPromotes() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(13L));
        StubSink sink = new StubSink();
        PackCommandBatch otherBatch = PackCommandBatch.single(99L, 0, dummy(21L));
        PackFrameBracket.RecordingOutcome mismatched = outcome(99L, 0, otherBatch, null);

        boolean ok = runtime.completeDeferredPackFrame(prepared(13L, 0), mismatched, sink);

        assertFalse(ok);
        assertEquals(List.of("end", "settle:13:false"), sink.events);
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
        assertEquals(1, machine.frameFailures());
    }

    @Test
    void deferredFailureIsAppliedBeforeTheNextSynchronousFrame() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(20L));
        StubSink sink = new StubSink();
        assertFalse(runtime.completeDeferredPackFrame(prepared(20L, 0),
                outcome(20L, 0, PackCommandBatch.empty(20L, 0),
                        new IllegalStateException("worker failed")), sink));
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());

        int[] factoryCalls = {0};
        boolean recorded = runtime.onFrame(null, null, null, null, context -> {
            factoryCalls[0]++;
            return null;
        }, 21L, 0);

        assertFalse(recorded);
        assertEquals(0, factoryCalls[0],
                "a synchronous next frame must see the settled BACKOFF, not a lost failure");
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
        assertEquals(1, machine.frameFailures());
    }

    @Test
    void unresolvedWorkerTicketOwnsItsSlotFrozenState() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        ShaderFrameState frozen = (ShaderFrameState) invoke(
                runtime, "frozenFrameState", new Class<?>[] {int.class}, 0);
        frozen.centerDepthSmooth = 0.25f;
        PackWorkerPacket packet = new PackWorkerPacket(9L, 0, new FrameContext(9L, 0, 0.0f),
                environment(), null, PackDepthSeedSnapshot.NONE, frozen);
        PackRenderWorker.Ticket ticket = new PackRenderWorker.Ticket(packet);
        Field owners = ShaderPackRuntime.class.getDeclaredField("frozenStateOwnerTickets");
        owners.setAccessible(true);
        Array.set(owners.get(runtime), 0, ticket);

        CountDownLatch nextFrameTrying = new CountDownLatch(1);
        CountDownLatch nextFrameDone = new CountDownLatch(1);
        AtomicReference<ShaderFrameState> nextFrozen = new AtomicReference<>();
        Thread nextFrame = new Thread(() -> {
            nextFrameTrying.countDown();
            try {
                ShaderFrameState state = (ShaderFrameState) invoke(runtime,
                        "frozenFrameState", new Class<?>[] {int.class}, 0);
                state.centerDepthSmooth = 0.9f;
                nextFrozen.set(state);
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                nextFrameDone.countDown();
            }
        }, "next-pack-frame");
        nextFrame.start();
        assertTrue(nextFrameTrying.await(2, TimeUnit.SECONDS));
        assertFalse(nextFrameDone.await(150, TimeUnit.MILLISECONDS),
                "the next frame must not overwrite the slot state while the worker owns it");

        // The worker's read happens while its ticket is still unresolved.
        float workerSaw = packet.frameState.centerDepthSmooth;
        ticket.complete(outcome(9L, 0,
                PackCommandBatch.empty(9L, 0), null));

        assertTrue(nextFrameDone.await(2, TimeUnit.SECONDS));
        nextFrame.join();
        assertEquals(0.25f, workerSaw, 0.0001f,
                "the worker must read the packet's state before the next frame copies over it");
        assertSame(frozen, nextFrozen.get());
        assertEquals(0.9f, nextFrozen.get().centerDepthSmooth);
    }

    @Test
    void deactivateDrainsPendingFailureBeforeClearingTheMachine() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        assertTrue(machine.frameAttemptDue(30L));
        StubSink sink = new StubSink();
        PackRenderWorker.Ticket ticket = new PackRenderWorker.Ticket(new PackWorkerPacket(
                30L, 0, new FrameContext(30L, 0, 0.0f),
                environment(), null, PackDepthSeedSnapshot.NONE));
        ticket.complete(outcome(30L, 0, PackCommandBatch.empty(30L, 0),
                new IllegalStateException("pending worker failure")));
        setField(runtime, "pendingPackTicket", ticket);
        setField(runtime, "pendingPreparedSeat", prepared(30L, 0));
        setField(runtime, "pendingPackSink", sink);
        setField(runtime, "pendingPackMainStartNanos", System.nanoTime());

        runtime.deactivate();

        assertEquals(PackActivationMachine.State.OFF, machine.state(),
                "the pending failure must not drive the OFF machine to BACKOFF/FAILED");
        assertNull(machine.selectedName());
        assertFalse(machine.attemptOutstanding());
        assertEquals(1, machine.frameFailures(),
                "the failure belonged to the ended activation, settled before the clear");
        assertEquals(List.of("end", "settle:30:false"), sink.events);

        // A fresh activation starts with a fresh budget and is not poisoned by the old frame.
        machine.activated("new-pack", 31L);
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state());
        assertEquals(0, machine.cumulativeFailures());
        StubSink freshSink = new StubSink();
        VkCommandBuffer buffer = dummy(33L);
        boolean ok = runtime.completeDeferredPackFrame(prepared(32L, 1),
                outcome(32L, 1, PackCommandBatch.single(32L, 1, buffer), null), freshSink);
        assertTrue(ok, "the new activation's first deferred frame is unaffected");
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state());
        assertEquals(0, machine.cumulativeFailures());
    }

    @Test
    void drainOnAnOffMachineSkipsMachineAccounting() throws Exception {
        ShaderPackRuntime runtime = new ShaderPackRuntime(shaderpacksRoot);
        PackActivationMachine machine = activeMachine(runtime);
        machine.cleared(0L);
        StubSink sink = new StubSink();
        PackRenderWorker.Ticket ticket = new PackRenderWorker.Ticket(new PackWorkerPacket(
                40L, 0, new FrameContext(40L, 0, 0.0f),
                environment(), null, PackDepthSeedSnapshot.NONE));
        ticket.complete(outcome(40L, 0, PackCommandBatch.empty(40L, 0),
                new IllegalStateException("worker failure after deactivate")));
        setField(runtime, "pendingPackTicket", ticket);
        setField(runtime, "pendingPreparedSeat", prepared(40L, 0));
        setField(runtime, "pendingPackSink", sink);
        setField(runtime, "pendingPackMainStartNanos", System.nanoTime());

        runtime.deactivate();

        assertEquals(PackActivationMachine.State.OFF, machine.state());
        assertNull(machine.selectedName());
        assertEquals(0, machine.frameFailures());
        assertEquals(0, machine.retries());
        assertEquals(0, machine.failedTerminal());
        assertEquals(List.of("end", "settle:40:false"), sink.events);
    }
}
