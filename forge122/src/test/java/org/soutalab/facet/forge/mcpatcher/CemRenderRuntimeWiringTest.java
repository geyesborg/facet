package org.soutalab.facet.forge.mcpatcher;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Feeder contract for {@link CemRenderRuntime} (issue #2154).
 * <p>
 * Structural-pin label (AGENTS.md, issue #451): the feeder seat is game-bound
 * (a live {@code EntityLivingBase} in the render mixin), so the entity-state
 * wiring stays pinned at the source seam, explicitly. Expression evaluation
 * of these params is executed in {@code CemG5ContractTest}.
 * {@code partial_ticks} is deliberately not fed yet (seat question in #2154).
 */
class CemRenderRuntimeWiringTest {

    @Test
    void entityStateParamsAreFedFromTheEntity() throws Exception {
        String runtime = readSource(
                "org/soutalab/facet/forge/mcpatcher/CemRenderRuntime.java");
        assertTrue(runtime.contains(".idleTime(entity.getIdleTime())"),
                "idle_time must be fed from entity.getIdleTime()");
        assertTrue(runtime.contains(".moveForward(entity.moveForward)"),
                "move_forward must be fed from entity.moveForward");
        assertTrue(runtime.contains(".moveStrafing(entity.moveStrafing)"),
                "move_strafing must be fed from entity.moveStrafing");
        assertTrue(runtime.contains(".isInLava(entity.isInLava())"),
                "is_in_lava must be fed from entity.isInLava()");
        assertTrue(runtime.contains(".isRidden(entity.isBeingRidden())"),
                "is_ridden must be fed from entity.isBeingRidden()");
        assertTrue(runtime.contains(".isWet(entity.isWet())"),
                "is_wet must be fed from entity.isWet()");
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../forge122/src/main/java").resolve(relPath),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return Files.readString(p).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source file not found: " + relPath);
    }
}
