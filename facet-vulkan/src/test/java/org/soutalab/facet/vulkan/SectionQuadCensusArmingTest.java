package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The watch-list arming pin: {@code facet.debug.quadCensusSections} is a direct
 * property whose value is comma-bearing ({@code x,y,z} triples), so it cannot
 * ride the consolidated {@code facet.debug.probes} list - the probes tokenizer
 * splits on commas and the R-352 migration to a probes read silently disarmed
 * the instrument (legs set the knob and no section was ever watched;
 * LEG-R143-CENSUS-2026-12-02 section 3). Setting the direct property and
 * resetting the watch list must arm exactly the named sections.
 */
final class SectionQuadCensusArmingTest {

    @Test
    void directPropertyArmsTheWatchList() {
        String prev = System.getProperty("facet.debug.quadCensusSections");
        try {
            System.setProperty("facet.debug.quadCensusSections", "-10,0,70;-10,0,71");
            SectionQuadCensus.resetWatchedForTest();
            assertTrue(SectionQuadCensus.isWatched(-10, 0, 70));
            assertTrue(SectionQuadCensus.isWatched(-10, 0, 71));
            assertFalse(SectionQuadCensus.isWatched(-10, 0, 72));
            assertFalse(SectionQuadCensus.isWatched(0, 0, 0));
        } finally {
            if (prev == null) {
                System.clearProperty("facet.debug.quadCensusSections");
            } else {
                System.setProperty("facet.debug.quadCensusSections", prev);
            }
            SectionQuadCensus.resetWatchedForTest();
        }
    }

    @Test
    void unsetPropertyWatchesNothing() {
        String prev = System.getProperty("facet.debug.quadCensusSections");
        try {
            System.clearProperty("facet.debug.quadCensusSections");
            SectionQuadCensus.resetWatchedForTest();
            assertFalse(SectionQuadCensus.isWatched(-10, 0, 70));
        } finally {
            if (prev == null) {
                System.clearProperty("facet.debug.quadCensusSections");
            } else {
                System.setProperty("facet.debug.quadCensusSections", prev);
            }
            SectionQuadCensus.resetWatchedForTest();
        }
    }
}
