package org.soutalab.facet.vulkan.pack;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The Q9-6 correspondence counters: a pack frame whose final stage ran makes its
 * present a pack present; a skipped final or no pack frame at all makes it a
 * normal-path present. Counters are process-global, so every assertion is a delta
 * against the summary read before the actions.
 */
class PackFrameCorrespondenceTest {

    private static long counter(String summary, String key) {
        int at = summary.indexOf(key + "=");
        if (at < 0) {
            throw new AssertionError("counter " + key + " missing from: " + summary);
        }
        int start = at + key.length() + 1;
        int end = start;
        while (end < summary.length() && Character.isDigit(summary.charAt(end))) {
            end++;
        }
        return Long.parseLong(summary.substring(start, end));
    }

    @Test
    void presentInputFollowsTheRecordedFinalStage() {
        String before = PackFrameCorrespondence.summary();

        PackFrameCorrespondence.notePackFrame(900_001L,
                List.of("begin", "gbuffers", "composite", "final"), false);
        PackFrameCorrespondence.notePresent(900_001L, 3L, 2, true);

        PackFrameCorrespondence.notePackFrame(900_002L, List.of("gbuffers"), true);
        PackFrameCorrespondence.notePresent(900_002L, 3L, 0, true);

        PackFrameCorrespondence.notePresent(900_003L, 3L, 1, true);

        String after = PackFrameCorrespondence.summary();
        assertEquals(2, counter(after, "packFrames") - counter(before, "packFrames"));
        assertEquals(1, counter(after, "final") - counter(before, "final"));
        assertEquals(1, counter(after, "finalSkipped") - counter(before, "finalSkipped"));
        assertEquals(1, counter(after, "presentPack") - counter(before, "presentPack"));
        assertEquals(2, counter(after, "presentNormal") - counter(before, "presentNormal"));
        assertEquals(3, counter(after, "presents") - counter(before, "presents"));
    }

    @Test
    void aLaterPresentSweepsEarlierUnpresentedFrames() {
        String before = PackFrameCorrespondence.summary();
        PackFrameCorrespondence.notePackFrame(900_020L, List.of("final"), false);
        PackFrameCorrespondence.notePackFrame(900_021L, List.of("final"), false);
        // Presenting the later frame counts it as pack and sweeps the earlier
        // unpresented record, so presenting that frame afterwards is normal.
        PackFrameCorrespondence.notePresent(900_021L, 1L, 0, true);
        PackFrameCorrespondence.notePresent(900_020L, 1L, 0, true);
        String after = PackFrameCorrespondence.summary();
        assertEquals(1, counter(after, "presentPack") - counter(before, "presentPack"));
        assertEquals(1, counter(after, "presentNormal") - counter(before, "presentNormal"));
    }

    @Test
    void anUnpresentedPackFrameCountsNoPresent() {
        String before = PackFrameCorrespondence.summary();
        PackFrameCorrespondence.notePackFrame(900_010L, List.of("final"), false);
        PackFrameCorrespondence.notePresent(900_010L, 1L, 0, false);
        String after = PackFrameCorrespondence.summary();
        assertEquals(0, counter(after, "presentPack") - counter(before, "presentPack"));
        assertEquals(0, counter(after, "presentNormal") - counter(before, "presentNormal"));
        assertEquals(1, counter(after, "presents") - counter(before, "presents"));
    }
}
