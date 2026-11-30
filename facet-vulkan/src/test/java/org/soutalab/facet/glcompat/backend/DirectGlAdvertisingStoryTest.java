package org.soutalab.facet.glcompat.backend;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.capture.GlContextTerms;
import org.soutalab.facet.vulkan.ClipControlState;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The single-story rule on the tracker's surface (GL45 advertising disposition, 2026-11-30):
 * the state tracker's string and integer answers read the one context terms and the one clip
 * control ledger, so the surface that used to answer "4.6 (Compatibility Profile)
 * Mesa-compatible" / "4.60" now tells the same story as every other surface.
 */
class DirectGlAdvertisingStoryTest {

    @AfterEach
    void reset() {
        // The terms need no reset here (their reset is package-private to the capture tests):
        // the floor and the core terms tell the same 3.3 story, so these assertions hold
        // whether or not another test latched the terms first.
        ClipControlState.current().resetForTest();
    }

    @Test
    void trackerVersionAnswersComeFromTheTerms() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        assertEquals(GlContextTerms.versionString(), tracker.getString(0x1F02)); // GL_VERSION
        assertEquals("3.3.0 Facet", tracker.getString(0x1F02));
        assertEquals(GlContextTerms.current().glslVersionString(),
                tracker.getString(0x8B8C)); // GL_SHADING_LANGUAGE_VERSION
        assertEquals("3.30", tracker.getString(0x8B8C));
    }

    @Test
    void trackerClipAnswersComeFromTheLedger() {
        DirectGlStateTracker tracker = new DirectGlStateTracker(new DirectGlRuntime());
        assertEquals(ClipControlState.LOWER_LEFT, tracker.getInteger(0x935C)); // GL_CLIP_ORIGIN
        assertEquals(ClipControlState.NEGATIVE_ONE_TO_ONE, tracker.getInteger(0x935D)); // GL_CLIP_DEPTH_MODE
        ClipControlState.current().clipControl(ClipControlState.LOWER_LEFT, ClipControlState.ZERO_TO_ONE);
        assertEquals(ClipControlState.ZERO_TO_ONE, tracker.getInteger(0x935D));
    }
}
