package org.soutalab.celtium.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the R-125 atlas write journal's record semantics: the establishment mark
 * splits the record, per-site totals accumulate over the whole run, and the verbatim head
 * is bounded (it never churns, so the establishment window survives to the summary).
 */
class AtlasWriteJournalTest {

    @BeforeEach
    void arm() {
        AtlasWriteJournal.celtium$armForTest(13);
    }

    @AfterEach
    void reset() {
        AtlasWriteJournal.celtium$armForTest(-1);
    }

    @Test
    void armingFollowsTheArmedId() {
        assertTrue(AtlasWriteJournal.armedFor(13));
        assertFalse(AtlasWriteJournal.armedFor(14));
        assertFalse(AtlasWriteJournal.armedFor(-1));
    }

    @Test
    void summaryNamesAnArmedJournalWithNoWatchedImage() {
        assertEquals("atlasWrites=[id=13 watched=none writes=0]", AtlasWriteJournal.summary());
    }

    @Test
    void writesBeforeTheEstablishmentMarkAreNotSuspects() {
        AtlasWriteJournal.celtium$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.celtium$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.celtium$recordForTest("patch", 176, 96, 16, 16, 5);
        AtlasWriteJournal.markEstablished();
        assertEquals(2L, AtlasWriteJournal.celtium$sequenceForTest());
        assertEquals(0L, AtlasWriteJournal.celtium$afterEstablishedForTest());
    }

    @Test
    void writesAfterTheEstablishmentMarkAreCountedAndTaggedPost() {
        AtlasWriteJournal.celtium$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.celtium$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.markEstablished();
        AtlasWriteJournal.celtium$recordForTest("patch", 416, 400, 16, 16, 5);
        AtlasWriteJournal.celtium$recordForTest("deferred", 32, 48, 16, 16, 0);
        assertEquals(2L, AtlasWriteJournal.celtium$afterEstablishedForTest());
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("afterEstablishment=2"), summary);
        assertTrue(summary.contains("#2 patch 416,400 16x16 L5 post"), summary);
        assertTrue(summary.contains("#1 copy 0,0 512x512 L0"), summary);
        assertFalse(summary.contains("#1 copy 0,0 512x512 L0 post"), summary);
    }

    @Test
    void perSiteTotalsAccumulateAcrossTheWholeRun() {
        AtlasWriteJournal.celtium$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.celtium$recordForTest("patch", 0, 0, 16, 16, 5);
        AtlasWriteJournal.celtium$recordForTest("patch", 16, 0, 16, 16, 5);
        AtlasWriteJournal.celtium$recordForTest("copy", 0, 0, 512, 512, 0);
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("sites={patch:2,copy:1}"), summary);
        assertTrue(summary.contains("writes=3"), summary);
    }

    @Test
    void theVerbatimHeadIsBoundedAndReportsTheOverflow() {
        AtlasWriteJournal.celtium$watchTokenForTest(new Object(), 13);
        for (int i = 0; i < 500; i++) {
            AtlasWriteJournal.celtium$recordForTest("deferred", i, 0, 16, 16, 0);
        }
        assertEquals(500L, AtlasWriteJournal.celtium$sequenceForTest());
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("more]"), summary);
        assertTrue(summary.contains("sites={deferred:500}"), summary);
    }

    @Test
    void rearmingClearsThePreviousRun() {
        AtlasWriteJournal.celtium$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.celtium$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.celtium$armForTest(13);
        assertEquals(0L, AtlasWriteJournal.celtium$sequenceForTest());
        assertEquals("atlasWrites=[id=13 watched=none writes=0]", AtlasWriteJournal.summary());
    }
}
