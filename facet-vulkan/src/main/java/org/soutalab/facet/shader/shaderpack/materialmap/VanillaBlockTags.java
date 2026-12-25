package org.soutalab.facet.shader.shaderpack.materialmap;

import org.soutalab.facet.shader.shaderpack.IdMap;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The vanilla block-tag membership table {@code block.<id>=%<tag>} entries resolve
 * against. MC 1.12.2 has no data-driven tag system, so the tags a 1.13+ pack would ask
 * the live registry about are populated here with their 1.12.2 members, spelled as the
 * modern ids {@link FlatteningMap} already translates. Modded leaf blocks keep joining
 * {@code %minecraft:leaves} through the same extra-leaves supplier the literal
 * {@code minecraft:leaves} widening uses.
 */
public final class VanillaBlockTags {

    private VanillaBlockTags() {
    }

    // Frozen lists, not bare arrays: the order is the contract (colour
    // index is the legacy meta order the wool/carpet/glass families
    // expand in, wood order is the leaves/planks registration order),
    // and a bare array would leave that order writable by any holder
    // of the reference.
    private static final List<String> COLORS = List.of(
            "white", "orange", "magenta", "light_blue", "yellow", "lime", "pink", "gray",
            "light_gray", "cyan", "purple", "blue", "brown", "green", "red", "black");

    private static final List<String> WOODS = List.of(
            "oak", "spruce", "birch", "jungle", "acacia", "dark_oak");

    private static final Map<NamespacedId, List<NamespacedId>> TAGS;

