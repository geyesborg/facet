package org.soutalab.facet.shader.shaderpack.materialmap;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;

/**
 * Maps modern entity names to their 1.12-era runtime equivalents used by this project.
 */
public final class EntityFlatteningMap {
    // Package-private so the frozen-table contract test can read them.
    static final Map<String, String> MODERN_TO_LEGACY = buildModernToLegacy();
    static final Map<String, BlockEntry> MODERN_TO_LEGACY_NBT = buildModernToLegacyNbt();

    private static Map<String, String> buildModernToLegacy() {
        Map<String, String> map = new HashMap<>();
        simple(map, "Arrow", "arrow");
        simple(map, "Bat", "bat");
        simple(map, "Blaze", "blaze");
        simple(map, "Boat", "boat");
        simple(map, "Chicken", "chicken");
        simple(map, "Cow", "cow");
        simple(map, "Creeper", "creeper");
        simple(map, "Enderman", "enderman");
        simple(map, "Ghast", "ghast");
        simple(map, "Giant", "giant");
        simple(map, "Item", "item");
        simple(map, "Painting", "painting");
        simple(map, "Pig", "pig");
        simple(map, "Sheep", "sheep");
        simple(map, "Silverfish", "silverfish");
        simple(map, "Slime", "slime");
        simple(map, "Snowball", "snowball");
        simple(map, "Spider", "spider");
        simple(map, "Squid", "squid");
        simple(map, "Villager", "villager");
        simple(map, "Witch", "witch");
        simple(map, "Wolf", "wolf");
        simple(map, "Zombie", "zombie");

        simple(map, "CaveSpider", "cave_spider");
        simple(map, "EnderCrystal", "end_crystal");
        simple(map, "ender_crystal", "end_crystal");
        simple(map, "EnderDragon", "ender_dragon");
        simple(map, "EyeOfEnderSignal", "eye_of_ender");
        simple(map, "eye_of_ender_signal", "eye_of_ender");
        simple(map, "FallingSand", "falling_block");
        simple(map, "Fireball", "fireball");
        simple(map, "FireworksRocketEntity", "firework_rocket");
        simple(map, "fireworks_rocket", "firework_rocket");
        simple(map, "ItemFrame", "item_frame");
        simple(map, "LavaSlime", "magma_cube");
        simple(map, "LeashKnot", "leash_knot");
        simple(map, "Ozelot", "ocelot");
        simple(map, "PigZombie", "zombie_pigman");
        // The 1.13 rename of primed TNT: the 1.12.2 registry name
        // is "primed_tnt", so a pack naming the modern "tnt" must
        // land there. The old row pointed at "PrimedTnt", which
        // NamespacedId lowercases to "primedtnt" - a name no
        // runtime lookup asks for, so it never resolved (the
        // same dead-row shape the mooshroom row had).
        simple(map, "primed_tnt", "tnt");
        simple(map, "SmallFireball", "small_fireball");
        simple(map, "SnowMan", "snowman");
        // The 1.13 rename of the thrown ender pearl: the 1.12.2
        // registry name is "thrown_enderpearl", so a pack naming
        // the modern "ender_pearl" must land there. The old row
        // pointed at "ThrownEnderpearl", which NamespacedId
        // lowercases to "thrownenderpearl" - a name no runtime
        // lookup asks for, so it never resolved (the same
        // dead-row shape the primed TNT row had). The other
        // CamelCase rows above are harmless extras: their modern
        // name already equals the runtime name, so the pack entry
        // itself resolves and the alias is never consulted.
        simple(map, "thrown_enderpearl", "ender_pearl");
        simple(map, "ThrownExpBottle", "xp_bottle");
        simple(map, "xp_bottle", "experience_bottle");
        simple(map, "ThrownPotion", "potion");
        simple(map, "VillagerGolem", "villager_golem");
        simple(map, "WitherBoss", "wither");
        simple(map, "WitherSkull", "wither_skull");
        simple(map, "XPOrb", "xp_orb");
        simple(map, "xp_orb", "experience_orb");

        // Modern renames of entities whose 1.12.2 registry name differs:
        // a pack naming the modern form must land on the runtime entity.
        simple(map, "snowman", "snow_golem");
        simple(map, "villager_golem", "iron_golem");
        simple(map, "zombie_pigman", "zombified_piglin");
        simple(map, "commandblock_minecart", "command_block_minecart");
        simple(map, "evocation_illager", "evoker");
        simple(map, "vindication_illager", "vindicator");
        simple(map, "illusion_illager", "illusioner");
        simple(map, "evocation_fangs", "evoker_fangs");
        // The 1.13 rename of the mooshroom: the 1.12.2 registry
        // name is "mushroom_cow", so a pack naming the modern
        // "mooshroom" mapped nothing while the runtime lookup
        // (EntityList.getKey) only ever asks for "mushroom_cow".
        // The old row pointed at "MushroomCow", a name no runtime
        // lookup asks for, so it never resolved either.
        simple(map, "mushroom_cow", "mooshroom");
        // The 1.13 rename of the fishing bobber: the 1.12.2 registry
        // name is "fishing_hook", so a pack naming the modern
        // "fishing_bobber" (the Iris spelling) mapped nothing while
        // the runtime lookup only ever asks for "fishing_hook".
        simple(map, "fishing_hook", "fishing_bobber");
        // Both modern thrown-potion entities are the one 1.12.2
        // "potion" entity: a pack naming splash_potion or
        // lingering_potion (the Iris spellings) mapped nothing, while
        // the runtime lookup only ever asks for "potion". They
        // collapse onto it the way bed colours collapse onto "bed";
        // an explicit potion entry still wins (putIfAbsent).
        simple(map, "potion", "splash_potion");
        simple(map, "potion", "lingering_potion");
        // The six modern species boats are the one 1.12.2 "boat"
        // entity (species is its Type NBT, not a registry name): a
        // pack naming oak_boat and friends mapped nothing, while
        // the runtime lookup only ever asks for "boat". They
        // collapse onto it the way the thrown potions collapse
        // onto "potion"; an explicit boat entry still wins
        // (putIfAbsent). A per-species Type split would need the
        // NBT seat, which serializes every rendered entity for
        // any pack naming a boat, so the collapse keeps the
        // common same-id-for-all-boats pack exact and free.
        simple(map, "boat", "oak_boat");
        simple(map, "boat", "spruce_boat");
        simple(map, "boat", "birch_boat");
        simple(map, "boat", "jungle_boat");
        simple(map, "boat", "acacia_boat");
        simple(map, "boat", "dark_oak_boat");
        // The species added after the original six collapse the
        // same way: mangrove (1.19), cherry and the bamboo raft
        // (1.20) and pale oak (1.21.4) are plain boats/rafts in
        // the modern registry, so a pack naming them mapped
        // nothing while the runtime lookup only asks for "boat".
        // The chest boats/raft stay out: they are a distinct
        // modern entity with no 1.12.2 counterpart, so collapsing
        // them onto "boat" is a maintainer call, not a rename.
        simple(map, "boat", "mangrove_boat");
        simple(map, "boat", "cherry_boat");
        simple(map, "boat", "pale_oak_boat");
        simple(map, "boat", "bamboo_raft");

        simple(map, "MinecartRideable", "minecart");
        simple(map, "MinecartChest", "chest_minecart");
        simple(map, "MinecartCommandBlock", "commandblock_minecart");
        simple(map, "MinecartFurnace", "furnace_minecart");
        simple(map, "MinecartHopper", "hopper_minecart");
        simple(map, "MinecartSpawner", "spawner_minecart");
        simple(map, "MinecartTNT", "tnt_minecart");
        return Map.copyOf(map);
    }

