package org.soutalab.facet.core.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * Contracts for lazy CIT item-view halves: the enchantment and NBT
 * maps are built only when a rule that passed item/damage/stack
 * actually carries those conditions, the built maps and every match
 * result are identical to the eager view, and cached regex compiles
 * keep match, non-match and invalid-regex refusal outcomes.
 */
class CitLazyViewContractTest {

    private static CitRule rule(List<String> items, List<Integer> enchantmentIds,
            Map<String, Integer> enchantmentNameLevels, Map<String, String> nbt,
            int weight, String sourceName) {
        return new CitRule(CitRule.Type.ARMOR, items, "t", Map.of(), null,
                0, Integer.MAX_VALUE, false, null, 0, Integer.MAX_VALUE,
                List.of(), List.of(), enchantmentIds,
                enchantmentIds.isEmpty() ? List.of() : List.of(3),
                List.of(), List.of(), nbt, weight, sourceName, enchantmentNameLevels);
    }

    private static CitRule plain(String item, int weight, String sourceName) {
        return rule(item == null ? List.of() : List.of(item),
                List.of(), Map.of(), Map.of(), weight, sourceName);
    }

    private static final class CountingView {
        final AtomicInteger enchantmentBuilds = new AtomicInteger();
        final AtomicInteger nbtBuilds = new AtomicInteger();
        final CitItemView view;

        CountingView(String itemId) {
            view = CitItemView.lazy(itemId, 0, 100, 1,
                    () -> {
                        enchantmentBuilds.incrementAndGet();
                        return new CitItemView.Enchantments(
                                Map.of(16, 5), Map.of("minecraft:sharpness", 5));
                    },
                    () -> {
                        nbtBuilds.incrementAndGet();
                        return Map.of("display", Map.of("Name", "Excalibur"), "lvl", 5);
                    });
        }
    }

    @Test
    void halvesAreNotBuiltWhenNoEvaluatedRuleNeedsThem() {
        CitRule plain = plain("diamond_chestplate", 0, "plain.properties");
        CountingView matching = new CountingView("minecraft:diamond_chestplate");
        assertSame(plain, CitMatcher.resolve(
                List.copyOf(List.of(plain)), CitRule.Type.ARMOR, matching.view));
        assertEquals(0, matching.enchantmentBuilds.get());
        assertEquals(0, matching.nbtBuilds.get());

        // Item mismatch and wrong type never reach either half either,
        // even when the rule carries both condition kinds.
        CitRule conditioned = rule(List.of("iron_boots"), List.of(16),
                Map.of("minecraft:sharpness", 4),
                Map.of("display.Name", "regex:Excal.*"), 9, "conditioned.properties");
        CountingView mismatched = new CountingView("minecraft:diamond_chestplate");
        assertNull(CitMatcher.resolve(
                List.copyOf(List.of(conditioned)), CitRule.Type.ARMOR, mismatched.view));
        assertNull(CitMatcher.resolve(
                List.copyOf(List.of(conditioned)), CitRule.Type.ITEM, mismatched.view));
        assertEquals(0, mismatched.enchantmentBuilds.get());
        assertEquals(0, mismatched.nbtBuilds.get());
    }

    @Test
    void eachHalfBuildsOnceOnlyForItsOwnConditionKind() {
        CitRule enchantOnly = rule(List.of("diamond_chestplate"), List.of(16),
                Map.of("minecraft:sharpness", 4), Map.of(), 0, "enchant.properties");
        CountingView enchantView = new CountingView("minecraft:diamond_chestplate");
        assertSame(enchantOnly, CitMatcher.resolve(
                List.copyOf(List.of(enchantOnly)), CitRule.Type.ARMOR, enchantView.view));
        assertSame(enchantOnly, CitMatcher.resolve(
                List.copyOf(List.of(enchantOnly)), CitRule.Type.ARMOR, enchantView.view));
        assertEquals(1, enchantView.enchantmentBuilds.get(), "built once, then held");
        assertEquals(0, enchantView.nbtBuilds.get());

        CitRule nbtOnly = rule(List.of("diamond_chestplate"), List.of(), Map.of(),
                Map.of("display.Name", "regex:Excal.*", "lvl", "range:1-9"),
                0, "nbt.properties");
        CountingView nbtView = new CountingView("minecraft:diamond_chestplate");
        assertSame(nbtOnly, CitMatcher.resolve(
                List.copyOf(List.of(nbtOnly)), CitRule.Type.ARMOR, nbtView.view));
        assertEquals(0, nbtView.enchantmentBuilds.get());
        assertEquals(1, nbtView.nbtBuilds.get());
    }

