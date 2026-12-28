package org.soutalab.facet.forge.light;

import net.minecraft.entity.Entity;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import net.minecraft.inventory.EntityEquipmentSlot;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.ResourceLocation;
import net.minecraftforge.registries.IForgeRegistryEntry;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Dynamic-light override fast path: the gather runs every frame over every in-range entity and
 * carried stack, so an unconfigured override policy must not stringify an entity key or resolve
 * an item's registry-name string, and the policy cache key must fold the settings allocation-free
 * while still changing whenever any toggle or override list changes.
 */
class DynamicLightEmptyOverrideFastPathContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** A registry location that counts the {@code toString} calls the production paths make. */
    private static final class CountingResourceLocation extends ResourceLocation {
        int toStringCalls;

        CountingResourceLocation() {
            super("facetprobe", "probe");
        }

        @Override
        public String toString() {
            this.toStringCalls++;
            return super.toString();
        }
    }

    /** Installs the counting location into an unregistered item's Forge registry-name field. */
    private static Item itemWithCountingRegistryName(CountingResourceLocation name) throws Exception {
        Item item = new Item();
        Field registryName = IForgeRegistryEntry.Impl.class.getDeclaredField("registryName");
        registryName.setAccessible(true);
        registryName.set(item, name);
        assertSame(name, item.getRegistryName());
        return item;
    }

    private static final class UnregisteredEntity extends Entity {
        private UnregisteredEntity() {
            super((net.minecraft.world.World) null);
        }

        @Override
        protected void entityInit() {
        }

        @Override
        protected void readEntityFromNBT(net.minecraft.nbt.NBTTagCompound compound) {
        }

        @Override
        protected void writeEntityToNBT(net.minecraft.nbt.NBTTagCompound compound) {
        }
    }

    @Test
    void emptyOverridePredicatesMatchTheParsedTables() {
        DynamicLightPolicy empty = DynamicLightPolicy.allEnabled();
        assertFalse(empty.hasItemOverrides());
        assertFalse(empty.hasEntityOverrides());

        DynamicLightPolicy malformedOnly = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("not-an-override", "nocolon=5"),
                List.of("bad=NaN", "a:b@c=4"));
        assertFalse(malformedOnly.hasItemOverrides(),
                "malformed item entries leave the override table empty");
        assertFalse(malformedOnly.hasEntityOverrides(),
                "malformed entity entries leave the override table empty");

        DynamicLightPolicy itemOnly = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:sea_lantern=5"), List.of());
        assertTrue(itemOnly.hasItemOverrides());
        assertFalse(itemOnly.hasEntityOverrides());

        DynamicLightPolicy entityOnly = DynamicLightPolicy.of(true, true, true, true, true,
                List.of(), List.of("minecraft:zombie=4"));
        assertFalse(entityOnly.hasItemOverrides());
        assertTrue(entityOnly.hasEntityOverrides());
    }

    @Test
    void emptyItemOverridesSkipRegistryNameStringResolution() throws Exception {
        CountingResourceLocation counting = new CountingResourceLocation();
        ItemStack probe = new ItemStack(itemWithCountingRegistryName(counting));

        assertEquals(0, MinecraftDynamicLightService.stackLight(probe, DynamicLightPolicy.allEnabled()));
        assertEquals(0, counting.toStringCalls,
                "an empty item-override policy must not stringify the item's registry name");

        DynamicLightPolicy overridden = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("facetprobe:probe=7"), List.of());
        assertEquals(7, MinecraftDynamicLightService.stackLight(probe, overridden),
                "a populated item override still scales the stack");
        assertEquals(1, counting.toStringCalls,
                "a populated item override resolves the registry name once");
    }

    @Test
    void populatedItemOverridesStillSuppressAndScale() {
        ItemStack lantern = new ItemStack(Blocks.SEA_LANTERN);
        assertEquals(15, MinecraftDynamicLightService.stackLight(lantern, DynamicLightPolicy.allEnabled()));

        DynamicLightPolicy scaled = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:sea_lantern=9"), List.of());
        assertEquals(9, MinecraftDynamicLightService.stackLight(lantern, scaled));

        DynamicLightPolicy metaWins = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:sea_lantern=9", "minecraft:sea_lantern@1=3"), List.of());
        ItemStack metaOne = new ItemStack(Blocks.SEA_LANTERN, 1, 1);
        assertEquals(3, MinecraftDynamicLightService.stackLight(metaOne, metaWins),
                "a meta-specific override still wins over the item-wide entry");
        assertEquals(9, MinecraftDynamicLightService.stackLight(lantern, metaWins));

        DynamicLightPolicy suppressed = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:sea_lantern=0"), List.of());
        assertEquals(0, MinecraftDynamicLightService.stackLight(lantern, suppressed),
                "a level-0 item override still suppresses the block's own light");
    }

    @Test
    void emptyEntityOverridesSkipEntityKeyResolution() {
        EntityZombie zombie = new EntityZombie(null);
        zombie.setItemStackToSlot(EntityEquipmentSlot.HEAD, new ItemStack(Blocks.LIT_PUMPKIN));
        AtomicInteger keyResolutions = new AtomicInteger();
        Function<Entity, String> countingKeys = entity -> {
            keyResolutions.incrementAndGet();
            return MinecraftDynamicLightService.entityKey(entity);
        };

        assertEquals(15, MinecraftDynamicLightService.lightLevel(zombie, DynamicLightPolicy.allEnabled(),
                null, 0.0F, countingKeys));
        assertEquals(0, keyResolutions.get(),
                "an empty entity-override policy must not resolve the entity key");

        DynamicLightPolicy scaled = DynamicLightPolicy.of(true, true, true, true, true,
                List.of(), List.of("minecraft:zombie=6"));
        assertEquals(6, MinecraftDynamicLightService.lightLevel(zombie, scaled, null, 0.0F, countingKeys),
                "a populated entity override still scales the entity");
        assertEquals(1, keyResolutions.get(),
                "a populated entity override resolves the key once");

        DynamicLightPolicy suppressed = DynamicLightPolicy.of(true, true, true, true, true,
                List.of(), List.of("minecraft:zombie=0"));
        assertEquals(0, MinecraftDynamicLightService.lightLevel(zombie, suppressed, null, 0.0F, countingKeys),
                "a level-0 entity override still suppresses the entity");

        DynamicLightPolicy unregisteredOverride = DynamicLightPolicy.of(true, true, true, true, true,
                List.of(), List.of("minecraft:zombie=12"));
        assertEquals(0, MinecraftDynamicLightService.lightLevel(new UnregisteredEntity(),
                        unregisteredOverride, null, 0.0F),
                "an entity with no registry name does not throw under populated entity overrides");
        assertEquals("UnregisteredEntity", MinecraftDynamicLightService.entityKey(new UnregisteredEntity()),
                "a null registry name still falls back to the class simple name");
    }

    @Test
    void nullItemRegistryNameStaysSafeWithPopulatedOverrides() {
        DynamicLightPolicy populated = DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:torch=5"), List.of("minecraft:zombie=4"));
        assertEquals(0, MinecraftDynamicLightService.stackLight(new ItemStack(new Item()), populated),
                "an item with no registry name still skips the override lookup");
    }

    @Test
    void policyCacheKeyInvalidatesOnEveryToggleAndListContentEdit() {
        List<String> items = List.of("minecraft:torch=5");
        List<String> entities = List.of("minecraft:zombie=4");
        int base = MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, true, items, entities);

        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                false, true, true, true, true, items, entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, false, true, true, true, items, entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, false, true, true, items, entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, true, false, true, items, entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, false, items, entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, true, List.of("minecraft:torch=6"), entities));
        assertNotEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, true, items, List.of("minecraft:zombie=3")));
        assertEquals(base, MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, true, List.of("minecraft:torch=5"), List.of("minecraft:zombie=4")),
                "equal list content keeps the cached policy");

        // Combined toggle + list edits must never cancel into the same key.
        int combinedA = MinecraftDynamicLightService.policyCacheKey(
                true, true, true, true, true, List.of("minecraft:torch=10"), List.of());
        int combinedB = MinecraftDynamicLightService.policyCacheKey(
                false, true, true, true, true, List.of("minecraft:torch=20"), List.of());
        assertNotEquals(combinedA, combinedB);
        assertEquals(java.util.Objects.hash(true, true, true, true, true,
                        List.of("minecraft:torch=10"), List.of()),
                combinedA, "cache key preserves the prior Objects.hash collision structure");
    }
}