    private static Map<String, BlockEntry> buildModernToLegacyNbt() {
        Map<String, BlockEntry> map = new HashMap<>();
        // The NBT rows are the elder guardian and the cat below.
        // Skeleton/wither
        // skeleton, the horse family and zombie villager split into
        // separate registry entities in 1.11, so in 1.12.2 the runtime
        // lookup already asks for skeleton, donkey, zombie_villager
        // and friends by name and the pack's plain entry resolves
        // each one (the same way stray and husk, which never had
        // rows, resolve). Their old pre-split rows (Skeleton with
        // SkeletonType, EntityHorse with Type, Zombie with
        // IsVillager) could never change a resolution: no runtime
        // entity is named entityhorse, and the skeleton/zombie
        // bases only ever re-derived the plain entry's own id.
        // They were not free, though: registering them made
        // hasEntityNbtEntries() true for any pack naming those
        // common entities, which disables the render seat's
        // per-class id memo and serializes every rendered entity
        // to NBT instead. Removing them changes no resolution.
        // The elder guardian split off in 1.13: in 1.12.2 it is the
        // one "guardian" entity carrying Elder=1, so a pack naming
        // the modern "elder_guardian" mapped nothing while the
        // runtime lookup only ever asks for "guardian". The plain
        // guardian entry is unchanged and still wins for Elder=0.
        map.put("elder_guardian", new BlockEntry(
                new NamespacedId("guardian"), Collections.emptySet(), Collections.emptyMap(),
                Map.of("Elder", new PropertiesTokenizer.NbtValue("1", false))));
        // The cat split off the ocelot in 1.14: in 1.12.2 a tamed
        // ocelot is the one "ocelot" entity carrying CatType 1-3
        // (0 is the wild ocelot), so a pack naming the modern "cat"
        // mapped nothing while the runtime lookup only ever asks
        // for "ocelot". Same NBT split shape as the elder guardian:
        // CatType=!0 keeps the plain ocelot entry winning for wild
        // ocelots, and a missing CatType tag fails the predicate
        // outright instead of widening the cat id onto every ocelot.
        map.put("cat", new BlockEntry(
                new NamespacedId("ocelot"), Collections.emptySet(), Collections.emptyMap(),
                Map.of("CatType", new PropertiesTokenizer.NbtValue("!0", false))));
        return Map.copyOf(map);
    }

    private EntityFlatteningMap() {
    }

    public static String toLegacy(String modernName) {
        return MODERN_TO_LEGACY.get(modernName);
    }

    public static BlockEntry toLegacyWithNbt(String modernName) {
        return MODERN_TO_LEGACY_NBT.get(modernName);
    }

    private static void simple(Map<String, String> map, String legacy, String modern) {
        map.put(modern, legacy);
    }
}
