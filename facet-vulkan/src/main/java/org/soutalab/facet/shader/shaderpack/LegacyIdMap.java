package org.soutalab.facet.shader.shaderpack;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import org.soutalab.facet.shader.shaderpack.materialmap.BlockEntry;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * Default contents of the numeric block-id map, used when a shader pack
 * ships no {@code block.properties} of its own.
 *
 * <p>Each entry binds one legacy numeric id (the pre-flattening ids that
 * old packs hard-code in their shaders) to the modern block names that
 * should report that id. The table is deliberately small: only the ids
 * packs actually test for, not a full registry dump. Colour and wood
 * families are expanded from their prefix tables instead of being
 * spelled out sixteen and six times.
 */
public class LegacyIdMap {
    /** Dye colours in metadata order; index is the legacy meta value. */
    private static final List<String> COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    /** Wood types in the order the leaves family is registered. */
    private static final List<String> WOOD_TYPES = List.of(
            "oak", "birch", "jungle", "spruce", "acacia", "dark_oak");

    public static void addLegacyValues(Int2ObjectMap<List<BlockEntry>> blockIdMap) {
        put(blockIdMap, 1, "stone", "granite", "diorite", "andesite");
        put(blockIdMap, 2, "grass_block");

        // Mossy cobblestone is the other cobblestone-family block
        // (its own legacy id was 48); without it mossy cobblestone
        // reported no id while plain cobblestone reported 4, the
        // same gap beetroots had among the field crops below.
        put(blockIdMap, 4, "cobblestone", "mossy_cobblestone");

        put(blockIdMap, 50, "torch");
        put(blockIdMap, 89, "glowstone");

        // Only the lit redstone torch is bound (76); the unlit variant
        // (75) has no entry, like the lamp pair below. The entry is
        // narrowed by lit=true because the plain modern name flattens
        // to both runtime halves (redstone_torch and
        // unlit_redstone_torch), which would report the emissive id
        // for the dark torch too.
        blockIdMap.put(76, List.of(new BlockEntry(
                new NamespacedId("minecraft", "redstone_torch"),
                Collections.emptySet(), Map.of("lit", "true"))));

        // Only the lit lamp is bound; the unlit variant (123) has no entry.
        // The runtime name is lit_redstone_lamp: redstone_lamp is the unlit
        // block, so naming it reported the emissive id for the dark lamp.
        put(blockIdMap, 124, "lit_redstone_lamp");

        put(blockIdMap, 12, "sand");
        put(blockIdMap, 24, "sandstone");

        put(blockIdMap, 41, "gold_block");
        put(blockIdMap, 42, "iron_block");
        put(blockIdMap, 57, "diamond_block");
        // A negative id is intentional: some packs test emerald against
        // -123, a quirk inherited from the old shadersmod numbering.
        put(blockIdMap, -123, "emerald_block");

        putExpanded(blockIdMap, 35, COLORS, "_wool");

        // Fluids bind under their still ids (9/11), not the flowing ids
        // (8/10): packs that only test the still id would otherwise miss
        // flowing water and lava entirely.
        put(blockIdMap, 9, "water");
        put(blockIdMap, 11, "lava");
        put(blockIdMap, 79, "ice");

        putExpanded(blockIdMap, 18, WOOD_TYPES, "_leaves");

        // Plain glass and pane are the unstained members of the two
        // families below (their own legacy ids, 20 and 102); without
        // them plain glass reported no id while every stained colour
        // reported 95/160.
        put(blockIdMap, 20, "glass");
        put(blockIdMap, 102, "glass_pane");
        putExpanded(blockIdMap, 95, COLORS, "_stained_glass");
        putExpanded(blockIdMap, 160, COLORS, "_stained_glass_pane");

        // Short plants share one id. Fern is the other 1.12.2
        // tallgrass meta (2, beside grass at 1); without it fern
        // reported no id while grass reported 31.
        put(blockIdMap, 31, "grass", "fern", "seagrass", "sweet_berry_bush");

        // The wheat id also covers the other field crops. Beetroots
        // is the fourth one (its own legacy id was 207, as carrots
        // and potatoes were 141/142); without it beetroots reported
        // no id while the other three reported 59.
        put(blockIdMap, 59, "wheat", "carrots", "potatoes", "beetroots");

        // Small flowers.
        put(blockIdMap, 37, "dandelion", "poppy", "blue_orchid", "allium",
                "azure_bluet", "red_tulip", "pink_tulip", "white_tulip",
                "orange_tulip", "oxeye_daisy", "cornflower",
                "lily_of_the_valley", "wither_rose");

        // Tall plants, seagrass included.
        put(blockIdMap, 175, "sunflower", "lilac", "tall_grass", "large_fern",
                "rose_bush", "peony", "tall_seagrass");

        put(blockIdMap, 51, "fire");
        put(blockIdMap, 111, "lily_pad");
    }

    /**
     * Binds one numeric id to an explicit list of modern block names.
     * Frozen like the parsed block map's lists: {@code IdMap} hands this
     * table out through {@code getBlockProperties()} behind only an
     * unmodifiable map, so a settable {@code Arrays.asList} here would
     * let one holder rewrite a legacy id's blocks for every later reader
     * of the same map.
     */
    private static void put(Int2ObjectMap<List<BlockEntry>> blockIdMap, int id, String... names) {
        BlockEntry[] entries = new BlockEntry[names.length];
        for (int i = 0; i < names.length; i++) {
            entries[i] = block(names[i]);
        }
        blockIdMap.put(id, List.of(entries));
    }

    /** Binds one numeric id to a whole prefix family (colours, woods). */
    private static void putExpanded(Int2ObjectMap<List<BlockEntry>> blockIdMap, int id,
                                    List<String> prefixes, String suffix) {
        List<BlockEntry> entries = new ArrayList<>(prefixes.size());
        for (String prefix : prefixes) {
            entries.add(block(prefix + suffix));
        }
        // Frozen copy, for the same reason as put(): the expanded
        // families are handed out in the same table.
        blockIdMap.put(id, List.copyOf(entries));
    }

    private static BlockEntry block(String name) {
        return new BlockEntry(new NamespacedId("minecraft", name), Collections.emptySet());
    }
}
