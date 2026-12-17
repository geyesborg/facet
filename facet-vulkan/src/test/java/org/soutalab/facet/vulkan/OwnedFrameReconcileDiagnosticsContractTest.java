package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL;
import static org.lwjgl.vulkan.VK10.VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL;

/**
 * Regression contracts for the #1494 follow-up diagnostics (facet-2082follow-1217).
 * <p>
 * The facet-2082leg-1217 acceptance leg (main tip {@code 78ab4c609}, which already contains
 * PR #1941's corroboration gate and PR #1946's queue-order commit) still recorded one
 * {@code FACET_OWNED_LAYOUT_RECONCILE_REJECTED} (ledgerWas=2, owner=5) followed by two
 * VUID-VkImageMemoryBarrier-oldLayout-01197 errors in opposite directions on the owned frame
 * image. The first validation error is the discriminator PR #1941's seat cannot explain: the
 * barrier after the rejection declared COLOR_ATTACHMENT_OPTIMAL while the validation layer's
 * previous known layout was SHADER_READ_ONLY_OPTIMAL, so the owner's advance to
 * SHADER_READ_ONLY_OPTIMAL had in fact executed on the queue and the ledger's confirmed fact -
 * not the owner record - was the stale one. The corroboration gate cannot tell that seat apart
 * from PR #1941's abandoned recording (whose move never executed), because by reconcile time
 * neither leaves an open pending note.
 * <p>
 * The ledger therefore keeps two pieces of commit/drop history per image -
 * {@link VulkanForeignLayoutLedger#facet$everCommittedLayout} and
 * {@link VulkanForeignLayoutLedger#facet$lastDroppedLayout} - and prints them on the rejection
 * line, so the next leg's rejection says which seat it hit: {@code ownerEverCommitted=true}
 * means the owner's move reached the queue and the confirmed fact was lost or overtaken
 * afterwards; {@code ownerEverCommitted=false} with {@code lastDropped=<owner layout>} is
 * PR #1941's abandoned-recording seat. The behavioural tests below execute the production
 * ledger path device-free and judge by return values and ledger state.
 */
class OwnedFrameReconcileDiagnosticsContractTest {

