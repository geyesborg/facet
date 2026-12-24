package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 76 under #1822: the residency ledger's section table is keyed
 * primitively. {@code setSection} runs on every accepted terrain build (an
 * empty count still probes the removal of the section's previous set) and
 * {@code removeSection} on every section leaving the store, always with a
 * packed section key, so a boxed {@code HashMap<Long, int[]>} paid a Long
 * box per build/leave. The answers must stay exact: replace releases the
 * old set, an empty/null set retires the entry, unknown removals are
 * ignored, a shared texture survives one section leaving, and clear drops
 * everything.
 */
class AnimatedTextureActivityPrimitiveTableContractTest {

    // Packed-section-shaped keys, far outside the Long cache.
    private static final long A = 0x0000_0001_0002_0003L;
    private static final long B = 0xFFFF_FFF0_0002_FFFDL;
    private static final long C = 0x0000_0005_FFFF_0007L;

    private static List<Integer> activeSet(AnimatedTextureActivity activity) {
        List<Integer> out = new ArrayList<>();
        activity.forEachActive(out::add);
        return out;
    }

    @Test
    void sectionTableIsPrimitiveKeyed() throws Exception {
        Field sections = AnimatedTextureActivity.class.getDeclaredField("sections");
        sections.setAccessible(true);
        Object table = sections.get(new AnimatedTextureActivity());
        assertTrue(table instanceof Long2ObjectOpenHashMap,
                "sections must be primitive-keyed, was " + table.getClass().getName());
    }

    @Test
    void replaceEmptyAndUnknownAnswersStayExact() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(A, new int[]{7, 9});
        activity.setSection(B, new int[]{7, 11});
        assertEquals(List.of(7, 9, 11), activeSet(activity));
        assertEquals(2, activity.sectionCount());

        // Rebuild replacing the set releases the old indices, keeps the shared one.
        activity.setSection(A, new int[]{9, 13});
        assertEquals(List.of(7, 9, 11, 13), activeSet(activity));
        assertEquals(2, activity.sectionCount());

        // Empty count retires the entry (the every-build probe for a section
        // whose new mesh samples no animated texture).
        activity.setSection(B, new int[]{7, 11}, 0);
        assertEquals(List.of(9, 13), activeSet(activity));
        assertEquals(1, activity.sectionCount());

        // Null set and unknown removal are no-ops beyond retiring nothing.
        activity.setSection(C, null);
        activity.removeSection(C);
        activity.removeSection(B);
        assertEquals(List.of(9, 13), activeSet(activity));
        assertEquals(1, activity.sectionCount());
        assertFalse(activity.isActive(7));
        assertTrue(activity.isActive(9));
    }

    @Test
    void countedScratchIsCopiedAndClearDropsEverything() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        int[] scratch = {7, 9, 99};
        activity.setSection(A, scratch, 2);
        scratch[0] = 42;
        assertEquals(List.of(7, 9), activeSet(activity),
                "only the first count entries, copied, form the set");

        for (long i = 0; i < 500; i++) {
            activity.setSection(0x1000_0000L + i * 0x1_0000L, new int[]{7});
        }
        assertEquals(501, activity.sectionCount());
        assertEquals(2, activity.activeCount());

        activity.clear();
        assertEquals(0, activity.sectionCount());
        assertEquals(0, activity.activeCount());
        assertEquals(List.of(), activeSet(activity));

        // Still usable after clear, same keys included.
        activity.setSection(A, new int[]{11});
        assertEquals(List.of(11), activeSet(activity));
        activity.removeSection(A);
        assertEquals(List.of(), activeSet(activity));
    }
}
