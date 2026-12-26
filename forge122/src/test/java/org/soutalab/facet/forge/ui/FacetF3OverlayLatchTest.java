package org.soutalab.facet.forge.ui;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.FacetDebugFlags;

import java.lang.reflect.Field;
import java.lang.reflect.Modifier;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The F3 overlay's launch-property presence checks are latched (perf seat 43
 * under #1822): {@code fullSummary()} runs on every F3 frame and
 * {@code sectionRefreshFrames()} on every cached-section check, and both
 * re-asked whether the launch line named their property - a synchronized
 * {@code System.getProperty} lookup, plus the cached-token-map comparison
 * for the probes token - per call, even though the values themselves
 * ({@code FULL_SUMMARY}, {@code SECTION_REFRESH_FRAMES}) already resolve
 * once at class init as launch-time seats. Presence is equally a
 * launch-time fact, so it latches beside them; the video-settings
 * overrides stay live and keep losing to a named launch property.
 */
class FacetF3OverlayLatchTest {

    @Test
    void launchPropertyPresenceIsLatchedOnceNotReReadPerF3Frame() throws Exception {
        Field fullSummary = FacetF3Overlay.class.getDeclaredField("FULL_SUMMARY_PROPERTY_PRESENT");
        Field sectionRefresh = FacetF3Overlay.class.getDeclaredField("SECTION_REFRESH_PROPERTY_PRESENT");
        for (Field latch : new Field[] {fullSummary, sectionRefresh}) {
            int modifiers = latch.getModifiers();
            assertTrue(Modifier.isStatic(modifiers), latch.getName() + " must be static");
            assertTrue(Modifier.isFinal(modifiers), latch.getName() + " must be final");
            latch.setAccessible(true);
        }
        // Each latch holds exactly the answer the old per-call read resolved:
        // both are launch-time -D switches, so nothing in a run can
        // legitimately change presence between class init and an F3 frame.
        assertEquals(System.getProperty("facet.f3.fullSummary") != null,
                fullSummary.getBoolean(null),
                "the latch must hold the direct property's launch-time presence");
        assertEquals(FacetDebugFlags.probeString("facet.f3.sectionRefreshFrames") != null,
                sectionRefresh.getBoolean(null),
                "the latch must hold the probes token's launch-time presence");
    }

    @Test
    void rendererLineIsCachedPerVersionAndMatchesTheOldFormat() {
        // Perf seat 298 under #1822: the F3 header was rebuilt with
        // String.format on every F3 frame even though its text only
        // depends on FacetMod.VERSION. It is now cached against the
        // version string's identity - not a static final, because this
        // class is touched (engine-settings push) before VERSION is
        // assigned in onConstruct, so class init would bake in "(null)".
        // The String.format it replaced is the oracle, null included.
        for (String version : new String[] {null, "", "1.2.3", "1.2.3"}) {
            String expected = String.format("%s%s Renderer (%s)",
                    com.mojang.realmsclient.gui.ChatFormatting.AQUA, "Facet", version);
            assertEquals(expected, FacetF3Overlay.rendererLine(version),
                    "the cached line must read exactly as the old format did");
            assertSame(FacetF3Overlay.rendererLine(version),
                    FacetF3Overlay.rendererLine(version),
                    "repeat F3 frames must hand back the same string instance");
        }
    }
}
