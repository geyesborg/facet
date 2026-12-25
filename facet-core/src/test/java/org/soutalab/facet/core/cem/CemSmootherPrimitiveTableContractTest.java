package org.soutalab.facet.core.cem;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.lang.reflect.Field;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Contract tests for the CEM smoother's primitive entry table (#1822 seat 98).
 * <p>
 * Every {@code smooth(id, ...)} evaluation looked its pack-chosen id up in a boxed
 * {@code HashMap<Integer, Entry>}, allocating an {@code Integer} per evaluation for ids
 * outside the cache. facet-core has no fastutil dependency, so the entries now live in a
 * hand-rolled open-addressing table (parallel {@code int[]} keys / {@code Entry[]} values,
 * null value = empty cell, linear probing, geometric growth at half load, whole-table
 * {@code reset()} so no tombstones). These tests pin the exact meaning the boxed table
 * gave: first sight returns the target, easing follows the capped-dt alpha with the
 * up/down fade chosen by direction, ids are independent across the whole int range,
 * non-finite target/time answers the last value without creating or advancing an entry,
 * the entry cap refuses only new ids, and growth plus reset keep every entry exact.
 */
class CemSmootherPrimitiveTableContractTest {

    @Test
    void entryTableIsPrimitive() throws Exception {
        Field keys = CemSmoother.class.getDeclaredField("keys");
        assertEquals(int[].class, keys.getType());
        Field entries = CemSmoother.class.getDeclaredField("entries");
        assertEquals("Entry", entries.getType().getComponentType().getSimpleName());
        for (Field field : CemSmoother.class.getDeclaredFields()) {
            assertFalse(Map.class.isAssignableFrom(field.getType()), field.getName());
        }
    }

    @Test
    void easingIsExactAndIdsAreIndependent() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(0.0f, smoother.smooth(1000, 0.0f, 1.0f, 1.0f, 0.0), 0.0f);
        // dt 1.0 caps to 0.5, alpha = 0.5 / 1.5 = 1/3 toward 10.
        assertEquals(3.3333335f, smoother.smooth(1000, 10.0f, 1.0f, 1.0f, 1.0), 1e-6f);
        assertEquals(5.5555558f, smoother.smooth(1000, 10.0f, 1.0f, 1.0f, 1.5), 1e-6f);
        // Downward uses downSec: alpha = 0.5 / 0.75 = 2/3 toward 0.
        assertEquals(1.8518519f, smoother.smooth(1000, 0.0f, 1.0f, 0.25f, 2.0), 1e-6f);
        // A different id starts at its own target and does not disturb the first.
        assertEquals(42.0f, smoother.smooth(-7, 42.0f, 1.0f, 1.0f, 2.0), 0.0f);
        assertEquals(42.0f, smoother.smooth(-7, 42.0f, 1.0f, 1.0f, 2.0), 0.0f);
        assertEquals(2, smoother.size());
    }

    @Test
    void extremeIdsStayDistinct() {
        CemSmoother smoother = new CemSmoother();
        int[] ids = {Integer.MIN_VALUE, -1, 0, 1, Integer.MAX_VALUE};
        for (int i = 0; i < ids.length; i++) {
            assertEquals(100.0f + i, smoother.smooth(ids[i], 100.0f + i, 1.0f, 1.0f, 0.0), 0.0f);
        }
        for (int i = 0; i < ids.length; i++) {
            // Same instant: dt is not positive, so the stored value answers.
            assertEquals(100.0f + i, smoother.smooth(ids[i], -50.0f, 1.0f, 1.0f, 0.0), 0.0f);
        }
        assertEquals(ids.length, smoother.size());
    }

    @Test
    void capRefusesOnlyNewIds() {
        CemSmoother smoother = new CemSmoother(3);
        smoother.smooth(1, 1.0f, 1.0f, 1.0f, 0.0);
        smoother.smooth(2, 2.0f, 1.0f, 1.0f, 0.0);
        smoother.smooth(3, 3.0f, 1.0f, 1.0f, 0.0);
        assertThrows(IllegalStateException.class,
                () -> smoother.smooth(4, 4.0f, 1.0f, 1.0f, 0.0));
        // Existing ids keep easing at the cap, and a non-finite new id still
        // answers 0 instead of throwing, exactly as the boxed table did.
        assertEquals(1.0f, smoother.smooth(1, 1.0f, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(0.0f, smoother.smooth(4, Float.NaN, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(3, smoother.size());
        assertThrows(IllegalArgumentException.class, () -> new CemSmoother(0));
    }

    @Test
    void nonFiniteAnswersLastWithoutCreatingOrAdvancing() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(0.0f, smoother.smooth(5, Float.NaN, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(0, smoother.size());
        assertEquals(0.0f, smoother.smooth(5, 0.0f, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(0.0f, smoother.smooth(5, Float.NaN, 1.0f, 1.0f, 100.0), 0.0f);
        assertEquals(0.0f, smoother.smooth(5, 10.0f, 1.0f, 1.0f, Double.POSITIVE_INFINITY), 0.0f);
        // The clock never advanced past 0.0, so this still eases with capped dt.
        assertEquals(3.3333335f, smoother.smooth(5, 10.0f, 1.0f, 1.0f, 1.0), 1e-6f);
        assertEquals(1, smoother.size());
    }

    @Test
    void invalidFadeSnapsToTarget() {
        CemSmoother smoother = new CemSmoother();
        assertEquals(0.0f, smoother.smooth(9, 0.0f, 0.0f, 0.0f, 0.0), 0.0f);
        assertEquals(10.0f, smoother.smooth(9, 10.0f, 0.0f, 1.0f, 1.0), 0.0f);
        assertEquals(-4.0f, smoother.smooth(9, -4.0f, 1.0f, Float.NaN, 2.0), 0.0f);
    }

    @Test
    void growthAndResetKeepEveryEntryExact() {
        CemSmoother smoother = new CemSmoother(1000);
        for (int i = 0; i < 1000; i++) {
            int id = i * 37 - 5000;
            assertEquals((float) i, smoother.smooth(id, (float) i, 1.0f, 1.0f, 0.0), 0.0f);
        }
        assertEquals(1000, smoother.size());
        for (int i = 0; i < 1000; i++) {
            int id = i * 37 - 5000;
            assertEquals((float) i, smoother.smooth(id, -1.0f, 1.0f, 1.0f, 0.0), 0.0f);
        }
        assertThrows(IllegalStateException.class,
                () -> smoother.smooth(999999, 0.0f, 1.0f, 1.0f, 0.0));
        smoother.reset();
        assertEquals(0, smoother.size());
        // After reset an old id is a first sight again, at its new target.
        assertEquals(7.5f, smoother.smooth(-5000, 7.5f, 1.0f, 1.0f, 0.0), 0.0f);
        assertEquals(1, smoother.size());
    }
}
