package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.HashMap;
import java.util.Map;

/**
 * Maps modern item names to their 1.12-era runtime equivalents used by
 * this project, the item.properties counterpart of
 * {@link EntityFlatteningMap}. Only plain renames live here: names whose
 * 1.12.2 form is a metadata variant of another item (the dye, bed,
 * banner and skull colour/type families) cannot be told apart by the
 * name-only held-item lookup, so they stay out rather than collapsing
 * onto whichever variant registers first.
 */
public final class ItemFlatteningMap {
    private static final Map<String, String> MODERN_TO_LEGACY = new HashMap<>();

    static {
        // The twelve music discs were record_* items in 1.12.2.
        simple("record_13", "music_disc_13");
        simple("record_cat", "music_disc_cat");
        simple("record_blocks", "music_disc_blocks");
        simple("record_chirp", "music_disc_chirp");
        simple("record_far", "music_disc_far");
        simple("record_mall", "music_disc_mall");
        simple("record_mellohi", "music_disc_mellohi");
        simple("record_stal", "music_disc_stal");
        simple("record_strad", "music_disc_strad");
        simple("record_ward", "music_disc_ward");
        simple("record_11", "music_disc_11");
        simple("record_wait", "music_disc_wait");

        simple("fireworks", "firework_rocket");
        simple("fireworks_charge", "firework_star");
        // Oak was the unmarked wood in 1.12.2: its door, sign, fence,
        // fence gate, trapdoor, pressure plate and button carry the
        // plain or wooden_* names, while the other species already
        // carry their modern names.
        simple("wooden_door", "oak_door");
        simple("sign", "oak_sign");
        simple("fence", "oak_fence");
        simple("fence_gate", "oak_fence_gate");
        simple("trapdoor", "oak_trapdoor");
        simple("wooden_pressure_plate", "oak_pressure_plate");
        simple("wooden_button", "oak_button");
        simple("stone_stairs", "cobblestone_stairs");

        simple("reeds", "sugar_cane");
        // The slice is the plain melon item and the block is
        // melon_block in 1.12.2; the modern names swap which one is
        // unmarked. A pack naming only one of the pair resolves
        // exactly, and an explicit legacy entry still wins.
        simple("melon", "melon_slice");
        simple("melon_block", "melon");
        simple("speckled_melon", "glistering_melon_slice");
        simple("waterlily", "lily_pad");
        simple("deadbush", "dead_bush");
        simple("yellow_flower", "dandelion");
        simple("web", "cobweb");
        simple("snow_layer", "snow");
        simple("pumpkin", "carved_pumpkin");
        simple("lit_pumpkin", "jack_o_lantern");
        simple("grass", "grass_block");

        simple("magma", "magma_block");
        simple("slime", "slime_block");
        simple("red_nether_brick", "red_nether_bricks");
        // The block is nether_brick and the ingredient is netherbrick
        // in 1.12.2; modern spelling marks the block plural and gives
        // the ingredient the block's old name.
        simple("nether_brick", "nether_bricks");
        simple("netherbrick", "nether_brick");
        // Held-item side of the same rename: the wall item was
        // nether_brick_fence in 1.12.2 (see FlatteningMap).
        simple("nether_brick_fence", "nether_brick_wall");
        simple("stonebrick", "stone_bricks");
        simple("end_bricks", "end_stone_bricks");
        simple("brick_block", "bricks");
        simple("hardened_clay", "terracotta");
        simple("noteblock", "note_block");
        simple("mob_spawner", "spawner");
        // Block-side renames FlatteningMap already carries; the held
        // items share the legacy block names. snow_block pairs with
        // the snow -> snow_layer row above the same way the melon
        // pair swaps which name is unmarked.
        simple("grass_path", "dirt_path");
        simple("quartz_ore", "nether_quartz_ore");
        simple("snow", "snow_block");
        // The powered rail was golden_rail as block and item in
        // 1.12.2; the other rails already carry their modern names.
        simple("golden_rail", "powered_rail");

        // Oak was the unmarked boat too: the other species already
        // carry their modern names.
        simple("boat", "oak_boat");
        // The species added after the original six have no 1.12.2
        // item at all: mangrove (1.19), cherry and the bamboo raft
        // (1.20) and pale oak (1.21.4). They collapse onto the plain
        // boat item the way EntityFlatteningMap collapses the same
        // four entity names onto the one boat entity; an explicit
        // boat entry still wins (putIfAbsent). The chest boats/raft
        // stay out: a distinct modern item with no 1.12.2
        // counterpart, so collapsing them is a maintainer call.
        simple("boat", "mangrove_boat");
        simple("boat", "cherry_boat");
        simple("boat", "pale_oak_boat");
        simple("boat", "bamboo_raft");
        simple("book_and_quill", "writable_book");
        // The eye was eye_of_ender as an item in 1.12.2 and became
        // ender_eye with the flattening; eye_of_ender is the modern
        // entity name (EntityFlatteningMap's seat), not the item's.
        simple("eye_of_ender", "ender_eye");
        simple("dragons_breath", "dragon_breath");
        // The filled map is the plain map item and the empty one is
        // empty_map in 1.12.2; the modern names swap which one is
        // unmarked, like the melon pair above.
        simple("map", "filled_map");
        simple("empty_map", "map");

        // Gold tools and armour were gold_* in 1.12.2 and became
        // golden_* with the flattening. The names that were already
        // golden then (golden_apple, golden_carrot,
        // golden_horse_armor) and the ones that stayed gold
        // (gold_ingot, gold_nugget) need no rows.
        simple("gold_sword", "golden_sword");
        simple("gold_shovel", "golden_shovel");
        simple("gold_pickaxe", "golden_pickaxe");
        simple("gold_axe", "golden_axe");
        simple("gold_hoe", "golden_hoe");
        simple("gold_helmet", "golden_helmet");
        simple("gold_chestplate", "golden_chestplate");
        simple("gold_leggings", "golden_leggings");
        simple("gold_boots", "golden_boots");

        // Wheat seed was the plain seeds item in 1.12.2 (the melon,
        // pumpkin and beetroot seeds already carried their modern
        // names), and the popped chorus fruit was chorus_fruit_popped
        // until the flattening swapped the participle to the front.
        simple("seeds", "wheat_seeds");
        simple("chorus_fruit_popped", "popped_chorus_fruit");
    }

    private ItemFlatteningMap() {
    }

    public static String toLegacy(String modernName) {
        return MODERN_TO_LEGACY.get(modernName);
    }

    private static void simple(String legacy, String modern) {
        MODERN_TO_LEGACY.put(modern, legacy);
    }
}
