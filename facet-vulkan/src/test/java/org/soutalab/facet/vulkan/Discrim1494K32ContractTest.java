package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K32 verdict band (PREREG-K32, issue #1494
 * comment 7869542968): the band a K32 leg reads to name the image the
 * publish door publishes - a Pair image blackened between its STORE
 * and the door, a Pair already black at production, cross-frame
 * contamination of the K29 last-write seat, an alias publication of
 * the frame image, or an instrument fault. Executes the pure
 * production decisions, no device required.
 */
class Discrim1494K32ContractTest {

    @Test
    void bandNamesTheStoreToDoorWindowWhenPairStoredNonBlackAndDoorReadsFullBlack() {
        assertEquals("K32-A", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR", true, Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK, true));
        assertEquals("K32-A", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR_SLOT", true, Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK, true));
        assertEquals("K32-A", Discrim1494PresentProbe.k32Band(false, true, true,
                "DEFAULT_PAIR", true, Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK, true));
    }

    @Test
    void bandExoneratesTheDoorWhenThePairWasAlreadyBlackAtProduction() {
        assertEquals("K32-B", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR", true, Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK, true));
        // B1: K32-B requires doorFullBlack confirmation; a non-black door reading is inconclusive.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR", false, Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK, true));
    }

    @Test
    void bandRetiresK29WhenNo568EntryExistsButAThirdHandleIsStillNamed() {
        assertEquals("K32-C", Discrim1494PresentProbe.k32Band(false, false, false,
                "UNKNOWN", false, Discrim1494PresentProbe.K32_WRITER_NA, true));
    }

    @Test
    void bandNamesTheAliasWhenThe568EntryIsAFrameImage() {
        assertEquals("K32-D", Discrim1494PresentProbe.k32Band(false, true, true,
                "FRAME_OWNED", true, Discrim1494PresentProbe.K32_WRITER_STORE_UNKNOWN, true));
        assertEquals("K32-D", Discrim1494PresentProbe.k32Band(false, true, true,
                "FRAME_BORROWED", false, Discrim1494PresentProbe.K32_WRITER_STORE_UNKNOWN, true));
    }

    @Test
    void bandIsInconclusiveWhenARequiredSeatIsMissing() {
        // Empty census.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(true, true, true,
                "CHAIN_PAIR", true, Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK, true));
        // Provenance registry miss for the censused handle.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(false, true, false,
                "CHAIN_PAIR", true, Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK, true));
        // Writer record NA.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR", true, Discrim1494PresentProbe.K32_WRITER_NA, true));
        // No 568 entry and nothing naming a third handle.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(false, false, false,
                "UNKNOWN", false, Discrim1494PresentProbe.K32_WRITER_NA, false));
        // Store of unknown content with a non-black door reading claims no seat.
        assertEquals("K32-E", Discrim1494PresentProbe.k32Band(false, true, true,
                "CHAIN_PAIR", false, Discrim1494PresentProbe.K32_WRITER_STORE_UNKNOWN, true));
    }

    @Test
    void writerFormsAndKindsCoverStoreClearOnlyNoneAndNa() {
        assertEquals("STORE:LOAD:draws=7", Discrim1494PresentProbe.k32WriterText(
                true, Discrim1494PresentProbe.LOADOP_LOAD, 7L, false, true));
        assertEquals("CLEAR_ONLY", Discrim1494PresentProbe.k32WriterText(
                false, 1, 0L, true, true));
        assertEquals("NONE", Discrim1494PresentProbe.k32WriterText(
                false, 1, 0L, false, true));
        assertEquals("NA", Discrim1494PresentProbe.k32WriterText(
                true, 1, 7L, false, false));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK,
                Discrim1494PresentProbe.k32WriterKind(true, Discrim1494PresentProbe.LOADOP_LOAD, 7L, false, true));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK,
                Discrim1494PresentProbe.k32WriterKind(false, 1, 0L, true, true));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK,
                Discrim1494PresentProbe.k32WriterKind(true, 0, 0L, false, true));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_NA,
                Discrim1494PresentProbe.k32WriterKind(true, 1, 7L, false, false));
    }

    @Test
    void entryAndProvenanceTextsCarryEveryCensusField() {
        assertEquals("568:0x1425:0x99:1280x720:CHAIN_PAIR:id=0x37:slot=0"
                        + ":assumed=GENERAL:true=GENERAL:early=false:rb=921600/921600"
                        + ":writer=STORE:LOAD:draws=3",
                Discrim1494PresentProbe.k32EntryText(568, 0x1425L, 0x99L, 1280, 720,
                        "CHAIN_PAIR", 0x37L, 0, 1, 1, false, 921600L, 921600L,
                        "STORE:LOAD:draws=3"));
        assertEquals("0x1425:CHAIN_PAIR_SLOT:id=0x37:slot=2:1280x720:fmt=44:serial=5",
                Discrim1494PresentProbe.k32ProvText(0x1425L, "CHAIN_PAIR_SLOT", 0x37L, 2,
                        1280, 720, 44, 5L));
    }

    @Test
    void thirdHandlePredicateExcludesBothFrameHandles() {
        assertTrue(Discrim1494PresentProbe.k32IsThirdHandle(0x1425L, 0x31bL, 0x240L));
        assertFalse(Discrim1494PresentProbe.k32IsThirdHandle(0x31bL, 0x31bL, 0x240L));
        assertFalse(Discrim1494PresentProbe.k32IsThirdHandle(0x240L, 0x31bL, 0x240L));
        assertFalse(Discrim1494PresentProbe.k32IsThirdHandle(0L, 0x31bL, 0x240L));
    }

    @Test
    void consumerJoinMatchesArmTex0AgainstTheCensusByHandle() {
        assertEquals("0x1425:guest=568,0x777:no-census",
                Discrim1494PresentProbe.k32JoinText(
                        new long[] {0x240L, 0x1425L}, new int[] {37, 568},
                        new long[] {0x1425L, 0x777L, 0L}, 3));
        assertEquals("none", Discrim1494PresentProbe.k32JoinText(
                new long[] {0x240L}, new int[] {37}, new long[] {0L}, 1));
    }

    @Test
    void pairClassesAreExactlyTheThreePairRoutes() {
        assertTrue(Discrim1494PresentProbe.k32IsPairClass("CHAIN_PAIR"));
        assertTrue(Discrim1494PresentProbe.k32IsPairClass("CHAIN_PAIR_SLOT"));
        assertTrue(Discrim1494PresentProbe.k32IsPairClass("DEFAULT_PAIR"));
        assertFalse(Discrim1494PresentProbe.k32IsPairClass("FRAME_OWNED"));
        assertFalse(Discrim1494PresentProbe.k32IsPairClass("REPUBLISH_PRUNE"));
    }

    @Test
    void b4ClearWithDrawsMapsToStoreNonBlackNotUnknown() {
        assertEquals(Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK,
                Discrim1494PresentProbe.k32WriterKind(true, Discrim1494PresentProbe.LOADOP_CLEAR, 4L, false, true));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK,
                Discrim1494PresentProbe.k32WriterKind(true, Discrim1494PresentProbe.LOADOP_CLEAR, 0L, false, true));
        assertEquals(Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK,
                Discrim1494PresentProbe.k32WriterKind(true, Discrim1494PresentProbe.LOADOP_CLEAR, 4L, true, true));
    }

    @Test
    void b1PairLedgerMakesStoreNonBlackReachableAndBoundsClosedPasses() {
        Discrim1494PresentProbe.resetK32ForTest();
        try {
            long pairImg = 0x1425eL;
            long emptyPairImg = 0x1425fL;
            // A cleared+drawn Pair pass (3 draws) closed before a later pass runs.
            Discrim1494PresentProbe.applyK32PairPassBegin(pairImg, Discrim1494PresentProbe.LOADOP_CLEAR, 100L);
            Discrim1494PresentProbe.closeOpenK32PairPass(103L);
            // A clear-only Pair pass (0 draws) closed before later draws occur.
            Discrim1494PresentProbe.applyK32PairPassBegin(emptyPairImg, Discrim1494PresentProbe.LOADOP_CLEAR, 103L);
            Discrim1494PresentProbe.closeOpenK32PairPass(103L);

            int[] blackPixels = new int[] {0, 0, 0, 0};
            Discrim1494PresentProbe.applyK32CensusForTest(568, pairImg, 0x99L, 2, 2,
                    Discrim1494PresentProbe.K32_CHAIN_PAIR, 0x37L, 0, 1, 1, false, blackPixels, false);
            Discrim1494PresentProbe.applyK32CensusForTest(569, emptyPairImg, 0x9aL, 2, 2,
                    Discrim1494PresentProbe.K32_CHAIN_PAIR, 0x38L, 0, 1, 1, false, blackPixels, false);

            assertEquals("STORE:CLEAR:draws=3", Discrim1494PresentProbe.k32WriterFor(0));
            assertEquals(Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK,
                    Discrim1494PresentProbe.k32WriterKindFor(0));
            assertEquals("STORE:CLEAR:draws=0", Discrim1494PresentProbe.k32WriterFor(1));
            assertEquals(Discrim1494PresentProbe.K32_WRITER_ALREADY_BLACK,
                    Discrim1494PresentProbe.k32WriterKindFor(1));
        } finally {
            Discrim1494PresentProbe.resetK32ForTest();
        }
    }

    @Test
    void b3RepublishEntryResolvesPairWriterViaProvenanceRegistry() {
        Discrim1494PresentProbe.resetK32ForTest();
        try {
            long pairImg = 0x2425eL;
            // Provenance snapshot registered the handle as CHAIN_PAIR before M32-B republish.
            Discrim1494PresentProbe.applyK32ProvForTest(pairImg, Discrim1494PresentProbe.K32_CHAIN_PAIR,
                    0x37L, 0, 1280, 720, 44, 1L);
            Discrim1494PresentProbe.applyK32PairPassBegin(pairImg, Discrim1494PresentProbe.LOADOP_LOAD, 50L);
            Discrim1494PresentProbe.closeOpenK32PairPass(52L);

            int[] blackPixels = new int[] {0, 0, 0, 0};
            Discrim1494PresentProbe.applyK32CensusForTest(568, pairImg, 0x99L, 1280, 720,
                    Discrim1494PresentProbe.K32_REPUBLISH_PRUNE, 0x37L, 0, 1, 1, false, blackPixels, false);
            Discrim1494PresentProbe.applyK32CensusForTest(568, pairImg, 0x99L, 1280, 720,
                    Discrim1494PresentProbe.K32_REPUBLISH_SYNC, 0x37L, 0, 1, 1, false, blackPixels, false);

            assertEquals("STORE:LOAD:draws=2", Discrim1494PresentProbe.k32WriterFor(0));
            assertEquals(Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK,
                    Discrim1494PresentProbe.k32WriterKindFor(0));
            assertEquals("STORE:LOAD:draws=2", Discrim1494PresentProbe.k32WriterFor(1));
            assertEquals(Discrim1494PresentProbe.K32_WRITER_STORE_NONBLACK,
                    Discrim1494PresentProbe.k32WriterKindFor(1));
        } finally {
            Discrim1494PresentProbe.resetK32ForTest();
        }
    }

    @Test
    void b2PostSubmitReadbackLatchesTargetAndAppendsToAuditSummary() {
        Discrim1494PresentProbe.resetK32ForTest();
        try {
            long pairImg = 0x3425eL;
            int[] blackPixels = new int[] {0, 0, 0, 0};
            Discrim1494PresentProbe.applyK32CensusForTest(568, pairImg, 0x99L, 1280, 720,
                    Discrim1494PresentProbe.K32_CHAIN_PAIR, 0x37L, 0, 1, 1, false, blackPixels, false);
            Discrim1494PresentProbe.computeK32TextForTest(0L, 0L);

            long[] target = Discrim1494PresentProbe.consumeK32PostSubmitTarget();
            assertTrue(target != null, "post-submit readback target must latch the censused third handle");
            assertEquals(568L, target[0]);
            assertEquals(pairImg, target[1]);
            assertEquals(1280L, target[2]);
            assertEquals(720L, target[3]);
            assertEquals(1L, target[4]);
            // Consumed once; second call returns null.
            assertTrue(Discrim1494PresentProbe.consumeK32PostSubmitTarget() == null);

            int[] nonBlackPixels = new int[] {0, 0xFF112233, 0xFF445566, 0xFF778899};
            Discrim1494PresentProbe.applyK32PostSubmitReadback(568, pairImg, nonBlackPixels);
            assertEquals("568:0x3425e:1/4",
                    Discrim1494PresentProbe.k32PostSubmitRbText(568, pairImg, nonBlackPixels));
            assertTrue(Discrim1494PresentProbe.k789Summary().contains("k32PostSubmitRb=568:0x3425e:1/4"),
                    "BLACK_AUDIT summary must carry k32PostSubmitRb");
        } finally {
            Discrim1494PresentProbe.resetK32ForTest();
        }
    }
}
