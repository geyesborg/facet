package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * prodwave30 (q-facet-v040-0834): the opaque plan path must hand the
 * layer's plan array straight to the sink instead of copying the whole
 * plan into the shared packed buffer on every pass (NEON-VANILLA-SEAT
 * regression 1, second half). The equivalence rests on the sink contract:
 * the only production DrawSink (Lane1TerrainFrontend.sinkDraw) reads its
 * range synchronously inside the call and neither retains nor mutates
 * the array - the same contract the walk path's packed buffer already
 * relies on, since the next pass overwrites it. These pins keep the
 * copy from creeping back and keep both sink call sites reading the
 * per-pass draw array.
 */
class Prodwave30PlanDirectContractTest {

    private static String source() throws IOException {
        Path p = Path.of("src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java");
        if (!Files.exists(p)) {
            p = Path.of("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainDrawStage.java");
        }
        return Files.readString(p);
    }

    @Test
    void planIsNeverCopiedIntoPacked() throws IOException {
        String s = source();
        assertTrue(!s.contains("System.arraycopy(opaquePlan[layer]"),
                "the per-pass whole-plan copy into packed must stay gone");
        assertTrue(s.contains("int[] drawPacked = packed;"),
                "the pass must select its draw array once");
        assertTrue(s.contains("drawPacked = opaquePlan[layer];"),
                "the plan path must select the plan array as the draw array");
    }

    @Test
    void sinkAndCompactionReadTheDrawArray() throws IOException {
        String s = source();
        assertTrue(s.contains("drawSink.draw(cmd, kind, drawPacked, 0, count);"),
                "the plain sink call must read the draw array");
        assertTrue(s.contains("drawSink.draw(cmd, kind, drawPacked, start, end - start);"),
                "the grouped sink call must read the draw array");
        assertTrue(s.contains("System.arraycopy(drawPacked, generalBase * 4, drawPacked,"),
                "compaction must operate on the draw array (walk path only:"
                        + " the plan path keeps generalCount at 0)");
    }
}
