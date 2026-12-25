package org.soutalab.facet.forge.light;

import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Perf seat 91 under #1822: {@link DynamicLightPolicy}'s three override tables are
 * primitive-valued instead of boxed. The gather asks {@code itemOverride} for every
 * carried stack of every in-range entity, every frame, and the meta table's boxed
 * {@code get(meta)} boxed the metadata on each ask once any override was configured.
 * Levels clamp to 0..15 at parse, so -1 as each table's default return value means
 * absent exactly as a null did, and a stored 0 stays the real suppressing level.
 * Meta-specific still wins over item-wide, names stay case-insensitive, and metas
 * far past the Integer cache (and negative ones) answer as before.
 */
class DynamicLightPolicyPrimitiveTablesContractTest {

    private static DynamicLightPolicy policy() {
        return DynamicLightPolicy.of(true, true, true, true, true,
                List.of("minecraft:torch=9",
                        "minecraft:torch@0=0",
                        "minecraft:torch@100000=7",
                        "minecraft:torch@-3=5",
                        "minecraft:glowstone=15"),
                List.of("minecraft:zombie=4", "minecraft:bat=0"));
    }

    @Test
    void overrideTablesArePrimitiveValuedWithMinusOneAbsent() throws Exception {
        DynamicLightPolicy policy = policy();
        assertEquals(Object2IntOpenHashMap.class,
                DynamicLightPolicy.class.getDeclaredField("itemOverrides").getType());
        assertEquals(Object2IntOpenHashMap.class,
                DynamicLightPolicy.class.getDeclaredField("entityOverrides").getType());
        Field metaField = DynamicLightPolicy.class.getDeclaredField("itemMetaOverrides");
        assertEquals(LinkedHashMap.class, metaField.getType());
        metaField.setAccessible(true);
        @SuppressWarnings("unchecked")
        Map<String, Int2IntOpenHashMap> byMeta =
                (Map<String, Int2IntOpenHashMap>) metaField.get(policy);
        assertEquals(Int2IntOpenHashMap.class, byMeta.get("minecraft:torch").getClass());
        assertEquals(-1, byMeta.get("minecraft:torch").defaultReturnValue());
        Field itemField = DynamicLightPolicy.class.getDeclaredField("itemOverrides");
        itemField.setAccessible(true);
        assertEquals(-1,
                ((Object2IntOpenHashMap<?>) itemField.get(policy)).defaultReturnValue());
        Field entityField = DynamicLightPolicy.class.getDeclaredField("entityOverrides");
        entityField.setAccessible(true);
        assertEquals(-1,
                ((Object2IntOpenHashMap<?>) entityField.get(policy)).defaultReturnValue());
    }

    @Test
    void metaSpecificWinsAndStoredZeroSuppresses() {
        DynamicLightPolicy policy = policy();
        assertEquals(0, policy.itemOverride("minecraft:torch", 0),
                "a stored 0 is a real level, not an absence");
        assertEquals(7, policy.itemOverride("minecraft:torch", 100000),
                "meta far past the Integer cache");
        assertEquals(5, policy.itemOverride("minecraft:torch", -3), "negative meta");
        assertEquals(9, policy.itemOverride("minecraft:torch", 1),
                "unlisted meta falls back to the item-wide entry");
        assertEquals(15, policy.itemOverride("minecraft:glowstone", 0));
        assertEquals(-1, policy.itemOverride("minecraft:stone", 0), "absent item");
        assertEquals(9, policy.itemOverride("Minecraft:Torch", 1),
                "names stay case-insensitive");
        assertEquals(-1, policy.itemOverride(null, 0));
    }

    @Test
    void entityOverridesAnswerAsBefore() {
        DynamicLightPolicy policy = policy();
        assertEquals(4, policy.entityOverride("minecraft:zombie"));
        assertEquals(0, policy.entityOverride("minecraft:bat"),
                "a stored 0 is a real level, not an absence");
        assertEquals(-1, policy.entityOverride("minecraft:pig"), "absent entity");
        assertEquals(4, policy.entityOverride("Minecraft:Zombie"));
        assertEquals(-1, policy.entityOverride(null));
    }

    @Test
    void noOverridesAnswersAbsent() {
        DynamicLightPolicy policy = DynamicLightPolicy.allEnabled();
        assertEquals(-1, policy.itemOverride("minecraft:torch", 0));
        assertEquals(-1, policy.entityOverride("minecraft:zombie"));
    }
}