    static {
        Map<String, List<String>> tags = new LinkedHashMap<>();

        putEach(tags, "leaves", suffixed(WOODS, "_leaves"));
        putEach(tags, "logs", flatten(
                suffixed(WOODS, "_log"), suffixed(WOODS, "_wood")));
        putEach(tags, "logs_that_burn", flatten(
                suffixed(WOODS, "_log"), suffixed(WOODS, "_wood")));
        // Vanilla also carries one tag per species (oak_logs and
        // friends), each holding the log, the bark block and the
        // stripped pair. There is no stripped block in 1.12.2, so the
        // stripped members flatten onto the same legacy log metas and
        // ride along, the way the crops tag carries the stems.
        for (String wood : WOODS) {
            putEach(tags, wood + "_logs", wood + "_log", wood + "_wood",
                    "stripped_" + wood + "_log", "stripped_" + wood + "_wood");
        }
        putEach(tags, "planks", suffixed(WOODS, "_planks"));
        putEach(tags, "saplings", suffixed(WOODS, "_sapling"));
        putEach(tags, "small_flowers", "dandelion", "poppy", "blue_orchid", "allium",
                "azure_bluet", "red_tulip", "orange_tulip", "white_tulip",
                "pink_tulip", "oxeye_daisy");
        putEach(tags, "tall_flowers", "sunflower", "lilac", "rose_bush", "peony");
        putEach(tags, "flowers", flatten(
                tags.get("small_flowers"), tags.get("tall_flowers")));
        putEach(tags, "wool", suffixed(COLORS, "_wool"));
        // Vanilla terracotta tag: plain plus the 16 coloured blocks; the
        // glazed variants are not members.
        putEach(tags, "terracotta", flatten(
                List.of("terracotta"), suffixed(COLORS, "_terracotta")));
        // Vanilla's carpet tag is wool_carpets; there is no vanilla
        // "carpets" tag, so a pack using the real name hit the
        // unknown-tag path and mapped nothing. Keep the old spelling
        // as an alias so packs that already resolved keep resolving.
        putEach(tags, "wool_carpets", suffixed(COLORS, "_carpet"));
        putEach(tags, "carpets", suffixed(COLORS, "_carpet"));
        putEach(tags, "stained_glass", suffixed(COLORS, "_stained_glass"));
        putEach(tags, "stained_glass_panes", suffixed(COLORS, "_stained_glass_pane"));
        putEach(tags, "impermeable", flatten(
                List.of("glass"), tags.get("stained_glass")));
        putEach(tags, "sand", "sand", "red_sand");
        putEach(tags, "dirt", "dirt", "grass_block", "coarse_dirt", "podzol",
                "mycelium", "farmland");
        // Vanilla valid_spawn is only grass_block and podzol; plain
        // dirt, coarse_dirt and mycelium are dirt-tag members above
        // but are not valid_spawn members, so they stay out. Podzol
        // flattens to dirt meta 2 only, so the tag must not widen
        // onto every dirt meta.
        putEach(tags, "valid_spawn", "grass_block", "podzol");
        putEach(tags, "ice", "ice", "packed_ice", "frosted_ice");
        putEach(tags, "snow", "snow", "snow_block");
        putEach(tags, "rails", "rail", "powered_rail", "detector_rail",
                "activator_rail");
        putEach(tags, "coal_ores", "coal_ore");
        putEach(tags, "iron_ores", "iron_ore");
        putEach(tags, "gold_ores", "gold_ore");
        putEach(tags, "diamond_ores", "diamond_ore");
        putEach(tags, "emerald_ores", "emerald_ore");
        putEach(tags, "lapis_ores", "lapis_ore");
        putEach(tags, "redstone_ores", "redstone_ore");
        putEach(tags, "slabs", flatten(
                suffixed(WOODS, "_slab"),
                List.of("stone_slab", "petrified_oak_slab", "sandstone_slab",
                        "red_sandstone_slab", "cobblestone_slab", "brick_slab",
                        "stone_brick_slab", "nether_brick_slab", "quartz_slab",
                        "purpur_slab")));
        putEach(tags, "wooden_slabs", suffixed(WOODS, "_slab"));
        putEach(tags, "wooden_stairs", suffixed(WOODS, "_stairs"));
        putEach(tags, "stairs", flatten(
                tags.get("wooden_stairs"),
                List.of("stone_stairs", "brick_stairs", "stone_brick_stairs",
                        "nether_brick_stairs", "sandstone_stairs",
                        "red_sandstone_stairs", "quartz_stairs", "purpur_stairs",
                        "prismarine_stairs", "prismarine_brick_stairs",
                        "dark_prismarine_stairs")));
        putEach(tags, "fences", flatten(
                suffixed(WOODS, "_fence"), List.of("nether_brick_fence")));
        putEach(tags, "wooden_fences", suffixed(WOODS, "_fence"));
        putEach(tags, "fence_gates", suffixed(WOODS, "_fence_gate"));
        putEach(tags, "wooden_doors", suffixed(WOODS, "_door"));
        putEach(tags, "doors", flatten(
                tags.get("wooden_doors"), List.of("iron_door")));
        putEach(tags, "wooden_trapdoors", suffixed(WOODS, "_trapdoor"));
        putEach(tags, "trapdoors", flatten(
                tags.get("wooden_trapdoors"), List.of("iron_trapdoor")));
        putEach(tags, "walls", "cobblestone_wall", "mossy_cobblestone_wall");
        putEach(tags, "buttons", flatten(
                List.of("stone_button"), suffixed(WOODS, "_button")));
        putEach(tags, "wooden_buttons", suffixed(WOODS, "_button"));
        // Vanilla stone-button tag: stone plus polished blackstone in
        // modern vanilla. Polished blackstone has no 1.12.2 equivalent,
        // so it is omitted the way it is from stone_pressure_plates
        // above; the wooden buttons are not members.
        putEach(tags, "stone_buttons", "stone_button");
        putEach(tags, "pressure_plates", "stone_pressure_plate",
                "light_weighted_pressure_plate", "heavy_weighted_pressure_plate",
                "oak_pressure_plate", "spruce_pressure_plate", "birch_pressure_plate",
                "jungle_pressure_plate", "acacia_pressure_plate",
                "dark_oak_pressure_plate");
        putEach(tags, "wooden_pressure_plates",
                suffixed(WOODS, "_pressure_plate"));
        // Vanilla stone-plate tag: stone plus polished blackstone in
        // modern vanilla. Polished blackstone has no 1.12.2 equivalent,
        // so it is omitted the way netherite block is omitted from
        // beacon_base_blocks below; the weighted plates are not members.
        putEach(tags, "stone_pressure_plates", "stone_pressure_plate");
        putEach(tags, "standing_signs", suffixed(WOODS, "_sign"));
        putEach(tags, "wall_signs", suffixed(WOODS, "_wall_sign"));
        putEach(tags, "signs", flatten(
                tags.get("standing_signs"), tags.get("wall_signs")));
        putEach(tags, "banners", flatten(
                suffixed(COLORS, "_banner"), suffixed(COLORS, "_wall_banner")));
        putEach(tags, "beds", suffixed(COLORS, "_bed"));
        putEach(tags, "shulker_boxes", flatten(
                List.of("shulker_box"), suffixed(COLORS, "_shulker_box")));
        // Vanilla's crops tag also carries the melon/pumpkin stems (the
        // attached stems are the same 1.12.2 blocks, so they ride along).
        putEach(tags, "crops", "wheat", "carrots", "potatoes", "beetroots",
                "melon_stem", "pumpkin_stem");
        putEach(tags, "fire", "fire");
        putEach(tags, "portals", "nether_portal", "end_portal", "end_gateway");
        putEach(tags, "climbable", "ladder", "vine");
        putEach(tags, "flower_pots", "flower_pot");
        // Vanilla cauldrons tag: empty plus water/lava/powder-snow
        // cauldrons in modern vanilla. Lava and powder snow have no
        // 1.12.2 equivalent, so they are omitted; the water levels
        // ride along through the water_cauldron flattening rows
        // (metas 1-3), the empty cauldron is meta 0.
        putEach(tags, "cauldrons", "cauldron", "water_cauldron");
        putEach(tags, "anvil", "anvil", "chipped_anvil", "damaged_anvil");
        // Vanilla wart_blocks / soul_speed_blocks tags: modern vanilla
        // also carries warped_wart_block and soul_soil, both 1.16
        // blocks with no 1.12.2 equivalent, so each row keeps only
        // its 1.12.2 member (both resolve by identity, no flattening
        // row needed).
        putEach(tags, "wart_blocks", "nether_wart_block");
        putEach(tags, "soul_speed_blocks", "soul_sand");
        // Vanilla soul_fire_base_blocks / wither_summon_base_blocks
        // tags: modern vanilla carries soul_sand + soul_soil in
        // both; soul_soil is a 1.16 block with no 1.12.2 equivalent,
        // so each row keeps only soul_sand (identity, as above).
        // Vanilla mushroom_grow_block is mycelium + podzol plus the
        // 1.16 crimson/warped nylium, omitted the same way; podzol
        // reaches dirt meta 2 through its flattening row.
        putEach(tags, "soul_fire_base_blocks", "soul_sand");
        putEach(tags, "wither_summon_base_blocks", "soul_sand");
        putEach(tags, "mushroom_grow_block", "mycelium", "podzol");
        putEach(tags, "stone_bricks", "stone_bricks", "mossy_stone_bricks",
                "cracked_stone_bricks", "chiseled_stone_bricks");
        putEach(tags, "base_stone_overworld", "stone", "granite",
                "polished_granite", "diorite", "polished_diorite", "andesite",
                "polished_andesite");
        putEach(tags, "base_stone_nether", "netherrack");
        // Vanilla beacon-base tag: the metal storage blocks a beacon
        // pyramid accepts. Netherite block is also a member in modern
        // vanilla but has no 1.12.2 equivalent, so it is omitted the
        // way blue_ice is omitted from the ice tag above.
        putEach(tags, "beacon_base_blocks", "iron_block", "gold_block",
                "emerald_block", "diamond_block");
        putEach(tags, "dragon_immune", "barrier", "bedrock", "end_portal",
                "end_portal_frame", "end_gateway", "command_block",
                "repeating_command_block", "chain_command_block", "structure_block",
                "structure_void", "end_stone", "obsidian", "crying_obsidian");
        putEach(tags, "wither_immune", "barrier", "bedrock", "end_portal",
                "end_portal_frame", "end_gateway", "command_block",
                "repeating_command_block", "chain_command_block", "structure_block",
                "structure_void", "moving_piston");
        putEach(tags, "enderman_holdable", "grass_block", "dirt", "coarse_dirt",
                "podzol", "mycelium", "sand", "red_sand", "gravel", "clay",
                "brown_mushroom", "red_mushroom", "tnt", "cactus", "pumpkin",
                "carved_pumpkin", "melon", "mossy_cobblestone", "netherrack");

        Map<NamespacedId, List<NamespacedId>> built = new LinkedHashMap<>();
        for (var e : tags.entrySet()) {
            List<NamespacedId> members = new ArrayList<>(e.getValue().size());
            for (String name : e.getValue()) {
                members.add(new NamespacedId("minecraft", name));
            }
            built.put(new NamespacedId("minecraft", e.getKey()),
                    Collections.unmodifiableList(members));
        }
        TAGS = Collections.unmodifiableMap(built);
    }

