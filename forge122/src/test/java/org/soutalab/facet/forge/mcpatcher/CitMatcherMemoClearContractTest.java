package org.soutalab.facet.forge.mcpatcher;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CitItemView;
import org.soutalab.facet.core.mcpatcher.CitMatcher;
import org.soutalab.facet.core.mcpatcher.CitRule;
import org.soutalab.facet.core.mcpatcher.McPatcherPackIndex;

/**
 * Contracts for dropping {@link CitMatcher}'s sorted-rule memo when the live
 * pack is cleared or replaced. {@code citArmorTexture} returns early on empty
 * rules, so without an explicit clear the removed pack's rule list, sorted
 * order and normalized item ids stayed strongly reachable from the static
 * memo until another pack resolved.
 */
class CitMatcherMemoClearContractTest {

    private static CitRule rule(CitRule.Type type, String item, int weight, String sourceName) {
        return new CitRule(type, item == null ? List.of() : List.of(item), "t", Map.of(), null,
                0, Integer.MAX_VALUE, false, null, 0, Integer.MAX_VALUE,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), Map.of(), weight, sourceName);
    }

    private static CitItemView stack(String item) {
        return new CitItemView(item, 0, 100, 1, Map.of(), Map.of());
    }

    private static Object lastSorted() throws ReflectiveOperationException {
        Field field = CitMatcher.class.getDeclaredField("lastSorted");
        field.setAccessible(true);
        return field.get(null);
    }

    private static void populateMemo() throws ReflectiveOperationException {
        CitRule rule = rule(CitRule.Type.ARMOR, "minecraft:bow", 0, "a.properties");
        List<CitRule> rules = List.copyOf(List.of(rule));
        assertSame(rule, CitMatcher.resolve(rules, CitRule.Type.ARMOR, stack("minecraft:bow")));
        assertNotNull(lastSorted(), "resolve must populate the memo before the runtime is cleared");
    }

    @AfterEach
    void clearRuntime() {
        McPatcherRuntime.clear();
    }

    @Test
    void clearDropsTheRemovedPackMemo() throws ReflectiveOperationException {
        populateMemo();
        McPatcherRuntime.clear();
        assertNull(lastSorted(), "McPatcherRuntime.clear() must drop the removed pack's memo");
    }

    @Test
    void installDropsTheReplacedPackMemo() throws ReflectiveOperationException {
        populateMemo();
        McPatcherRuntime.install(new McPatcherPackIndex(List.of(), List.of(), List.of()), null);
        assertNull(lastSorted(), "McPatcherRuntime.install() must drop the replaced pack's memo");
    }
}
