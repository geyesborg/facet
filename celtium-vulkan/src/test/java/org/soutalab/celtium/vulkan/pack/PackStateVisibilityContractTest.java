package org.soutalab.celtium.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The user-visibility contract of the pack state machine (ledger R-135, ruling
 * Q-A section 7): a pack's failure must be visible to the user, not only to the
 * log. The machine's transitions reach registered user listeners through
 * {@link ShaderPackRuntime#addTransitionListener} - the forge side's chat
 * notification hangs on the terminal FAILED transition - and the machine
 * retains the last transition's reason for the shader pack screen. This test
 * pins the runtime half: forwarding happens for every transition, a FAILED
 * transition is delivered exactly once per activation (the machine fires only
 * on entry and FAILED is terminal), and a throwing listener cannot break the
 * forwarding - or the frame path behind it.
 */
class PackStateVisibilityContractTest {

    @TempDir
    Path shaderpacksRoot;

    private ShaderPackRuntime runtime() {
        return new ShaderPackRuntime(shaderpacksRoot);
    }

    /** Drives one activation to terminal FAILED through the seat-frame budget. */
    private static void driveToFailed(PackActivationMachine machine) {
        machine.activated("pack", 0L);
        machine.frameFailed(1L);
        pollUntilDue(machine);
        machine.frameFailed(2L);
        pollUntilDue(machine);
        machine.frameFailed(3L);
    }

    private static void pollUntilDue(PackActivationMachine machine) {
        for (int i = 0; i < 10_000; i++) {
            if (machine.frameAttemptDue(i)) {
                return;
            }
        }
        throw new AssertionError("the retry never became due");
    }

    @Test
    void registeredListenersSeeEveryTransition() {
        ShaderPackRuntime runtime = runtime();
        List<String> seen = new ArrayList<>();
        runtime.addTransitionListener((pack, from, to, reason, failures, frame) ->
                seen.add(from + "->" + to + ":" + reason));
        driveToFailed(runtime.activationMachine());
        // The second failure is BACKOFF->BACKOFF, which the machine does not fire
        // (fire() suppresses same-state transitions); the terminal entry fires once.
        assertEquals(List.of(
                "OFF->ACTIVE:activated",
                "ACTIVE->BACKOFF:frame_failed",
                "BACKOFF->FAILED:consecutive_failure_limit"), seen);
    }

    @Test
    void failedIsDeliveredExactlyOncePerActivation() {
        ShaderPackRuntime runtime = runtime();
        List<String> failedEvents = new ArrayList<>();
        runtime.addTransitionListener((pack, from, to, reason, failures, frame) -> {
            if (to == PackActivationMachine.State.FAILED) {
                failedEvents.add(reason);
            }
        });
        PackActivationMachine machine = runtime.activationMachine();
        driveToFailed(machine);
        // Polling a terminal state must not re-fire it (the chat would repeat).
        for (int i = 0; i < 100; i++) {
            machine.frameAttemptDue(i);
        }
        assertEquals(List.of("consecutive_failure_limit"), failedEvents,
                "one FAILED notification per failed activation");
        // A fresh activation that fails again is a new notification.
        driveToFailed(machine);
        assertEquals(2, failedEvents.size());
    }

    @Test
    void aThrowingListenerBreaksNeitherForwardingNorTheMachine() {
        ShaderPackRuntime runtime = runtime();
        List<String> seen = new ArrayList<>();
        runtime.addTransitionListener((pack, from, to, reason, failures, frame) -> {
            throw new IllegalStateException("broken notification seat");
        });
        runtime.addTransitionListener((pack, from, to, reason, failures, frame) ->
                seen.add(to.name()));
        driveToFailed(runtime.activationMachine());
        assertTrue(seen.contains("FAILED"),
                "the listener behind the broken one still receives the terminal transition");
        assertEquals(PackActivationMachine.State.FAILED, runtime.activationMachine().state());
    }
}
