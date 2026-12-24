package org.soutalab.facet.impl.render.producer;

import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.TextComponentString;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for {@link SignTextCache#formatted} eviction: past the limit, the <em>eldest</em> quarter
 * leaves, as the class documents. The formatted cache is an {@code IdentityHashMap} (components enter
 * by identity - value equality is unusable, see {@link SignTextCache}), and an identity map iterates
 * in identity-hash order, so evicting from its key set dropped an arbitrary quarter: entries a sign
 * was still asking for every frame could leave while long-dead ones stayed, and the survivors then
 * recomputed on their next ask. The split cache never had this problem - its
 * {@code LinkedHashMap} iterates in insertion order.
 * <p>
 * These tests execute the production cache past its limit and read the live table back (the same
 * reflective read {@code SignTextCacheTest} already uses for the report flag): exactly the eldest
 * quarter must be gone, every younger entry and the triggering entry must stay, and a second cycle
 * after re-inserting an evicted component must evict the next eldest quarter - proving the order
 * record stays in sync across evictions, re-insertions and {@link SignTextCache#invalidate}.
 */
class SignTextCacheFormattedEvictionContractTest {

    @BeforeEach
    void clearCache() {
        SignTextCache.invalidate();
    }

    @Test
    void overflowEvictsExactlyTheEldestQuarter() throws ReflectiveOperationException {
        int limit = limit();
        int quarter = limit / 4;
        List<ITextComponent> components = fill(limit);

        ITextComponent trigger = new StubComponent("trigger");
        assertEquals("trigger", SignTextCache.formatted(trigger));

        Map<?, ?> formatted = formattedTable();
        assertEquals(limit - quarter + 1, formatted.size());
        for (int i = 0; i < quarter; i++) {
            assertFalse(formatted.containsKey(components.get(i)),
                    "eldest entry " + i + " must be evicted");
        }
        for (int i = quarter; i < limit; i++) {
            assertTrue(formatted.containsKey(components.get(i)),
                    "younger entry " + i + " must survive the eviction");
        }
        assertTrue(formatted.containsKey(trigger), "the triggering entry must be cached");
    }

    @Test
    void secondCycleEvictsTheNextEldestQuarterAfterReinsertion() throws ReflectiveOperationException {
        int limit = limit();
        int quarter = limit / 4;
        List<ITextComponent> components = fill(limit);
        ITextComponent trigger = new StubComponent("trigger");
        SignTextCache.formatted(trigger);

        // An evicted component asked again is a miss and re-enters as the youngest entry; it must
        // not be evicted by the next cycle ahead of entries older than its re-insertion.
        ITextComponent reinserted = components.get(0);
        assertEquals("sign 0", SignTextCache.formatted(reinserted));

        // Refill to the limit, then trigger the second eviction.
        Map<?, ?> formatted = formattedTable();
        List<ITextComponent> refill = new ArrayList<>();
        while (formatted.size() < limit) {
            ITextComponent extra = new StubComponent("refill " + refill.size());
            refill.add(extra);
            SignTextCache.formatted(extra);
        }
        ITextComponent secondTrigger = new StubComponent("second trigger");
        SignTextCache.formatted(secondTrigger);

        assertEquals(limit - quarter + 1, formatted.size());
        for (int i = quarter; i < 2 * quarter; i++) {
            assertFalse(formatted.containsKey(components.get(i)),
                    "next-eldest entry " + i + " must be evicted in the second cycle");
        }
        for (int i = 2 * quarter; i < limit; i++) {
            assertTrue(formatted.containsKey(components.get(i)),
                    "younger entry " + i + " must survive the second eviction");
        }
        assertTrue(formatted.containsKey(trigger), "first trigger is younger than the second quarter");
        assertTrue(formatted.containsKey(reinserted), "re-inserted entry counts from its re-insertion");
        for (ITextComponent extra : refill) {
            assertTrue(formatted.containsKey(extra), "refill entries are the youngest and must survive");
        }
        assertTrue(formatted.containsKey(secondTrigger), "the second triggering entry must be cached");
    }

    @Test
    void invalidateDropsTheOrderRecordWithTheTable() throws ReflectiveOperationException {
        int limit = limit();
        List<ITextComponent> components = fill(limit);

        SignTextCache.invalidate();
        assertEquals(0, formattedTable().size());

        // Refilling after invalidation must evict by the new insertion order alone: no stale order
        // record may evict a live entry early or spare an eldest one.
        List<ITextComponent> secondFill = fill(limit);
        ITextComponent trigger = new StubComponent("trigger");
        SignTextCache.formatted(trigger);

        Map<?, ?> formatted = formattedTable();
        int quarter = limit / 4;
        assertEquals(limit - quarter + 1, formatted.size());
        for (int i = 0; i < quarter; i++) {
            assertFalse(formatted.containsKey(secondFill.get(i)),
                    "eldest entry " + i + " of the second fill must be evicted");
        }
        for (int i = quarter; i < limit; i++) {
            assertTrue(formatted.containsKey(secondFill.get(i)),
                    "younger entry " + i + " of the second fill must survive");
        }
        for (ITextComponent stale : components) {
            assertFalse(formatted.containsKey(stale), "no pre-invalidation entry may come back");
        }
    }

    @Test
    void sameTextDistinctComponentsKeepSeparateEntries() throws ReflectiveOperationException {
        ITextComponent first = new StubComponent("same");
        ITextComponent second = new StubComponent("same");

        assertEquals("same", SignTextCache.formatted(first));
        assertEquals("same", SignTextCache.formatted(second));

        Map<?, ?> formatted = formattedTable();
        assertEquals(2, formatted.size(), "identity keying: equal text, distinct components, two entries");
        assertTrue(formatted.containsKey(first));
        assertTrue(formatted.containsKey(second));
    }

    /**
     * A component whose formatted answer is its plain text. Vanilla
     * {@code getFormattedText} appends formatting/reset codes around the text, which is
     * not what this contract pins - eviction order is - so the stub keeps the cached
     * answer exactly the text the assertions name, while the cache itself (identity
     * keying, limit, eviction) executes for real.
     */
    private static final class StubComponent extends TextComponentString {
        private final String text;

        StubComponent(String text) {
            super(text);
            this.text = text;
        }

        @Override
        public String getFormattedText() {
            return text;
        }
    }

    private static List<ITextComponent> fill(int count) {
        List<ITextComponent> components = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ITextComponent component = new StubComponent("sign " + i);
            components.add(component);
            assertEquals("sign " + i, SignTextCache.formatted(component));
        }
        return components;
    }

    private static int limit() throws ReflectiveOperationException {
        Field field = SignTextCache.class.getDeclaredField("LIMIT");
        field.setAccessible(true);
        return field.getInt(null);
    }

    private static Map<?, ?> formattedTable() throws ReflectiveOperationException {
        Field field = SignTextCache.class.getDeclaredField("FORMATTED");
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }
}
