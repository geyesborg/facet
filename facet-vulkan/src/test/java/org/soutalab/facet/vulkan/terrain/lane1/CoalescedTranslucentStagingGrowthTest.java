package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Runs the production builder of the sorted translucent pass with more sections than its
 * staging arrays hold. The arrays grow while the pass is being built, and what was already
 * built must survive that; otherwise the water drawn first is missing for that frame.
 */
class CoalescedTranslucentStagingGrowthTest {

    private static final int QUADS = 2;

    @Test
    void recordsAndIndicesSurviveGrowthInTheMiddleOfAPass() throws Exception {
        Object frontend = frontend();
        for (int sections : new int[] {1, 3, 9, 40, 200}) {
            assertPassIsComplete(frontend, sections, sections % 2 == 0);
        }
    }

    private static void assertPassIsComplete(Object frontend, int sections, boolean general) throws Exception {
        int[] packed = new int[sections * 4];
        for (int s = 0; s < sections; s++) {
            packed[s * 4] = QUADS * 6;
            packed[s * 4 + 1] = s * 10;
            packed[s * 4 + 2] = s;
            packed[s * 4 + 3] = general ? 1 : 0;
        }
        ((int[]) field("sortedIndexCursor").get(frontend))[0] = 0;
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment records = arena.allocate(sections * 20L, 4L);
            MemorySegment indices = arena.allocate(sections * QUADS * 6L * Short.BYTES, 4L);
            Method build = Lane1TerrainFrontend.class.getDeclaredMethod("facet$stageCoalescedTranslucent",
                    int.class, boolean.class, int[].class, int.class, int.class, int.class,
                    MemorySegment.class, MemorySegment.class);
            build.setAccessible(true);
            assertTrue((boolean) build.invoke(frontend, 0, general, packed, 0, sections, 0, records, indices));
            assertEquals(sections, field("coalescedCmdCount").getInt(frontend));
            short[] quad = new short[6];
            for (int s = 0; s < sections; s++) {
                String at = "section " + s + " of " + sections;
                int[] expected = {QUADS * 6, 1, s * QUADS * 6, s * 40, s};
                for (int w = 0; w < expected.length; w++) {
                    assertEquals(expected[w], records.get(ValueLayout.JAVA_INT, s * 20L + w * 4L), at + " word " + w);
                }
                for (int q = 0; q < QUADS; q++) {
                    Lane1TerrainFrontend.fillSortedQuad(quad, 0, q * 4, general);
                    for (int i = 0; i < quad.length; i++) {
                        long offset = ((s * QUADS + q) * 6L + i) * Short.BYTES;
                        assertEquals(quad[i], indices.get(ValueLayout.JAVA_SHORT, offset), at + " quad " + q + " index " + i);
                    }
                }
            }
        }
    }

    /** The builder touches no device, so a frontend without one, holding only its staging fields, can run it. */
    private static Object frontend() throws Exception {
        Object frontend = TestInstances.allocate(Lane1TerrainFrontend.class);
        field("tdsIndirectScratch").set(frontend, new int[0]);
        field("tdsSortedScratch").set(frontend, new short[0]);
        field("sortedIndexCursor").set(frontend, new int[1]);
        return frontend;
    }

    private static Field field(String name) throws Exception {
        Field field = Lane1TerrainFrontend.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }
}
