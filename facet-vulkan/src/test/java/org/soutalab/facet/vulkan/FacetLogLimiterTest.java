package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class FacetLogLimiterTest {
    @Test
    void tagsAreTheFirstWordOfTheRenderersLines() {
        assertEquals("FACET_TEX_COPY_SERVED", FacetLogLimiter.tagOf("[Facet] FACET_TEX_COPY_SERVED dest=936"));
        assertEquals("uploads", FacetLogLimiter.tagOf("facet uploads: offers=500"));
        assertEquals("FACET_FOG", FacetLogLimiter.tagOf("[Facet] FACET_FOG=1"));
        assertNull(FacetLogLimiter.tagOf("[Server thread/INFO] Saving chunks"));
        assertNull(FacetLogLimiter.tagOf(null));
    }

    @Test
    void crumbDumpLinesAreNeverLimited() {
        // Item 414: of 128 crumbs only the first 16 reached latest.log, because the dump prints one FACET_CRUMB
        // line per ring entry through the same stream the limiter bounds. The whole dump - header, crumbs and the
        // footer that shares the header's tag - must pass however far past the limit it goes.
        for (int i = 0; i < FacetLogLimiter.LIMIT + 128; i++) {
            assertTrue(FacetLogLimiter.admit("[Facet] FACET_CRUMB #" + i + " window target=0x1 groups=2"));
            assertTrue(FacetLogLimiter.admit("[Facet] FACET_CRASH_BREADCRUMBS trigger=x count=128"));
        }
        assertTrue(FacetLogLimiter.isUnlimited("FACET_CRUMB"));
        assertTrue(FacetLogLimiter.isUnlimited("FACET_CRASH_BREADCRUMBS"));
        assertFalse(FacetLogLimiter.isUnlimited("FACET_CRUMB_EXTRA"));
        assertFalse(FacetLogLimiter.isUnlimited(null));
    }

    @Test
    void pipelineCreateLinesAreNeverLimited() {
        // A creation the limiter cut is a generation no diagnosis can name (item 414, hole 2), so the identity
        // tag shares the crumb exemption; generations past the ordinary limit must still print.
        for (int i = 0; i < FacetLogLimiter.LIMIT + 40; i++) {
            assertTrue(FacetLogLimiter.admit(
                    "[Facet] FACET_PIPELINE_CREATE generation=" + i + " site=terrain pipeline=0x1"));
        }
        assertTrue(FacetLogLimiter.isUnlimited("FACET_PIPELINE_CREATE"));
    }

    @Test
    void presentHeartbeatLinesAreNeverLimited() {
        // The heartbeat prints on its own thinning (hookCalls <= 3, then every 300), so the per-tag limit of 16
        // landed on the same call in every run - the thirteenth thinned line is hookCalls=3900 - and the present
        // path's end state went unread for the rest of the session (B2 freeze desk analysis, 2026-11-26). The tag
        // shares the exemption; its volume stays bounded by the thinning, not by this limit.
        for (int i = 0; i < FacetLogLimiter.LIMIT + 40; i++) {
            assertTrue(FacetLogLimiter.admit(
                    "[Facet] FACET_PRESENT hookCalls=" + (300 * i) + " attempts=0 presented=0"));
        }
        assertTrue(FacetLogLimiter.isUnlimited("FACET_PRESENT"));
    }

    @Test
    void terrainCensusLinesAreNeverLimited() {
        // The census prints once a second while a world is set, so the per-tag limit of 16 covered the first
        // fifteen seconds of the 2026-12-03 Android run and the silence after it was misread as the terrain
        // setup path stopping - the census stopping was the limit, not the terrain
        // (FIX-ANDROID-TERRAIN7-2026-12-03). The tag shares the exemption; its volume stays bounded by its
        // own one-second throttle, not by this limit.
        for (int i = 0; i < FacetLogLimiter.LIMIT + 120; i++) {
            assertTrue(FacetLogLimiter.admit(
                    "[Facet] FACET_TERRAIN_CENSUS driver resident=245 terrainSetupCalls=" + i));
        }
        assertTrue(FacetLogLimiter.isUnlimited("FACET_TERRAIN_CENSUS"));
    }

    @Test
    void menuGroupCensusPassesUpToItsRaisedLimit() {
        // The recorder caps the menu census at 512 lines; the global per-tag limit of 16
        // cut it off inside the loading phase of the 2026-12-07 FTB session (every admitted
        // line was frame 0), so the tag carries a raised limit matched to the recorder's
        // cap - finite, not the unlimited set - and neighbouring tags keep the global one.
        int raised = FacetLogLimiter.limitFor("FACET_MENU_GROUP");
        assertTrue(raised > FacetLogLimiter.LIMIT);
        assertEquals(FacetLogLimiter.limit(), FacetLogLimiter.limitFor("FACET_MENU_GROUP_NEIGHBOUR"));
        int admitted = 0;
        for (int i = 0; i < raised + 50; i++) {
            if (FacetLogLimiter.admit("[Facet] FACET_MENU_GROUP frame=0 texture=" + i)) {
                admitted++;
            }
        }
        assertEquals(raised, admitted);
    }

    @Test
    void mirrorDrawPassesUpToItsRaisedLimit() {
        // One FACET_MIRROR_DRAW line per distinct group texture, capped at 64 in the
        // recorder; the global per-tag limit of 16 would cut it before a menu's texture
        // set is named (item 14-kei leg q-facet-v040-1064 printed no menu-phase line).
        int raised = FacetLogLimiter.limitFor("FACET_MIRROR_DRAW");
        assertTrue(raised > FacetLogLimiter.LIMIT);
        int admitted = 0;
        for (int i = 0; i < raised + 50; i++) {
            if (FacetLogLimiter.admit("[Facet] FACET_MIRROR_DRAW frame=0 groupTexture=" + i)) {
                admitted++;
            }
        }
        assertEquals(raised, admitted);
    }

    @Test
    void eachTagPassesItsLimitAndNoMore() {
        String line = "[Facet] FACET_LIMITER_TEST_TAG n";
        int admitted = 0;
        for (int i = 0; i < FacetLogLimiter.LIMIT + 50; i++) {
            if (FacetLogLimiter.admit(line)) {
                admitted++;
            }
        }
        assertEquals(FacetLogLimiter.LIMIT, admitted);
        assertTrue(FacetLogLimiter.admit("not the renderer's line"));
    }
}