    @Test
    void committedHistorySurvivesAStaleCommitOvertake() {
        long image = 0x12082101L;
        long cmdA = 0x120821A1L;
        long cmdB = 0x120821B1L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        // Recording A carries the owner's advance to SHADER_READ_ONLY_OPTIMAL.
        VulkanGlTexture.beginLayoutRecording(cmdA, "owner advance");
        VulkanGlTexture.noteExternalForeignLayout(cmdA, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        // Recording B, opened independently, chains through SHADER_READ_ONLY_OPTIMAL back to
        // COLOR_ATTACHMENT_OPTIMAL (two barriers, net effect COLOR_ATTACHMENT_OPTIMAL).
        VulkanGlTexture.beginLayoutRecording(cmdB, "stale chain");
        VulkanGlTexture.noteExternalForeignLayout(cmdB, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.noteExternalForeignLayout(cmdB, image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);

        VulkanGlTexture.commitLayoutRecording(cmdA);
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "committing the owner's advance moves the confirmed fact");
        assertTrue(VulkanForeignLayoutLedger.facet$everCommittedLayout(image,
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "the commit history remembers the owner's advance reached the queue");

        VulkanGlTexture.commitLayoutRecording(cmdB);
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "a later commit of the stale recording overtakes the confirmed fact - the 2082 seat shape");
        assertTrue(VulkanForeignLayoutLedger.facet$everCommittedLayout(image,
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "the overtake does not erase the evidence that the advance was once committed");
        assertEquals(-1, VulkanForeignLayoutLedger.facet$lastDroppedLayout(image),
                "nothing was dropped in this sequence");
    }

    @Test
    void droppedHistoryRecordsAnAbandonedTargetThatWasNeverCommitted() {
        long image = 0x12082102L;
        long cmd = 0x120821C1L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanGlTexture.beginLayoutRecording(cmd, "materialize recording");
        VulkanGlTexture.noteExternalForeignLayout(cmd, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        // Re-opening a recording on the same handle abandons the previous one (PR #1941's seat).
        VulkanGlTexture.beginLayoutRecording(cmd, "next recording");

        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VulkanForeignLayoutLedger.facet$lastDroppedLayout(image),
                "the dropped pending target is recorded for the rejection line");
        assertFalse(VulkanForeignLayoutLedger.facet$everCommittedLayout(image,
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "an abandoned advance was never committed, unlike the 2082 seat");
        assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VulkanGlTexture.foreignLayoutOf(image),
                "the confirmed fact is untouched by the drop");
    }

    @Test
    void journalSeparatesTheReplacedPendingSeatFromTheUnnotedOwnerWrite() {
        long image = 0x12082104L;
        long cmd = 0x120821D1L;
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image,
                () -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        try {
            // One recording: the owner's advance to SHADER_READ_ONLY_OPTIMAL is noted, then a
            // later transition in the SAME recording replaces the pending entry, and the commit
            // applies (and remembers) only the final target. This reproduces the q-2101 leg's
            // exact signature - ownerEverCommitted=false, lastDropped=-1, confirmed=2, owner=5 -
            // which the two history counters alone cannot tell apart from an owner write that
            // never reached the ledger at all.
            VulkanGlTexture.beginLayoutRecording(cmd, "materialize then re-attach");
            VulkanGlTexture.noteExternalForeignLayout(cmd, image,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            VulkanGlTexture.noteExternalForeignLayout(cmd, image,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
            VulkanGlTexture.commitLayoutRecording(cmd);

            assertFalse(VulkanForeignLayoutLedger.facet$everCommittedLayout(image,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL));
            assertEquals(-1, VulkanForeignLayoutLedger.facet$lastDroppedLayout(image));
            String journal = VulkanForeignLayoutLedger.facet$ownedJournal();
            assertTrue(journal.contains("NOTE_EXTERNAL") && journal.contains("to="
                            + VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                    "the journal keeps the advance's note even though the commit forgot it: "
                            + journal);
            assertTrue(journal.contains("COMMIT") && journal.contains("appliedTo="
                            + VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL),
                    "and the commit that applied only the replacement target: " + journal);
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void ownerNoteSwallowedByAnExistingPendingStillMovesTheConfirmedFact() {
        long image = 0x12082105L;
        long cmd = 0x120821E1L;
        // The q-2103 leg's exact journal shape: the wrapper-side transition put a pending
        // {COLOR_ATTACHMENT -> SHADER_READ_ONLY} entry on an open recording without going
        // through noteExternalForeignLayout (so no NOTE_EXTERNAL was journaled), the owner's
        // materialize advance to SHADER_READ_ONLY_OPTIMAL then noted itself through
        // noteExternalForeignLayout - which read the pending target back as the current
        // layout and returned early - and that recording was never committed through the
        // ledger before the reconcile. Journal at rejection: OWNER_ADVANCE only, no
        // NOTE_EXTERNAL / COMMIT / DROP, ownerEverCommitted=false, lastDropped=-1.
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image,
                () -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        try {
            VulkanGlTexture.beginLayoutRecording(cmd, "present recording");
            VulkanGlTexture.noteForeignTransition(cmd, image,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            VulkanGlTexture.noteExternalForeignLayout(cmd, image,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);

            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VulkanGlTexture.foreignLayoutOf(image),
                    "the owner's note moves the confirmed fact even when an existing pending "
                            + "made the note look redundant - the q-2103 seat");
            assertTrue(VulkanForeignLayoutLedger.facet$ownedJournal().contains("NOTE_CONFIRMED"),
                    "the swallowed note leaves a journal trace: "
                            + VulkanForeignLayoutLedger.facet$ownedJournal());
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void ownerNoteBeforeAnyDeclarationDeclaresTheOwnedFact() {
        long image = 0x12082106L;
        long cmd = 0x120821F1L;
        // Declaration branch of the same seat: the owner's note arrives before any wrapper
        // declared the owned frame image. Dropping it left the ledger with no fact at all.
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image,
                () -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        try {
            VulkanGlTexture.noteExternalForeignLayout(cmd, image,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VulkanGlTexture.foreignLayoutOf(image),
                    "the owned image's owner note declares the fact instead of being dropped");
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void acquireBarrierSourceLayoutRepairsAStaleOwnerRecord() {
        long image = 0x12082107L;
        // The q-2105 acceptance shape (facet-1494recover-1218): the owner's tracked record
        // stands at SHADER_READ_ONLY_OPTIMAL, advanced at record time by a sampling report
        // whose move never reached the image, while the confirmed fact and the image rest at
        // COLOR_ATTACHMENT_OPTIMAL and no open recording corroborates the advance. The frame
        // target's acquire recorder declares its barrier's oldLayout from that tracked record
        // without passing through transitionForeignLayout, so the source layout it may declare
        // is the confirmed fact, and the stale record is repaired through the sink.
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        java.util.concurrent.atomic.AtomicInteger repairedTo =
                new java.util.concurrent.atomic.AtomicInteger(-1);
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image,
                () -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, repairedTo::set);
        try {
            assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VulkanForeignLayoutLedger.facet$ownedBarrierSourceLayout(image,
                            VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                    "an uncorroborated owner advance is not a layout a barrier may declare");
            assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, repairedTo.get(),
                    "the stale owner record is repaired to the confirmed fact");
            assertEquals(VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VulkanGlTexture.foreignLayoutOf(image));
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void acquireBarrierSourceLayoutFollowsACorroboratedOwnerAdvance() {
        long image = 0x12082108L;
        long cmd = 0x12082109L;
        // The 2014 acceptance shape: the owner's advance is corroborated by a pending
        // transition on an open recording, so the confirmed fact syncs to it and the acquire
        // barrier may declare the owner's layout.
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanForeignLayoutLedger.registerOwnedFrameImage(image,
                () -> VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        try {
            VulkanGlTexture.beginLayoutRecording(cmd, "acquire seat test recording");
            VulkanGlTexture.noteForeignTransition(cmd, image,
                    VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL,
                    VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VulkanForeignLayoutLedger.facet$ownedBarrierSourceLayout(image,
                            VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                    "a corroborated owner advance moves the confirmed fact the barrier declares");
            assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                    VulkanGlTexture.foreignLayoutOf(image));
        } finally {
            VulkanForeignLayoutLedger.abandonLayoutRecording(cmd, "test cleanup");
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }

    @Test
    void acquireBarrierSourceLayoutLeavesOtherImagesAlone() {
        long image = 0x1208210AL;
        assertEquals(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL,
                VulkanForeignLayoutLedger.facet$ownedBarrierSourceLayout(image,
                        VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                "an image that is not the registered owned frame image keeps the tracked layout");
    }

    @Test
    void rejectionAfterAnOvertakenCommitKeepsTheExecutedAdvanceVisible() {
        long image = 0x12082103L;
        long cmdA = 0x120821A3L;
        long cmdB = 0x120821B3L;
        AtomicInteger ownerLayout = new AtomicInteger(VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.declareForeignImage(image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanGlTexture.beginLayoutRecording(cmdA, "owner advance");
        VulkanGlTexture.noteExternalForeignLayout(cmdA, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.beginLayoutRecording(cmdB, "stale chain");
        VulkanGlTexture.noteExternalForeignLayout(cmdB, image, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL);
        VulkanGlTexture.noteExternalForeignLayout(cmdB, image, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL);
        VulkanGlTexture.commitLayoutRecording(cmdA);
        VulkanGlTexture.commitLayoutRecording(cmdB);

        VulkanForeignLayoutLedger.registerOwnedFrameImage(image, ownerLayout::get);
        try {
            boolean changed = VulkanGlTexture.reconcileOwnedFrameFromOwner(image);
            assertFalse(changed,
                    "with no open recording left, the gate still rejects - the diagnostics, not the "
                            + "verdict, are what this change adds");
            assertTrue(VulkanForeignLayoutLedger.facet$everCommittedLayout(image,
                            VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL),
                    "but the rejection now carries proof the owner's advance was once committed, "
                            + "so the next leg can tell the overtake seat from PR #1941's abandon seat");
        } finally {
            VulkanForeignLayoutLedger.clearOwnedFrameImage(image);
        }
    }
}
