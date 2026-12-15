package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * S3 discrimination census for #1748 (lane facet-s3disc-1215).
 *
 * <p>The Wave 12 leg observed the vanilla Hi-Z pyramid built once in 4,200
 * frames. Static audit showed the gate ({@code VanillaHiZAdaptiveGate})
 * self-cycles on calls alone, so a freeze requires {@code shouldBuild()} not
 * being reached - but three seats on that path used to be silent: the
 * world-end seat's compound early return (built-already / pack executor /
 * pack window / exclusive capture), the FFRT replay dropping
 * {@code OP_PRE_HAND_HIZ} when the frame buffer is not recording, and
 * client-thread world-end entries while a deferred FFRT frame is active.
 * These counters make one leg able to name the seat.
 *
 * <p>The behavioural tests below execute the production seat and judge by
 * the counter state. The remaining assertions are source-shape checks,
 * used only because the seat's wiring itself is the contract there (the
 * FFRT replay drop and the recorder-side entry cannot be executed without
 * a live frame packet / GPU frame); each such assertion names the counter
 * it pins, and every counter must also be printed by
 * {@code BackendDiagnostics} or the leg cannot read it.
 */
class HiZSilentSeatCensusContractTest {

    @Test
    void worldEndSeatCountsBuiltAlreadyReturn() {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        coordinator.vanillaHiZBuiltThisFrame = true;
        coordinator.facet$recordWorldPassHiZBuild();
        assertEquals(1, coordinator.worldEndHiZSilentBuiltAlready);
        assertEquals(0, coordinator.worldEndHiZSilentPackWindow);
    }

    @Test
    void worldEndSeatCountsPackWindowReturn() throws Exception {
        FrameCoordinator coordinator = new FrameCoordinator(null, null);
        // packWindowOpen is private with no test seam; set it reflectively so
        // the production seat itself is what gets executed and judged.
        var field = FrameCoordinator.class.getDeclaredField("packWindowOpen");
        field.setAccessible(true);
        field.setBoolean(coordinator, true);
        coordinator.facet$recordWorldPassHiZBuild();
        assertEquals(1, coordinator.worldEndHiZSilentPackWindow);
        assertEquals(0, coordinator.worldEndHiZSilentBuiltAlready);
    }

    private static final String[] COUNTERS = {
            "worldEndHiZSilentBuiltAlready",
            "worldEndHiZSilentPackExecutor",
            "worldEndHiZSilentPackWindow",
            "worldEndHiZSilentExclusiveCapture",
            "preHandHiZReplayDrops",
            "worldEndHiZClientCallsDuringDeferred",
    };

    @Test
    void everySilentSeatCounterIsIncrementedAndPrinted() throws IOException {
        String coordinator = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java");
        String recorder = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/Lane2ImmediateRecorder.java");
        String diagnostics = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/BackendDiagnostics.java");
        String seats = coordinator + recorder;
        for (String counter : COUNTERS) {
            assertTrue(seats.contains(counter + "++"),
                    counter + " must be incremented at its seat");
            assertTrue(diagnostics.contains("frame." + counter),
                    counter + " must be printed by BackendDiagnostics");
        }
    }

    @Test
    void worldEndSilentReturnKeepsOriginalPriorityOrder() throws IOException {
        String coordinator = read(
                "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/FrameCoordinator.java");
        int start = coordinator.indexOf("void facet$recordWorldPassHiZBuild()");
        assertTrue(start >= 0, "facet$recordWorldPassHiZBuild() must exist");
        String window = coordinator.substring(start,
                Math.min(coordinator.length(), start + 2600));
        int built = window.indexOf("worldEndHiZSilentBuiltAlready++");
        int packExecutor = window.indexOf("worldEndHiZSilentPackExecutor++");
        int packWindow = window.indexOf("worldEndHiZSilentPackWindow++");
        int exclusive = window.indexOf("worldEndHiZSilentExclusiveCapture++");
        assertTrue(built >= 0 && packExecutor > built && packWindow > packExecutor
                        && exclusive > packWindow,
                "the split silent return must count in the original compound order");
    }

    private static String read(String repoRelative) throws IOException {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return new String(Files.readAllBytes(direct), StandardCharsets.UTF_8);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        return new String(Files.readAllBytes(fromModule), StandardCharsets.UTF_8);
    }
}
