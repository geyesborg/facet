package org.soutalab.facet.vulkan.pack;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.vulkan.VkCommandBuffer;
import org.soutalab.facet.shader.compiler.CompiledShaderPack;
import org.soutalab.facet.vulkan.TestInstances;
import org.soutalab.facet.vulkan.VulkanContext;

/**
 * A readback in the middle of the world pass (a mod's screenshot from RenderWorldLastEvent) submits the
 * open frame buffer early. The pack cannot finish on it, but it did not fail either: the attempt is held
 * until the pass ends and then dropped, while a pass that never ends is still charged.
 */
class PackEarlySubmitAttemptTest {

    @TempDir
    Path shaderpacksRoot;

    private ShaderPackRuntime runtime;
    private PackActivationMachine machine;
    private final CountingSink sink = new CountingSink();

    private static final class CountingSink implements PackFrameSink {
        private int recordingsBegun;

        @Override
        public boolean promote(long frameId) {
            return true;
        }

        @Override
        public void closePackWindow() {
        }

        @Override
        public boolean beginPackRecording(long frameId) {
            recordingsBegun++;
            return false;
        }
    }

    private void setCompiledPack(CompiledShaderPack pack) throws ReflectiveOperationException {
        Field compiled = ShaderPackRuntime.class.getDeclaredField("compiledPack");
        compiled.setAccessible(true);
        compiled.set(runtime, pack);
    }

    @BeforeEach
    void activatePack() throws ReflectiveOperationException {
        runtime = new ShaderPackRuntime(shaderpacksRoot);
        machine = runtime.activationMachine();
        machine.activated("pack", 0L);
        // An empty shell, set after the activation: the ACTIVE transition reads the pack's directives.
        setCompiledPack(TestInstances.allocate(CompiledShaderPack.class));
    }

    @AfterEach
    void closeSeat() throws ReflectiveOperationException {
        ShaderPackRuntime.setEarlyPassFinisher(null);
        ShaderPackRuntime.endNativeFrame(ShaderPackRuntime.SeatCloseReason.BOUNDARY);
        ShaderPackRuntime.endPackWindow();
        setCompiledPack(null);
        machine.cleared(0L);
    }

    private void openSeat(long frame) throws ReflectiveOperationException {
        ShaderPackRuntime.beginNativeFrame(TestInstances.allocate(VulkanContext.class),
                TestInstances.allocate(VkCommandBuffer.class), null, context -> null, frame, 0, sink);
    }

    /** What the recorder does when something reads the picture back mid-frame. */
    private static void submitEarly() {
        ShaderPackRuntime.finishPassBeforeEarlySubmit();
        ShaderPackRuntime.holdAttemptForEarlySubmit();
        ShaderPackRuntime.endNativeFrame(ShaderPackRuntime.SeatCloseReason.BOUNDARY);
    }

    private static PackFrameEnvironment environment() {
        return (PackFrameEnvironment) Proxy.newProxyInstance(PackFrameEnvironment.class.getClassLoader(),
                new Class<?>[]{PackFrameEnvironment.class}, (proxy, method, args) -> {
                    throw new AssertionError("no pack frame may read the environment: " + method);
                });
    }

