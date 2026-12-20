package org.soutalab.facet.forge;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.uniforms.ShaderFrameState;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Iris-exclusive outlined-block pair: {@code currentSelectedBlockId} is
 * the crosshair block's id through the active pack's block.properties (0
 * when unmapped or untargeted), {@code currentSelectedBlockPos} its
 * player-space center (all -256 with no target). The pure apply/clear steps
 * execute here; the MC-bound hit-scan seat inside {@code fillSelectedBlock}
 * is pinned at the source seam per AGENTS.md.
 */
class ShaderFrameStateFeederSelectedBlockTest {

    @Test
    void applyWritesThePlayerSpaceCenter() {
        ShaderFrameState state = new ShaderFrameState();
        state.cameraPosition.set(100.0, 64.0, -200.0);
        ShaderFrameStateFeeder.applySelectedBlock(state, 42, 105.5, 63.5, -199.5);
        assertEquals(42, state.currentSelectedBlockId);
        assertEquals(5.5f, state.currentSelectedBlockPos.x, 1e-6f);
        assertEquals(-0.5f, state.currentSelectedBlockPos.y, 1e-6f);
        assertEquals(0.5f, state.currentSelectedBlockPos.z, 1e-6f);
    }

    @Test
    void clearRestoresTheIrisEmptyContract() {
        ShaderFrameState state = new ShaderFrameState();
        state.currentSelectedBlockId = 7;
        state.currentSelectedBlockPos.set(1, 2, 3);
        ShaderFrameStateFeeder.clearSelectedBlock(state);
        assertEquals(0, state.currentSelectedBlockId);
        assertEquals(-256.0f, state.currentSelectedBlockPos.x, 1e-6f);
        assertEquals(-256.0f, state.currentSelectedBlockPos.y, 1e-6f);
        assertEquals(-256.0f, state.currentSelectedBlockPos.z, 1e-6f);
    }

    @Test
    void feedSeatResolvesThroughPackBlockSettings() throws Exception {
        Path src = Paths.get("src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        if (!Files.exists(src)) {
            src = Paths.get("forge122/src/main/java/org/soutalab/facet/forge/ShaderFrameStateFeeder.java");
        }
        String body = new String(Files.readAllBytes(src));
        int seat = body.indexOf("private static void fillSelectedBlock");
        assertTrue(seat >= 0, "fillSelectedBlock present");
        String fn = body.substring(seat, body.indexOf("static void clearSelectedBlock"));
        assertTrue(fn.contains("mc.objectMouseOver"), "reads the crosshair hit");
        assertTrue(fn.contains("RayTraceResult.Type.BLOCK"), "gates on a block hit");
        assertTrue(fn.contains("packBlockSettings()"), "resolves through the pack block settings");
        assertTrue(fn.contains("resolveBlockId"), "uses the pack's block id map");
        assertTrue(fn.contains("resolved = 0"), "unmapped resolves to Iris' 0, not -1");
        assertTrue(body.contains("fillSelectedBlock(mc, world, state)"),
                "the fill calls the seat after the camera is final");
    }
}
