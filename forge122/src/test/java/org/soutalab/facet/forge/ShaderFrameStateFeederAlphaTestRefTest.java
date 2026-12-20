package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The packs' {@code alphaTestRef} reads the host's current fixed-function
 * alpha-test reference - the same value {@code Lane2ImmediateRecorder}
 * exposes to the GL-compat query router. The feed seat needs the lane-2
 * mirror of the running renderer, so this pins the assignment at the source
 * seam per AGENTS.md; the value path through the std140 block is pinned in
 * facet-vulkan's {@code PackUniformLayoutContractTest}.
 */
class ShaderFrameStateFeederAlphaTestRefTest {

    @Test
    void feedSeatReadsTheLane2MirrorAlphaReference() throws Exception {
        Path src = Paths.get("src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        if (!Files.exists(src)) {
            src = Paths.get("forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        }
        String body = new String(Files.readAllBytes(src));
        assertTrue(body.contains("Lane2StateMirror.current().alphaRef()"),
                "alphaTestRef comes from the lane-2 state mirror");
        assertTrue(body.contains("state.alphaTestRef ="),
                "the feed assigns state.alphaTestRef");
    }
}
