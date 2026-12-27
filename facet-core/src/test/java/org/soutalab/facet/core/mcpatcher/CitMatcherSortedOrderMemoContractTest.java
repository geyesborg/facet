package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.lang.management.ManagementFactory;
import java.lang.management.ThreadMXBean;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;

/**
 * Contracts for {@link CitMatcher#resolve} reusing the priority order of an unmodifiable rule list
 * (loop 20 leg 2). The live caller, {@code McPatcherRuntime.citArmorTexture}, passes the same
 * {@code List.copyOf} instance once per armor layer per entity per frame; {@code resolve} used to
 * copy and re-sort every rule of the pack on each call. These tests run the production method and
 * judge it by the rule it returns (by identity) against an independent reference that copies and
 * stable-sorts on every call, as the old body did, and by the thread's allocated bytes.
 */
class CitMatcherSortedOrderMemoContractTest {

    private static final CitRule.Type[] TYPES = {CitRule.Type.ITEM, CitRule.Type.ARMOR, CitRule.Type.ENCHANTMENT};
    private static final String[] ITEMS = {"minecraft:diamond_chestplate", "iron_boots", "minecraft:bow", "Stick"};

    private static CitRule rule(CitRule.Type type, String item, int weight, String sourceName) {
        return new CitRule(type, item == null ? List.of() : List.of(item), "t", Map.of(), null,
                0, Integer.MAX_VALUE, false, null, 0, Integer.MAX_VALUE,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), weight, sourceName);
    }

    private static CitItemView stack(String item) {
        return new CitItemView(item, 0, 100, 1, Map.of(), Map.of());
    }

    /** The old body: copy, stable sort by PRIORITY, first rule of the wanted type that matches. */
    private static CitRule reference(List<CitRule> rules, CitRule.Type type, CitItemView stack) {
        List<CitRule> sorted = new ArrayList<>(rules);
        sorted.sort(CitMatcher.PRIORITY);
        for (CitRule rule : sorted) {
            if (rule.type() == type && CitMatcher.matches(rule, stack)) {
                return rule;
            }
        }
        return null;
    }

    @Test
    void highestWeightThenSourceNameWinsOnFirstAndRepeatedCalls() {
        CitRule low = rule(CitRule.Type.ARMOR, "diamond_chestplate", 0, "a.properties");
        CitRule heavy = rule(CitRule.Type.ARMOR, "diamond_chestplate", 3, "z.properties");
        CitRule laterName = rule(CitRule.Type.ARMOR, "diamond_chestplate", 3, "zz.properties");
        List<CitRule> rules = List.copyOf(List.of(low, laterName, heavy));
        for (int call = 0; call < 3; call++) {
            assertSame(heavy, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:diamond_chestplate")),
                    "call " + call + ": weight descending, then source name ascending");
        }
        assertNull(CitMatcher.resolve(rules, CitRule.Type.ITEM, stack("minecraft:diamond_chestplate")));
        assertNull(CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:iron_boots")));
    }

    @Test
    void equalPriorityKeepsListOrderOnTheMemoisedPath() {
        // Equal weight and equal (or null == "") source name: the stable sort keeps list order.
        CitRule first = rule(CitRule.Type.ARMOR, "iron_boots", 1, null);
        CitRule second = rule(CitRule.Type.ARMOR, "iron_boots", 1, "");
        CitRule third = rule(CitRule.Type.ARMOR, "iron_boots", 1, null);
        List<CitRule> forward = List.of(first, second, third);
        List<CitRule> backward = List.of(third, second, first);
        for (int call = 0; call < 3; call++) {
            assertSame(first, CitMatcher.resolve(forward, CitRule.Type.ARMOR, stack("iron_boots")));
            assertSame(third, CitMatcher.resolve(backward, CitRule.Type.ARMOR, stack("iron_boots")));
        }
    }

    @Test
    void aMutableListIsReadAfreshOnEveryCall() {
        CitRule plain = rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "b.properties");
        List<CitRule> rules = new ArrayList<>(List.of(plain));
        assertSame(plain, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")));
        CitRule heavier = rule(CitRule.Type.ARMOR, "minecraft:bow", 9, "c.properties");
        rules.add(heavier);
        assertSame(heavier, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")),
                "a rule added to a mutable list after the first call must take part in the next one");
        rules.remove(heavier);
        assertSame(plain, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")),
                "a rule removed from a mutable list must not be served from an earlier call");
        rules.clear();
        assertNull(CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")));
    }

    @Test
    void alternatingPackListsNeverServeEachOthersOrder() {
        CitRule fromA = rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "a.properties");
        CitRule fromB = rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "b.properties");
        List<CitRule> packA = List.copyOf(List.of(fromA));
        List<CitRule> packB = List.copyOf(List.of(fromB));
        for (int round = 0; round < 4; round++) {
            assertSame(fromA, CitMatcher.resolve(packA, CitRule.Type.ARMOR, stack("minecraft:bow")));
            assertSame(fromB, CitMatcher.resolve(packB, CitRule.Type.ARMOR, stack("minecraft:bow")));
        }
    }

    @Test
    void emptyAndNullInputsBehaveAsBefore() {
        assertNull(CitMatcher.resolve(List.of(), CitRule.Type.ARMOR, stack("minecraft:bow")));
        assertNull(CitMatcher.resolve(new ArrayList<>(), CitRule.Type.ARMOR, stack("minecraft:bow")));
        assertThrows(NullPointerException.class,
                () -> CitMatcher.resolve(null, CitRule.Type.ARMOR, stack("minecraft:bow")));
        List<CitRule> withNull = new ArrayList<>();
        withNull.add(rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "a.properties"));
        withNull.add(null);
        // The old body threw from the sort's comparator; a null rule is still a NullPointerException.
        assertThrows(NullPointerException.class,
                () -> CitMatcher.resolve(withNull, CitRule.Type.ARMOR, stack("minecraft:bow")));
        List<CitRule> onlyNull = new ArrayList<>();
        onlyNull.add(null);
        assertThrows(NullPointerException.class,
                () -> CitMatcher.resolve(onlyNull, CitRule.Type.ARMOR, stack("minecraft:bow")));
    }

    @Test
    void randomizedListsMatchTheCopyAndSortReference() {
        String[] names = {null, "", "a.properties", "b.properties", "B.properties", "cit/armor/x.properties"};
        for (long seed = 1; seed <= 12; seed++) {
            Random random = new Random(seed);
            int size = random.nextInt(60);
            List<CitRule> built = new ArrayList<>();
            for (int i = 0; i < size; i++) {
                built.add(rule(TYPES[random.nextInt(TYPES.length)],
                        random.nextInt(6) == 0 ? null : ITEMS[random.nextInt(ITEMS.length)],
                        random.nextInt(4) == 0 ? random.nextInt(3) - 1 : 0,
                        names[random.nextInt(names.length)]));
            }
            List<CitRule> frozen = List.copyOf(built);
            for (int query = 0; query < 200; query++) {
                CitRule.Type type = TYPES[random.nextInt(TYPES.length)];
                CitItemView view = stack(random.nextBoolean() ? ITEMS[random.nextInt(ITEMS.length)] : "minecraft:apple");
                CitRule expected = reference(built, type, view);
                assertSame(expected, CitMatcher.resolve(frozen, type, view), "seed " + seed + " query " + query);
                assertSame(expected, CitMatcher.resolve(built, type, view), "seed " + seed + " mutable query " + query);
            }
        }
    }

    @Test
    void armorLookupsOnAFrozenItemOnlyPackAllocateNothingPerCall() {
        // A pack whose CIT rules are all item/enchantment rules: every armor layer still asks resolve, which
        // used to copy and sort all 200 rules before finding no ARMOR rule. No rule reaches matches() here,
        // so the bytes counted below are resolve's own.
        List<CitRule> built = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            built.add(rule(i % 5 == 0 ? CitRule.Type.ENCHANTMENT : CitRule.Type.ITEM, "minecraft:item_" + (i % 17),
                    i % 7 == 0 ? 2 : 0, String.format("assets/minecraft/optifine/cit/rule_%04d.properties", i)));
        }
        List<CitRule> rules = List.copyOf(built);
        CitItemView chestplate = stack("minecraft:diamond_chestplate");
        CitItemView named = stack("minecraft:item_4");
        assertNull(CitMatcher.resolve(rules, CitRule.Type.ARMOR, chestplate));
        assertSame(reference(rules, CitRule.Type.ITEM, named), CitMatcher.resolve(rules, CitRule.Type.ITEM, named));

        ThreadMXBean threads = ManagementFactory.getThreadMXBean();
        assumeTrue(threads instanceof com.sun.management.ThreadMXBean, "thread allocation accounting unavailable");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        long tid = Thread.currentThread().getId();
        int misses = 0;
        long before = accounting.getThreadAllocatedBytes(tid);
        for (int call = 0; call < 10_000; call++) {
            if (CitMatcher.resolve(rules, CitRule.Type.ARMOR, (call & 1) == 0 ? chestplate : named) == null) {
                misses++;
            }
        }
        long allocated = accounting.getThreadAllocatedBytes(tid) - before;
        assertEquals(10_000, misses);
        // Copying a 200-rule list alone is ~800 bytes a call, ~8 MB over these calls.
        assertTrue(allocated < 64 * 1024, "resolve allocated " + allocated + " bytes over 10k calls");
    }

    private static Object lastSorted() throws ReflectiveOperationException {
        Field field = CitMatcher.class.getDeclaredField("lastSorted");
        field.setAccessible(true);
        return field.get(null);
    }

    private static Object memoSource(Object memo) throws ReflectiveOperationException {
        Field field = memo.getClass().getDeclaredField("source");
        field.setAccessible(true);
        return field.get(memo);
    }

    @Test
    void clearMemoDropsTheRemovedPackList() throws ReflectiveOperationException {
        CitRule removed = rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "a.properties");
        List<CitRule> rules = List.copyOf(List.of(removed));
        CitMatcher.clearMemo();
        try {
            assertSame(removed, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")));
            Object memo = lastSorted();
            assertNotNull(memo, "resolve must memoise an unmodifiable rule list");
            assertSame(rules, memoSource(memo), "the memo holds the resolved list");
            CitMatcher.clearMemo();
            assertNull(lastSorted(), "clearMemo must release the removed pack's list");
            assertSame(removed, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")),
                    "resolve must still return the same rule after clearMemo");
            assertNotNull(lastSorted(), "resolve must rebuild the memo after clearMemo");
        } finally {
            CitMatcher.clearMemo();
        }
    }

    @Test
    void priorityOrderIsTheDocumentedOne() {
        CitRule[] rules = {
            rule(CitRule.Type.ARMOR, null, 0, "b"),
            rule(CitRule.Type.ARMOR, null, 5, "z"),
            rule(CitRule.Type.ARMOR, null, 0, null),
            rule(CitRule.Type.ARMOR, null, -1, "a"),
        };
        CitRule[] sorted = rules.clone();
        Arrays.sort(sorted, CitMatcher.PRIORITY);
        assertSame(rules[1], sorted[0]);
        assertSame(rules[2], sorted[1]);
        assertSame(rules[0], sorted[2]);
        assertSame(rules[3], sorted[3]);
        // An empty items list matches every stack, so the first rule in that order wins.
        assertSame(rules[1], CitMatcher.resolve(List.of(rules), CitRule.Type.ARMOR, stack("minecraft:anything")));
    }
}
