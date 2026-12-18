package org.soutalab.facet.vulkan;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 K20 instruments (facet-k20impl-1219,
 * PREREG-K20 in facet-1494next2282-1219/RESULT.md, posted as issue #1494
 * comment 7853054836; verdict bands FAIL-A/B/C/D pre-registered there):
 * K20a snapshots descs[firstInstance] as uploaded beside the CPU-side
 * expected descriptor at the sink-indirect seat, K20b joins the content
 * window's bracket count and submit serial, K20c wraps the sink draw in
 * an occlusion query. The pure helpers are executed directly; the device
 * seats exist only as wiring inside the draw/present bodies, so their
 * shape is the contract (per the repository rule for such seats).
 */
class Discrim1494K20ContractTest {

    @Test
    void k20DescPureHelpers() {
        int[] zero = new int[Discrim1494PresentProbe.K20_DESC_WORDS];
        assertTrue(Discrim1494PresentProbe.k20DescAllZero(zero));
        assertFalse(Discrim1494PresentProbe.k20DescAllZero(null));
        int[] desc = zero.clone();
        desc[8] = 5;
        desc[9] = 7;
        assertFalse(Discrim1494PresentProbe.k20DescAllZero(desc));
        assertEquals(12L, Discrim1494PresentProbe.k20DescQuadTotal(desc));
        assertEquals(-1L, Discrim1494PresentProbe.k20DescQuadTotal(null));
        assertTrue(Discrim1494PresentProbe.k20DescMatches(desc, desc.clone()));
        int[] other = desc.clone();
        other[3] = 1;
        assertFalse(Discrim1494PresentProbe.k20DescMatches(desc, other));
        assertFalse(Discrim1494PresentProbe.k20DescMatches(desc, null));
        assertEquals(-1, Discrim1494PresentProbe.k20DescFirstDiff(desc, desc.clone()));
        assertEquals(3, Discrim1494PresentProbe.k20DescFirstDiff(desc, other));
        assertEquals(-1, Discrim1494PresentProbe.k20DescFirstDiff(desc, null));
        assertEquals("NA", Discrim1494PresentProbe.k20DescWordsText(null));
        assertTrue(Discrim1494PresentProbe.k20DescWordsText(desc).startsWith("0,0,0,0,0,0,0,0,5,7"));
    }

    @Test
    void k20BracketCountJoinsOnCb() {
        long[] cbs = {0xAL, 0xBL, 0xAL, 0xAL};
        assertEquals(3, Discrim1494PresentProbe.k20BracketCount(cbs, 4, 0xAL));
        assertEquals(1, Discrim1494PresentProbe.k20BracketCount(cbs, 4, 0xBL));
        assertEquals(0, Discrim1494PresentProbe.k20BracketCount(cbs, 4, 0L),
                "a zero CB never joins");
        assertEquals(0, Discrim1494PresentProbe.k20BracketCount(cbs, 0, 0xAL));
    }

    private static String sourceOf(String relative) throws IOException {
        Path here = Paths.get("").toAbsolutePath();
        Path p = here.resolve("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/" + relative);
        if (!Files.exists(p)) {
            p = here.resolve("src/main/java/org/soutalab/facet/vulkan/" + relative);
        }
        return Files.readString(p);
    }

    @Test
    void auditTextCarriesK20Fields() throws IOException {
        String src = sourceOf("Discrim1494PresentProbe.java");
        assertTrue(src.contains("k20DescWords="), "K20a words must ride the audit text");
        assertTrue(src.contains("k20DescExpectedWords="),
                "K20a expected words must ride the audit text so a mismatch is self-locating");
        assertTrue(src.contains("k20DescFirstDiff="),
                "K20a first differing word must ride the audit text");
        assertTrue(src.contains("k20DescGen="), "K20a generation must ride the audit text");
        assertTrue(src.contains("k20DescMatch="), "K20a match must ride the audit text");
        assertTrue(src.contains("k20Bracket="), "K20b bracket must ride the audit text");
        assertTrue(src.contains("k20SubmitSerial="), "K20b serial must ride the audit text");
        assertTrue(src.contains("k20SubmittedBeforePresent="),
                "K20b submitted flag must ride the audit text");
        assertTrue(src.contains("k20Fragments="), "K20c fragments must ride the audit text");
        assertTrue(src.contains("auditK20Text"), "the K20 text must join the audit snapshot");
    }

    @Test
    void sinkSeatNotesK20DescAndOcclusion() throws IOException {
        String lane1 = sourceOf("terrain/lane1/Lane1TerrainFrontend.java");
        assertTrue(lane1.contains("noteK20Desc"),
                "the sink-indirect seat must snapshot the descriptor");
        // facet-1494seat289-1219: the expected side must be read from the
        // stable slot table. store.descriptors() is key-ordered; indexing it
        // by section slot made k20DescMatch=false an instrument artifact.
        assertTrue(lane1.contains("store.slotDescriptor(s)"),
                "the K20a expected descriptor must come from the slot table");
        String store = sourceOf("terrain/lane1/TerrainSectionStore.java");
        assertTrue(store.contains("slotDescriptor(int slot)"),
                "the store must expose a slot-indexed descriptor accessor");
        assertTrue(lane1.contains("k20Occlusion.begin"),
                "the sink-indirect seat must open the occlusion query");
        assertTrue(lane1.contains("k20Occlusion.pollAndReset"),
                "the cull seat must poll/reset the occlusion query");
        String probe = sourceOf("terrain/lane1/K20OcclusionProbe.java");
        assertTrue(probe.contains("VK_QUERY_TYPE_OCCLUSION"),
                "K20c must be a real occlusion query");
        assertTrue(probe.contains("noteK20Fragments"),
                "K20c must note its fragment count into the probe");
    }
}
