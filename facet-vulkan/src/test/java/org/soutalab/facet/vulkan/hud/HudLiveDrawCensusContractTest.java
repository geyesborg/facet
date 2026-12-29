package org.soutalab.facet.vulkan.hud;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract for {@link HudLiveDrawCensus} (#3410 slice 1): per-element live redraw
 * counts and average redraws/sec over the census window. Pure arithmetic with
 * injected timestamps; expected rates are independent literals, not values derived
 * from the census.
 */
class HudLiveDrawCensusContractTest {

    private static final long SECOND = 1_000_000_000L;

    @Test
    void countsSplitBySlotAndSumToTotal() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        census.noteDraw(3, 0L);
        census.noteDraw(3, SECOND);
        census.noteDraw(7, SECOND);
        assertEquals(2L, census.drawsForSlot(3));
        assertEquals(1L, census.drawsForSlot(7));
        assertEquals(0L, census.drawsForSlot(4));
        assertEquals(3L, census.totalDraws());
    }

    @Test
    void outOfRangeSlotsLandInNoElementAndReadBackZero() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        census.noteDraw(-1, 0L);
        census.noteDraw(32, 0L);
        census.noteDraw(Integer.MAX_VALUE, 0L);
        assertEquals(3L, census.drawsForSlot(HudLiveDrawCensus.NO_ELEMENT));
        assertEquals(0L, census.drawsForSlot(-1));
        assertEquals(0L, census.drawsForSlot(32));
        assertEquals(3L, census.totalDraws());
    }

    @Test
    void rateIsAverageSinceFirstDraw() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        // Window opens at t=2s; 480 draws by t=4s read as 240.0/s, the refresh-cap
        // comparison this census exists to price.
        for (int i = 0; i < 480; i++) {
            census.noteDraw(3, 2L * SECOND + i);
        }
        assertEquals(240.0, census.redrawsPerSecond(3, 4L * SECOND), 1e-9);
        // A slot with no draws in a known window rates 0, not unknown.
        assertEquals(0.0, census.redrawsPerSecond(7, 4L * SECOND), 1e-9);
        // Reading later without new draws decays the average: same 480 over 4s.
        assertEquals(120.0, census.redrawsPerSecond(3, 6L * SECOND), 1e-9);
    }

    @Test
    void unknownWindowReportsUnknownRateNeverAGuess() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        assertEquals(-1.0, census.redrawsPerSecond(3, SECOND), 0.0);
        census.noteDraw(3, 5L * SECOND);
        // Zero-length window at the first draw, and a regressed clock, stay unknown.
        assertEquals(-1.0, census.redrawsPerSecond(3, 5L * SECOND), 0.0);
        assertEquals(-1.0, census.redrawsPerSecond(3, 4L * SECOND), 0.0);
        assertEquals(-1.0, census.redrawsPerSecond(-1, 9L * SECOND), 0.0);
    }

    @Test
    void lineNamesNonzeroSlotsWithCountAndRate() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        String[] names = new String[HudLiveDrawCensus.SLOTS];
        names[3] = "HOTBAR";
        names[HudLiveDrawCensus.NO_ELEMENT] = "NONE";
        for (int i = 0; i < 25; i++) {
            census.noteDraw(3, i);
        }
        census.noteDraw(HudLiveDrawCensus.NO_ELEMENT, 0L);
        census.noteDraw(9, 0L);
        // 25 draws over a 0.1s window = 250.0/s; 1 draw = 10.0/s; unnamed slot keeps its index.
        assertEquals("HOTBAR:25@250.0/s,slot9:1@10.0/s,NONE:1@10.0/s",
                census.line(names, SECOND / 10L));
        // At the opening instant the rate is unknown, rendered as such.
        assertEquals("HOTBAR:25@?/s,slot9:1@?/s,NONE:1@?/s", census.line(names, 0L));
        // Null/short name tables never throw.
        assertEquals("slot3:25@250.0/s,slot9:1@10.0/s,slot31:1@10.0/s",
                census.line(null, SECOND / 10L));
    }

    @Test
    void resetClearsCountsAndWindow() {
        HudLiveDrawCensus census = new HudLiveDrawCensus();
        census.noteDraw(3, 0L);
        census.reset();
        assertEquals(0L, census.totalDraws());
        assertEquals(-1.0, census.redrawsPerSecond(3, SECOND), 0.0);
        assertEquals("", census.line(null, SECOND));
        // The next draw opens a fresh window at its own timestamp.
        census.noteDraw(3, 10L * SECOND);
        census.noteDraw(3, 10L * SECOND);
        assertEquals(2.0, census.redrawsPerSecond(3, 11L * SECOND), 1e-9);
    }
}
