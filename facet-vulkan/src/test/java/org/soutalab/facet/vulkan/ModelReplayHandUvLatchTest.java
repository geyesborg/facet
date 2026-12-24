package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The hand-UV census's arming switch is latched (perf seat 42 under #1822):
 * {@code ModelReplay.facet$noteHandUv} runs on every hand-section model mesh
 * enqueue, so the launch-time {@code facet.vulkan.textureDiagnostics} probes
 * token must resolve once into a static-final latch instead of a synchronized
 * {@code System.getProperty} lookup, the cached-token-map comparison and the
 * switch parse per call, flag off and the 64-line budget spent included. Same
 * shape as {@code VulkanImmediateItemRecordsPipeline.ITEM_BIND_DIAGNOSTICS},
 * whose sibling census already latches this exact probe while the hand-UV
 * seat kept re-reading it.
 */
class ModelReplayHandUvLatchTest {

    @Test
    void textureDiagnosticsArmingIsLatchedOnceNotReReadPerHandDraw() throws Exception {
        Field latch = ModelReplay.class.getDeclaredField("TEXTURE_DIAGNOSTICS_ARMED");
        int modifiers = latch.getModifiers();
        assertTrue(Modifier.isStatic(modifiers), "TEXTURE_DIAGNOSTICS_ARMED must be static");
        assertTrue(Modifier.isFinal(modifiers), "TEXTURE_DIAGNOSTICS_ARMED must be final");
        latch.setAccessible(true);
        // The latch holds exactly the answer the old per-call read resolved:
        // the token is a launch-time -Dfacet.debug.probes switch, so nothing
        // in a run can legitimately change it between class init and a
        // hand-section model draw.
        assertEquals(FacetDebugFlags.probeBool("facet.vulkan.textureDiagnostics"),
                latch.getBoolean(null),
                "the latch must hold the arming value probeBool resolves for the token");
    }
}