    private void assertUncharged(String message) {
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state(), message);
        assertEquals(0, machine.frameFailures(), message);
    }

    @Test
    void aReadbackInsideTheWorldPassNeverSwitchesThePackOff() throws ReflectiveOperationException {
        for (long frame = 1L; frame <= 20L; frame++) {
            openSeat(frame);
            runtime.beginSeatedCapture();
            assertTrue(machine.attemptOutstanding(), "every pass still attempts the pack");
            submitEarly();
            ShaderPackRuntime.endPackWindow();
            ShaderPackRuntime.endNativeFrame(ShaderPackRuntime.SeatCloseReason.BOUNDARY);
            assertUncharged("a mid-pass readback is no pack failure");
        }
    }

    @Test
    void aReopenedSeatDoesNotAttemptThePackForTheRestOfThePass() throws ReflectiveOperationException {
        openSeat(1L);
        runtime.beginSeatedCapture();
        submitEarly();
        openSeat(1L);
        assertFalse(runtime.finishSeatedCapture(null, environment()));
        ShaderPackRuntime.endPackWindow();
        assertEquals(0, sink.recordingsBegun, "the capture went with the first buffer");
        assertUncharged("the reopened rest of the pass is no attempt");

        openSeat(2L);
        runtime.beginSeatedCapture();
        assertTrue(machine.attemptOutstanding(), "the next pass attempts the pack again");
    }

    @Test
    void aSecondReadbackInTheSamePassChangesNothing() throws ReflectiveOperationException {
        openSeat(1L);
        runtime.beginSeatedCapture();
        submitEarly();
        openSeat(1L);
        submitEarly();
        ShaderPackRuntime.endPackWindow();
        assertUncharged("two readbacks in one pass are still no failure");
    }

    @Test
    void aPassThatDiesAfterAReadbackIsChargedWhenTheNextOneStarts() throws ReflectiveOperationException {
        openSeat(1L);
        runtime.beginSeatedCapture();
        submitEarly();
        // The pass never reaches its end.
        openSeat(2L);
        runtime.beginSeatedCapture();
        assertEquals(1, machine.frameFailures());
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
    }

    @Test
    void aPassThatDiesWithoutAReadbackIsStillCharged() throws ReflectiveOperationException {
        openSeat(1L);
        runtime.beginSeatedCapture();
        ShaderPackRuntime.endNativeFrame(ShaderPackRuntime.SeatCloseReason.BOUNDARY);
        assertEquals(1, machine.frameFailures());
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
    }

    @Test
    void aHeldRetryIsGrantedAgainOnTheNextPass() throws ReflectiveOperationException {
        setCompiledPack(null);
        machine.frameFailed(0L);
        long frame = 1L;
        while (frame < 1_000L && !machine.frameAttemptDue(frame)) {
            frame++;
        }
        assertTrue(machine.attemptOutstanding());
        machine.holdAttempt();
        assertFalse(machine.frameAttemptDue(frame), "nothing is due while the attempt is held");
        machine.dropHeldAttempt();
        assertEquals(1, machine.frameFailures(), "the held retry is not charged");
        assertTrue(machine.frameAttemptDue(frame + 1L), "BACKOFF does not wait again for it");
        machine.frameSucceeded(frame + 1L);
        assertEquals(PackActivationMachine.State.ACTIVE, machine.state());
    }

    /** Counts the early finishes and settles the attempt the way a recorded pack frame does. */
    private int[] recordingFinisher() {
        int[] runs = {0};
        ShaderPackRuntime.setEarlyPassFinisher(() -> {
            runs[0]++;
            assertTrue(ShaderPackRuntime.nativeFrameOpen(), "the pack records into the buffer that is still open");
            machine.frameSucceeded(ShaderPackRuntime.seatFrameId());
            runtime.closePassAfterEarlyFinish();
        });
        return runs;
    }

    @Test
    void aReadbackInsideTheWorldPassFinishesThePackFrameOnceBeforeTheSubmit() throws ReflectiveOperationException {
        int[] runs = recordingFinisher();
        for (int frame = 1; frame <= 3; frame++) {
            openSeat(frame);
            runtime.beginSeatedCapture();
            assertTrue(machine.attemptOutstanding());
            submitEarly();
            // The rest of the pass: a second readback, and the pass' own end on a reopened buffer.
            openSeat(frame);
            submitEarly();
            openSeat(frame);
            assertFalse(runtime.finishSeatedCapture(null, environment()), "the pack is recorded once a pass");
            ShaderPackRuntime.endPackWindow();
            assertEquals(frame, runs[0]);
            assertEquals(0, sink.recordingsBegun);
            assertUncharged("a frame finished early is a good frame");
        }
    }

    @Test
    void anEarlyFinishThatDoesNotRecordIsCharged() throws ReflectiveOperationException {
        ShaderPackRuntime.setEarlyPassFinisher(() -> runtime.closePassAfterEarlyFinish());
        openSeat(1L);
        runtime.beginSeatedCapture();
        submitEarly();
        assertEquals(1, machine.frameFailures());
        assertEquals(PackActivationMachine.State.BACKOFF, machine.state());
    }

    @Test
    void nothingIsFinishedOutsideAPassOrFromAnotherThread() throws Exception {
        int[] runs = recordingFinisher();
        submitEarly();
        openSeat(1L);
        submitEarly();
        openSeat(1L);
        runtime.beginSeatedCapture();
        Thread other = new Thread(ShaderPackRuntime::finishPassBeforeEarlySubmit);
        other.start();
        other.join();
        assertEquals(0, runs[0]);
        // A submit made while the pack frame itself is being recorded must not start it again.
        runtime.finishSeatedCapture(null, environment());
        ShaderPackRuntime.finishPassBeforeEarlySubmit();
        assertEquals(0, runs[0]);
    }

    private static String source(String file) throws IOException {
        Path path = Files.exists(Paths.get(file)) ? Paths.get(file) : Paths.get("..").resolve(file);
        return Files.readString(path);
    }

    /** The recorder needs a device, so its call order is pinned in the source. */
    @Test
    void theEarlySubmitHoldsTheAttemptBeforeItClosesTheSeat() throws IOException {
        String source = source("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        int method = source.indexOf("boolean queueOpenFrameBuffer()");
        int hold = source.indexOf("ShaderPackRuntime.holdAttemptForEarlySubmit();", method);
        int close = source.indexOf("ShaderPackRuntime.endNativeFrame(", method);
        assertTrue(method >= 0 && hold > method && close > hold);
        int passClosed = source.indexOf("facet$endOpenRendering();", method);
        int finished = source.indexOf("ShaderPackRuntime.finishPassBeforeEarlySubmit();", method);
        int ended = source.indexOf("this.frame.facet$finishFrameBuffer();", method);
        assertTrue(passClosed > method && finished > passClosed && ended > finished && hold > ended,
                "the pack finishes outside a render pass and before the buffer ends");
    }
}
