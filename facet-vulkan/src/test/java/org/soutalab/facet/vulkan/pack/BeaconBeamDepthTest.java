package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.GameBlendState;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The beacon beam's core writes depth when the pack asks for it, its blended glow never does. */
class BeaconBeamDepthTest {

    private static final int GL_ONE = 1;
    private static final int GL_SRC_ALPHA = 0x302;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 0x303;
    private static final int GL_FUNC_ADD = 0x8006;

    private static int blend(boolean enabled) {
        return GameBlendState.pack(enabled, GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, GL_ONE, 0,
                GL_FUNC_ADD, GL_FUNC_ADD, 0xF);
    }

    @Test
    void onlyTheOpaqueCoreWritesDepth() {
        assertTrue(PackFrameExecutor.writesDepth("gbuffers_beaconbeam", true, blend(false)));
        assertFalse(PackFrameExecutor.writesDepth("gbuffers_beaconbeam", true, blend(true)));
        assertTrue(PackFrameExecutor.writesDepth("gbuffers_beaconbeam", true, GameBlendState.UNKNOWN));
    }

    @Test
    void aPackThatKeepsTheBeamOutOfDepthStaysThatWay() {
        assertFalse(PackFrameExecutor.writesDepth("gbuffers_beaconbeam", false, blend(false)));
        assertFalse(PackFrameExecutor.writesDepth("gbuffers_beaconbeam", false, blend(true)));
    }

    @Test
    void otherBlendedDrawsKeepTheirRule() {
        assertTrue(PackFrameExecutor.writesDepth("gbuffers_entities", true, blend(true)));
    }
}
