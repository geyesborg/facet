package org.soutalab.facet.vulkan;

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
        AtlasWriteJournal.facet$armForTest(13);
    }

    @AfterEach
    void reset() {
        AtlasWriteJournal.facet$armForTest(-1);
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
        AtlasWriteJournal.facet$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.facet$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.facet$recordForTest("patch", 176, 96, 16, 16, 5);
        AtlasWriteJournal.markEstablished();
        assertEquals(2L, AtlasWriteJournal.facet$sequenceForTest());
        assertEquals(0L, AtlasWriteJournal.facet$afterEstablishedForTest());
    }

    @Test
    void writesAfterTheEstablishmentMarkAreCountedAndTaggedPost() {
        AtlasWriteJournal.facet$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.facet$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.markEstablished();
        AtlasWriteJournal.facet$recordForTest("patch", 416, 400, 16, 16, 5);
        AtlasWriteJournal.facet$recordForTest("deferred", 32, 48, 16, 16, 0);
        assertEquals(2L, AtlasWriteJournal.facet$afterEstablishedForTest());
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("afterEstablishment=2"), summary);
        assertTrue(summary.contains("#2 patch 416,400 16x16 L5 post"), summary);
        assertTrue(summary.contains("#1 copy 0,0 512x512 L0"), summary);
        assertFalse(summary.contains("#1 copy 0,0 512x512 L0 post"), summary);
    }

    @Test
    void perSiteTotalsAccumulateAcrossTheWholeRun() {
        AtlasWriteJournal.facet$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.facet$recordForTest("patch", 0, 0, 16, 16, 5);
        AtlasWriteJournal.facet$recordForTest("patch", 16, 0, 16, 16, 5);
        AtlasWriteJournal.facet$recordForTest("copy", 0, 0, 512, 512, 0);
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("sites={patch:2,copy:1}"), summary);
        assertTrue(summary.contains("writes=3"), summary);
    }

    @Test
    void theVerbatimHeadIsBoundedAndReportsTheOverflow() {
        AtlasWriteJournal.facet$watchTokenForTest(new Object(), 13);
        for (int i = 0; i < 500; i++) {
            AtlasWriteJournal.facet$recordForTest("deferred", i, 0, 16, 16, 0);
        }
        assertEquals(500L, AtlasWriteJournal.facet$sequenceForTest());
        String summary = AtlasWriteJournal.summary();
        assertTrue(summary.contains("more]"), summary);
        assertTrue(summary.contains("sites={deferred:500}"), summary);
    }

    @Test
    void poisonCellsParseOnlyTheRegisteredForms() {
        // Unarmed: unset, empty and malformed values never fire the door.
        assertEquals(null, AtlasWriteJournal.parsePoisonCells(null));
        assertEquals(null, AtlasWriteJournal.parsePoisonCells(""));
        assertEquals(null, AtlasWriteJournal.parsePoisonCells("junk"));
        assertEquals(null, AtlasWriteJournal.parsePoisonCells("1,2,3"));
        assertEquals(null, AtlasWriteJournal.parsePoisonCells("1,2:3,4:5,6"));
        assertEquals(null, AtlasWriteJournal.parsePoisonCells("-1,2"));

        // The default pair is the R-125 symptom's two cells, in colour order.
        int[][] defaults = AtlasWriteJournal.parsePoisonCells("true");
        assertEquals(2, defaults.length);
        assertEquals(11, defaults[0][0]);
        assertEquals(6, defaults[0][1]);
        assertEquals(26, defaults[1][0]);
        assertEquals(25, defaults[1][1]);

        int[][] explicit = AtlasWriteJournal.parsePoisonCells("3,4:5,6");
        assertEquals(2, explicit.length);
        assertEquals(3, explicit[0][0]);
        assertEquals(4, explicit[0][1]);
        assertEquals(5, explicit[1][0]);
        assertEquals(6, explicit[1][1]);

        int[][] single = AtlasWriteJournal.parsePoisonCells("7,8");
        assertEquals(1, single.length);
        assertEquals(7, single[0][0]);
        assertEquals(8, single[0][1]);

        // The colours are AARRGGBB and distinct: green for the first cell, orange for
        // the second - a wall can only show one of them, and each names a verdict.
        assertEquals(0xFF00FF00, AtlasWriteJournal.POISON_COLORS[0]);
        assertEquals(0xFFFF8000, AtlasWriteJournal.POISON_COLORS[1]);
    }

    @Test
    void poisonLevelsAreDirectBuffersThePatchSeatAccepts() {
        // The patch seat (VulkanGlTexture.uploadPatchedLevels) copies from the
        // buffer's native address and rejects heap buffers. The poison door once
        // built its levels on the heap, so every attempt threw before a texel
        // landed and the control silently never ran
        // (XA-R125-DISCRIMINATOR-VERDICTS-2026-11-30, judgment 4). Pin the form:
        // every level buffer handed to the seat is direct, flipped, and sized
        // for its level's extent.
        java.nio.ByteBuffer[] levels = AtlasWriteJournal.poisonLevels(0xFF00FF00, 5);
        assertEquals(5, levels.length);
        for (int level = 0; level < levels.length; level++) {
            int extent = Math.max(1, 16 >> level);
            assertTrue(levels[level].isDirect(), "level " + level + " must be a direct buffer");
            assertEquals(0, levels[level].position(), "level " + level + " must be flipped");
            assertEquals(extent * extent * 4, levels[level].remaining(), "level " + level + " size");
        }
    }

    @Test
    void poisonLevelsCarryTheCellColourInRgbaByteOrder() {
        // AARRGGBB 0xFFFF8000 (orange) lands as R=0xFF, G=0x80, B=0x00, A=0xFF per
        // texel - the byte order the upload seat copies verbatim.
        java.nio.ByteBuffer level0 = AtlasWriteJournal.poisonLevels(0xFFFF8000, 1)[0];
        assertEquals(16 * 16 * 4, level0.remaining());
        for (int texel = 0; texel < 16 * 16; texel++) {
            assertEquals((byte) 0xFF, level0.get(texel * 4), "texel " + texel + " R");
            assertEquals((byte) 0x80, level0.get(texel * 4 + 1), "texel " + texel + " G");
            assertEquals((byte) 0x00, level0.get(texel * 4 + 2), "texel " + texel + " B");
            assertEquals((byte) 0xFF, level0.get(texel * 4 + 3), "texel " + texel + " A");
        }
    }

    @Test
    void poisonFiresOncePerInstanceSerial() {
        VulkanGlTexture tex = VulkanGlTexture.uncreatedForTest();
        VulkanTextureImage image = tex.getImage();
        image.begin();
        assertTrue(AtlasWriteJournal.poisonFireAvailable(image));
        AtlasWriteJournal.notePoisonFired(image);
        // Same instance, next periodic window: the gate is spent. The per-frame
        // re-poisoning of the live atlas was the instrument's own artifact seat
        // (ruling 2026-11-30 section 3B): every 401 frames a fresh green window opened.
        assertFalse(AtlasWriteJournal.poisonFireAvailable(image));
        // A new instance (new serial) is a fresh seat: the probe may fire once there.
        VulkanGlTexture other = VulkanGlTexture.uncreatedForTest();
        VulkanTextureImage otherImage = other.getImage();
        otherImage.begin();
        assertTrue(AtlasWriteJournal.poisonFireAvailable(otherImage));
    }

    @Test
    void poisonRepeatIsAnExplicitOptInOnly() {
        System.setProperty("facet.debug.atlasPoisonRepeat", "true");
        try {
            VulkanGlTexture tex = VulkanGlTexture.uncreatedForTest();
            VulkanTextureImage image = tex.getImage();
            image.begin();
            AtlasWriteJournal.notePoisonFired(image);
            assertTrue(AtlasWriteJournal.poisonFireAvailable(image),
                    "the explicit repeat opt-in re-arms the same instance");
        } finally {
            System.clearProperty("facet.debug.atlasPoisonRepeat");
        }
    }

    @Test
    void rearmingClearsThePreviousRun() {
        AtlasWriteJournal.facet$watchTokenForTest(new Object(), 13);
        AtlasWriteJournal.facet$recordForTest("copy", 0, 0, 512, 512, 0);
        AtlasWriteJournal.facet$armForTest(13);
        assertEquals(0L, AtlasWriteJournal.facet$sequenceForTest());
        assertEquals("atlasWrites=[id=13 watched=none writes=0]", AtlasWriteJournal.summary());
    }
}