    /**
     * The legacy member entries one tag expands to, or {@code null} when the tag is not a
     * vanilla tag this table knows (an unresolvable tag is a pack error, surfaced by the
     * caller). Each member goes through the same modern-flattening the literal
     * {@code block.<id>} entries get, so e.g. {@code %minecraft:leaves} lands on
     * {@code leaves}/{@code leaves2} with the right metadata.
     */
    public static List<BlockEntry> expand(TagEntry tag, boolean flattenModernIds) {
        List<NamespacedId> members = TAGS.get(tag.id());
        if (members == null) {
            return null;
        }

        List<NamespacedId> all = members;
        if ("leaves".equals(tag.id().getName())
                && "minecraft".equals(tag.id().getNamespace())) {
            Collection<NamespacedId> extra = IdMap.extraLeaves();
            if (!extra.isEmpty()) {
                all = new ArrayList<>(members.size() + extra.size());
                all.addAll(members);
                all.addAll(extra);
            }
        }

        List<BlockEntry> out = new ArrayList<>(all.size());
        for (NamespacedId member : all) {
            List<BlockEntry> legacy = (flattenModernIds
                    && "minecraft".equals(member.getNamespace()))
                    ? FlatteningMap.toLegacy(member.getName(), tag.propertyPredicates())
                    : null;
            if (legacy != null && !legacy.isEmpty()) {
                out.addAll(legacy);
            } else {
                out.add(new BlockEntry(member, Collections.emptySet(),
                        tag.propertyPredicates()));
            }
        }
        return out;
    }

    private static List<String> suffixed(List<String> bases, String suffix) {
        List<String> out = new ArrayList<>(bases.size());
        for (String base : bases) {
            out.add(base + suffix);
        }
        return out;
    }

    @SafeVarargs
    private static List<String> flatten(List<String>... parts) {
        List<String> out = new ArrayList<>();
        for (List<String> part : parts) {
            out.addAll(part);
        }
        return out;
    }

    private static void putEach(Map<String, List<String>> tags, String tag, String... members) {
        tags.put(tag, List.of(members));
    }

    private static void putEach(Map<String, List<String>> tags, String tag, List<String> members) {
        tags.put(tag, members);
    }
}
