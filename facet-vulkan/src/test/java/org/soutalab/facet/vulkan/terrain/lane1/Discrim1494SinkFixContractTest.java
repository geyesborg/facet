package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract test for the #1494 sinkDraw fix (facet-1494sinkfix-1219).
 *
 * <p>Verdict chain: the PR #2085 acceptance leg (facet-1494accept-1219)
 * reproduced the pause-open pure-black frame (BLACK_AUDIT present=0
 * frame=89, blackPixels 921600/921600, VUID-01197=0), and the static
 * re-analysis (facet-1494bandb2-1219) separated branch (b): the seq337
 * content window's single Lane 1 draw did not come through the
 * PR #2085-guarded {@code drawPass}; it came from the CPU DrawSink seat
 * {@code sinkDraw}'s indirect staging - one staged batch, vertices
 * hardcoded 0 / instances 1 in the K19 identity - reached on the
 * pause-open frame because the GPU cull arm had lapsed for that frame.
 *
 * <p>The fix has three parts, all pinned here:
 * <ul>
 *   <li>{@code compactIndirectStage} (executed directly below) stages
 *   only commands that carry vertices, compacted in order: a
 *   zero-indexCount command produces no fragments on any driver, so
 *   dropping it cannot change a correct frame, and a run of only
 *   zero-vertex commands stages nothing, so {@code sinkDraw} issues no
 *   {@code vkCmdDrawIndexedIndirect} for it at all - the empty draw can
 *   no longer become a window's only recorded draw.</li>
 *   <li>The bandb2 PREREG seat-tag instrument: the three Lane 1 seats
 *   note their K19 identity with distinct seat tags (GPUCULL /
 *   SINK_INDIRECT / SINK_DIRECT) and the sink-indirect seat also notes
 *   its first staged command's packed indexCount / firstInstance, so a
 *   successor leg names the seat and the staged command directly.</li>
 *   <li>The direct fallback seat applies the same zero-vertex
 *   suppression (wiring check below; the seat is device-bound, so no
 *   device-free call can execute it - the code's shape is the contract,
 *   per the repository rule).</li>
 * </ul>
 */
class Discrim1494SinkFixContractTest {

    /** Packed command layout: indexCount, firstQuad, slot, stream. */
    private static int[] packed(int... words) {
        return words;
    }

    @Test
    void compactStageDropsZeroVertexCommandsInOrder() {
        // Commands: (idx 12, quad 3, slot 5), (idx 0, quad 9, slot 6),
        // (idx 6, quad 1, slot 7), staged from offset 1 with count 3 -
        // the middle command is the zero-vertex one.
        int[] packed = packed(
                99, 0, 0, 0,
                12, 3, 5, 0,
                0, 9, 6, 0,
                6, 1, 7, 1);
        int[] stage = new int[15];
        int staged = Lane1TerrainFrontend.compactIndirectStage(packed, 1, 3, stage);
        assertEquals(2, staged, "only the two vertex-carrying commands are staged");
        // Record layout: indexCount, instanceCount=1, firstIndex=0,
        // vertexOffset=firstQuad*4, firstInstance=slot.
        assertEquals(12, stage[0]);
        assertEquals(1, stage[1]);
        assertEquals(0, stage[2]);
        assertEquals(12, stage[3]);
        assertEquals(5, stage[4]);
        assertEquals(6, stage[5]);
        assertEquals(1, stage[6]);
        assertEquals(0, stage[7]);
        assertEquals(4, stage[8]);
        assertEquals(7, stage[9]);
    }

    @Test
    void compactStageOfOnlyZeroVertexCommandsStagesNothing() {
        // The defect shape: a single staged command carrying no vertices.
        int[] packed = packed(0, 4, 2, 0);
        int[] stage = new int[5];
        assertEquals(0, Lane1TerrainFrontend.compactIndirectStage(packed, 0, 1, stage),
                "a zero-vertex-only run stages no indirect record, so no draw is issued");
    }

    @Test
    void compactStageWithoutZeroCommandsIsIdentity() {
        int[] packed = packed(6, 0, 1, 0, 18, 2, 3, 1);
        int[] stage = new int[10];
        assertEquals(2, Lane1TerrainFrontend.compactIndirectStage(packed, 0, 2, stage));
        assertEquals(6, stage[0]);
        assertEquals(18, stage[5]);
    }

    @Test
    void firstNonZeroCommandFindsTheStagedIdentity() {
        int[] packed = packed(0, 4, 2, 0, 0, 5, 3, 0, 24, 6, 8, 1);
        assertEquals(2, Lane1TerrainFrontend.firstNonZeroCommand(packed, 0, 3));
        assertEquals(-1, Lane1TerrainFrontend.firstNonZeroCommand(packed, 0, 2),
                "a range of only zero-vertex commands has no staged identity");
        assertEquals(2, Lane1TerrainFrontend.firstNonZeroCommand(packed, 1, 2));
    }

    @Test
    void sinkDrawWiresSuppressionAndSeatTags() throws IOException {
        String src = sourceOf("Lane1TerrainFrontend.java");
        int sink = src.indexOf("private void sinkDraw(");
        assertTrue(sink >= 0, "sinkDraw body must exist");
        int sinkEnd = src.indexOf("static void fillIndirectRecord", sink);
        assertTrue(sinkEnd > sink, "sinkDraw body must end before fillIndirectRecord");
        String body = src.substring(sink, sinkEnd);
        assertTrue(body.contains("compactIndirectStage(packed, index, count, stage)"),
                "the indirect staging must go through the compacting stage");
        assertTrue(body.contains("K19_SEAT_SINK_INDIRECT"),
                "the indirect seat must note its K19 seat tag");
        assertTrue(body.contains("K19_SEAT_SINK_DIRECT"),
                "the direct seat must note its K19 seat tag");
        int directDraw = body.indexOf("vkCmdDrawIndexed(cmd");
        assertTrue(directDraw > 0, "the direct fallback draw must exist");
        String directSeat = body.substring(Math.max(0, directDraw - 600), directDraw);
        assertTrue(directSeat.contains("packed[command] == 0"),
                "the direct seat must skip zero-vertex commands before issuing");
    }

    @Test
    void drawPassNotesGpuCullSeatTag() throws IOException {
        String src = sourceOf("Lane1TerrainFrontend.java");
        int drawPass = src.indexOf("public void drawPass(VulkanCommandStream stream, TerrainPassKind kind, int layer,");
        assertTrue(drawPass >= 0, "drawPass body must exist");
        int issue = src.indexOf("vkCmdDrawIndexedIndirectCount", drawPass);
        String seat = src.substring(drawPass, issue);
        assertTrue(seat.contains("K19_SEAT_GPUCULL"),
                "the GPU-cull seat must note its K19 seat tag before issuing");
    }

    private static String sourceOf(String name) throws IOException {
        String repoRelative = "facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/" + name;
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return Files.readString(direct);
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return Files.readString(fromModule);
        }
        throw new IllegalStateException("cannot locate " + repoRelative);
    }
}
