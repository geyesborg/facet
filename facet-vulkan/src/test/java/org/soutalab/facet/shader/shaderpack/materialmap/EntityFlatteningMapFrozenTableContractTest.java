package org.soutalab.facet.shader.shaderpack.materialmap;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * {@code EntityFlatteningMap.MODERN_TO_LEGACY} and
 * {@code MODERN_TO_LEGACY_NBT} — the modern-to-legacy entity renames
 * every {@code entity.properties} lookup folds through — were plain
 * {@code HashMap}s filled once in the static block and only read after,
 * so a stray write could rebind a modern name (say {@code oak_boat})
 * onto another legacy entity for every later pack load in the process.
 * Both tables are now built once and frozen with {@code Map.copyOf};
 * the rows and the {@code toLegacy}/{@code toLegacyWithNbt} rulings
 * are unchanged, including the three modern keys written twice in the
 * row list, where the later row wins exactly as the {@code HashMap}
 * put order had it.
 */
class EntityFlatteningMapFrozenTableContractTest {

    @Test
    void tablesHoldEveryRenameRow() {
        assertEquals(76, EntityFlatteningMap.MODERN_TO_LEGACY.size());
        assertEquals("Arrow", EntityFlatteningMap.MODERN_TO_LEGACY.get("arrow"));
        assertEquals("CaveSpider", EntityFlatteningMap.MODERN_TO_LEGACY.get("cave_spider"));
        assertEquals("ender_crystal", EntityFlatteningMap.MODERN_TO_LEGACY.get("end_crystal"));
        assertEquals("eye_of_ender_signal",
                EntityFlatteningMap.MODERN_TO_LEGACY.get("eye_of_ender"));
        assertEquals("fireworks_rocket",
                EntityFlatteningMap.MODERN_TO_LEGACY.get("firework_rocket"));
        assertEquals("primed_tnt", EntityFlatteningMap.MODERN_TO_LEGACY.get("tnt"));
        assertEquals("thrown_enderpearl",
                EntityFlatteningMap.MODERN_TO_LEGACY.get("ender_pearl"));
        assertEquals("xp_bottle", EntityFlatteningMap.MODERN_TO_LEGACY.get("experience_bottle"));
        assertEquals("snowman", EntityFlatteningMap.MODERN_TO_LEGACY.get("snow_golem"));
        assertEquals("villager_golem", EntityFlatteningMap.MODERN_TO_LEGACY.get("iron_golem"));
        assertEquals("zombie_pigman",
                EntityFlatteningMap.MODERN_TO_LEGACY.get("zombified_piglin"));
        assertEquals("mushroom_cow", EntityFlatteningMap.MODERN_TO_LEGACY.get("mooshroom"));
        assertEquals("fishing_hook", EntityFlatteningMap.MODERN_TO_LEGACY.get("fishing_bobber"));
        assertEquals("potion", EntityFlatteningMap.MODERN_TO_LEGACY.get("splash_potion"));
        assertEquals("potion", EntityFlatteningMap.MODERN_TO_LEGACY.get("lingering_potion"));
        assertEquals("boat", EntityFlatteningMap.MODERN_TO_LEGACY.get("oak_boat"));
        assertEquals("boat", EntityFlatteningMap.MODERN_TO_LEGACY.get("bamboo_raft"));
        assertEquals("MinecartRideable", EntityFlatteningMap.MODERN_TO_LEGACY.get("minecart"));
        assertEquals("commandblock_minecart",
                EntityFlatteningMap.MODERN_TO_LEGACY.get("command_block_minecart"));
        assertEquals("evocation_illager", EntityFlatteningMap.MODERN_TO_LEGACY.get("evoker"));

        assertEquals(2, EntityFlatteningMap.MODERN_TO_LEGACY_NBT.size());
        BlockEntry elderGuardian = EntityFlatteningMap.MODERN_TO_LEGACY_NBT.get("elder_guardian");
        assertEquals("guardian", elderGuardian.getId().getName());
        assertEquals("1", elderGuardian.getNbtProperties().get("Elder").value());
        BlockEntry cat = EntityFlatteningMap.MODERN_TO_LEGACY_NBT.get("cat");
        assertEquals("ocelot", cat.getId().getName());
        assertEquals("!0", cat.getNbtProperties().get("CatType").value());
    }

    @Test
    void tablesRefuseWrites() {
        assertThrows(UnsupportedOperationException.class,
                () -> EntityFlatteningMap.MODERN_TO_LEGACY.put("oak_boat", "spruce_boat"));
        assertThrows(UnsupportedOperationException.class,
                () -> EntityFlatteningMap.MODERN_TO_LEGACY.remove("oak_boat"));
        assertThrows(UnsupportedOperationException.class,
                () -> EntityFlatteningMap.MODERN_TO_LEGACY.clear());
        assertThrows(UnsupportedOperationException.class,
                () -> EntityFlatteningMap.MODERN_TO_LEGACY_NBT.remove("cat"));
        assertThrows(UnsupportedOperationException.class,
                () -> EntityFlatteningMap.MODERN_TO_LEGACY_NBT.clear());
    }

    @Test
    void readerRulingsUnchanged() {
        assertEquals("boat", EntityFlatteningMap.toLegacy("oak_boat"));
        assertEquals("Ozelot", EntityFlatteningMap.toLegacy("ocelot"));
        assertNull(EntityFlatteningMap.toLegacy("stray"));
        assertNull(EntityFlatteningMap.toLegacy("husk"));
        assertNull(EntityFlatteningMap.toLegacy("elder_guardian"));
        assertNull(EntityFlatteningMap.toLegacy("cat"));
        assertEquals("guardian",
                EntityFlatteningMap.toLegacyWithNbt("elder_guardian").getId().getName());
        assertEquals("ocelot",
                EntityFlatteningMap.toLegacyWithNbt("cat").getId().getName());
        assertNull(EntityFlatteningMap.toLegacyWithNbt("skeleton"));
        assertNull(EntityFlatteningMap.toLegacyWithNbt("zombie"));
    }
}