    @Test
    void regexFormsAndInvalidRegexKeepTheirOutcomes() {
        CountingView view = new CountingView("minecraft:diamond_chestplate");
        String[][] cases = {
                {"regex:Excal.*", "true"},
                {"regex:excal.*", "false"},
                {"iregex:excal.*", "true"},
                {"pattern:Excal*", "true"},
                {"ipattern:excal*", "true"},
                {"raw:regex:\"Excal.*\"", "true"},
                {"regex:[unclosed", "false"},
                {"iregex:[unclosed", "false"},
                {"raw:regex:[unclosed", "false"},
                {"!regex:Excal.*", "false"},
                {"!regex:[unclosed", "false"},
        };
        for (String[] c : cases) {
            CitRule rule = rule(List.of("diamond_chestplate"), List.of(), Map.of(),
                    Map.of("display.Name", c[0]), 0, "regex.properties");
            for (int call = 0; call < 3; call++) {
                assertEquals(Boolean.parseBoolean(c[1]), CitMatcher.matches(rule, view.view),
                        c[0] + " call " + call);
            }
        }
        assertEquals(0, view.enchantmentBuilds.get());
        assertEquals(1, view.nbtBuilds.get());
    }

    @Test
    void wildcardAndPriorityOrderAreUnchanged() {
        CitRule heavyFailing = rule(List.of(), List.of(), Map.of(),
                Map.of("display.Name", "regex:Nope.*"), 9, "a-heavy.properties");
        CitRule lightPlain = plain(null, 0, "z-light.properties");
        CountingView view = new CountingView("minecraft:iron_boots");
        assertSame(lightPlain, CitMatcher.resolve(
                List.copyOf(List.of(lightPlain, heavyFailing)),
                CitRule.Type.ARMOR, view.view));
        assertEquals(0, view.enchantmentBuilds.get());
        assertEquals(1, view.nbtBuilds.get(), "the heavy wildcard rule needed NBT");
    }

    @Test
    void lazyViewEqualsTheEagerViewWithIdenticalMaps() {
        CountingView lazy = new CountingView("minecraft:diamond_chestplate");
        CitItemView eager = new CitItemView("minecraft:diamond_chestplate", 0, 100, 1,
                Map.of(16, 5),
                Map.of("display", Map.of("Name", "Excalibur"), "lvl", 5),
                Map.of("minecraft:sharpness", 5));
        assertEquals(eager, lazy.view);
        assertEquals(eager.hashCode(), lazy.view.hashCode());
        assertEquals(eager.enchantments(), lazy.view.enchantments());
        assertEquals(eager.enchantmentNames(), lazy.view.enchantmentNames());
        assertEquals(eager.nbt(), lazy.view.nbt());

        CitItemView empty = CitItemView.lazy("minecraft:bow", 0, 100, 1, null, () -> null);
        assertTrue(empty.enchantments().isEmpty());
        assertTrue(empty.enchantmentNames().isEmpty());
        assertTrue(empty.nbt().isEmpty());
    }

    @Test
    void randomizedResolvesMatchTheEagerView() {
        String[] items = {"diamond_chestplate", "minecraft:iron_boots", "bow", null};
        String[] nbtValues = {"regex:Excal.*", "regex:Nope.*", "iregex:excalibur",
                "pattern:Ex*", "range:1-9", "5", "regex:[unclosed"};
        for (long seed = 1; seed <= 16; seed++) {
            Random random = new Random(seed);
            List<CitRule> built = new ArrayList<>();
            for (int i = 0; i < 24; i++) {
                boolean enchant = random.nextInt(3) == 0;
                boolean nbt = random.nextInt(3) == 0;
                String item = items[random.nextInt(items.length)];
                built.add(rule(item == null ? List.of() : List.of(item),
                        enchant ? List.of(16) : List.of(),
                        enchant && random.nextBoolean()
                                ? Map.of("minecraft:sharpness", 4) : Map.of(),
                        nbt ? Map.of(random.nextBoolean() ? "display.Name" : "lvl",
                                nbtValues[random.nextInt(nbtValues.length)]) : Map.of(),
                        random.nextInt(4), "r" + i + ".properties"));
            }
            CitItemView eager = new CitItemView("minecraft:diamond_chestplate", 0, 100, 1,
                    Map.of(16, 5),
                    Map.of("display", Map.of("Name", "Excalibur"), "lvl", 5),
                    Map.of("minecraft:sharpness", 5));
            for (List<CitRule> rules : List.of(List.copyOf(built), new ArrayList<>(built))) {
                CountingView lazy = new CountingView("minecraft:diamond_chestplate");
                for (int call = 0; call < 3; call++) {
                    assertSame(
                            CitMatcher.resolve(rules, CitRule.Type.ARMOR, eager),
                            CitMatcher.resolve(rules, CitRule.Type.ARMOR, lazy.view),
                            "seed " + seed + " call " + call);
                }
                assertTrue(lazy.enchantmentBuilds.get() <= 1);
                assertTrue(lazy.nbtBuilds.get() <= 1);
            }
        }
    }
}
