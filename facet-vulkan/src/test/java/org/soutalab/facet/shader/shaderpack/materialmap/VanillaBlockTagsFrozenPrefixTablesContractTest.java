package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * The colour/wood prefix tables {@link VanillaBlockTags} expands into
 * the wool, carpet, stained-glass, leaves, planks and other families
 * are frozen lists in legacy meta / registration order, not bare
 * arrays a holder could rewrite. The order is pinned twice: on the
 * tables themselves and through the public {@code expand} members
 * (flattening off, so members read as the modern ids the tables
 * produced).
 */
class VanillaBlockTagsFrozenPrefixTablesContractTest {

    private static final List<String> COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private static final List<String> WOODS = List.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak");

    @SuppressWarnings("unchecked")
    private static List<String> table(String name) throws Exception {
        Field field = VanillaBlockTags.class.getDeclaredField(name);
        field.setAccessible(true);
        Object value = field.get(null);
        assertInstanceOf(List.class, value,
                name + " must be a frozen list, not a writable array");
        return (List<String>) value;
    }

    private static List<String> memberNames(String tag) {
        List<BlockEntry> members = VanillaBlockTags.expand(
                new TagEntry(new NamespacedId("minecraft", tag), Map.of()), false);
        return members.stream().map(e -> e.getId().getName()).toList();
    }

    @Test
    void prefixTablesAreFrozenInMetaAndRegistrationOrder() throws Exception {
        List<String> colors = table("COLORS");
        List<String> woods = table("WOODS");
        assertEquals(COLORS, colors);
        assertEquals(WOODS, woods);
        assertThrows(UnsupportedOperationException.class, () -> colors.set(0, "black"));
        assertThrows(UnsupportedOperationException.class, () -> colors.add("white"));
        assertThrows(UnsupportedOperationException.class, () -> woods.remove(0));
    }

    @Test
    void expandedFamiliesKeepTableOrder() {
        assertEquals(COLORS.stream().map(c -> c + "_wool").toList(), memberNames("wool"));
        assertEquals(COLORS.stream().map(c -> c + "_carpet").toList(),
                memberNames("wool_carpets"));
        assertEquals(COLORS.stream().map(c -> c + "_stained_glass_pane").toList(),
                memberNames("stained_glass_panes"));
        assertEquals(WOODS.stream().map(w -> w + "_stairs").toList(), memberNames("wooden_stairs"));
        assertEquals(WOODS.stream().map(w -> w + "_planks").toList(), memberNames("planks"));
        assertEquals(WOODS.stream().map(w -> w + "_sapling").toList(),
                memberNames("saplings"));
    }
}
