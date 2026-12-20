package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Iris-exclusive {@code isElytraFlying} uniform reads the player's own
 * elytra flag - not the {@code isFlying} union (creative flight OR elytra OR
 * spectator) that also feeds it. The feed seat needs a live player, so this
 * pins the assignment at the source seam per AGENTS.md; the value path
 * through the std140 block is pinned in facet-vulkan's
 * {@code PackUniformLayoutContractTest}.
 */
class ShaderFrameStateFeederElytraTest {

    @Test
    void feedSeatAssignsTheRawElytraFlag() throws Exception {
        Path src = Paths.get("src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        if (!Files.exists(src)) {
            src = Paths.get("forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        }
        String body = new String(Files.readAllBytes(src));
        assertTrue(body.contains("state.isElytraFlying = mc.player.isElytraFlying()"),
                "the feed assigns the raw elytra flag, not the isFlying union");
    }
}
