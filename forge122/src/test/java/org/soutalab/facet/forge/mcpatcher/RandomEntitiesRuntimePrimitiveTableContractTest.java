package org.soutalab.facet.forge.mcpatcher;

import java.io.IOException;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap;
import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.MobPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf seat 83 under #1822: {@code EXTRA_INFO} is probed by entity id on
 * every {@link RandomEntitiesRuntime#resolve} call for a pack-varied texture
 * (per living entity, per frame), and entity ids run well past the Integer
 * cache, so the table is keyed primitively instead of boxing the id on every
 * probe. The declared-type pin is the perf claim; the resolve, cache-hit,
 * recycled-id, prune-threshold and clear answers must stay exactly as they
 * were with the boxed map.
 */
class RandomEntitiesRuntimePrimitiveTableContractTest {

    private static final ResourceLocation ZOMBIE =
            new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png");
    private static final byte[] PNG = {1, 2, 3};

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void resetRuntime() {
        RandomEntitiesRuntime.clear();
    }

    private static MobPackScanner.Index zombiePack() throws IOException {
        Map<String, byte[]> files = new java.util.HashMap<>();
        files.put("assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG);
        files.put("assets/minecraft/mcpatcher/mob/zombie/zombie_3.png", PNG);
        MobPackScanner.Index index = MobPackScanner.scan(PackResourceSource.ofMap(files)).index();
        assertFalse(index.isEmpty(), "fixture pack must be non-empty");
        return index;
    }

    private static EntityZombie zombie(int entityId) {
        EntityZombie entity = new EntityZombie(null);
        entity.setEntityId(entityId);
        return entity;
    }

    private static Map<?, ?> extraInfo() throws Exception {
        Field field = RandomEntitiesRuntime.class.getDeclaredField("EXTRA_INFO");
        field.setAccessible(true);
        return (Map<?, ?>) field.get(null);
    }

    @Test
    void extraInfoTableIsKeyedPrimitively() throws Exception {
        Field field = RandomEntitiesRuntime.class.getDeclaredField("EXTRA_INFO");
        assertEquals(Int2ObjectOpenHashMap.class, field.getType(),
                "entity-id probes must not box the id");
    }

    @Test
    void variedResolveCacheHitAndRecycledIdAnswersAreUnchanged() throws Exception {
        RandomEntitiesRuntime.install(zombiePack());

        // Ids well past the Integer cache, including a negative one.
        for (int id : new int[] {100_000, 100_001, -100_000, Integer.MAX_VALUE}) {
            EntityZombie entity = zombie(id);
            ResourceLocation first = RandomEntitiesRuntime.resolve(entity, ZOMBIE);
            assertSame(first, RandomEntitiesRuntime.resolve(entity, ZOMBIE),
                    "cache hit, entity " + id);
            assertTrue(extraInfo().containsKey(id), "extra info filed for " + id);
        }
        assertEquals(4, extraInfo().size());

        // A recycled id is re-resolved for the new entity instance and the
        // table keeps one entry for the id.
        EntityZombie recycled = zombie(100_000);
        ResourceLocation resolved = RandomEntitiesRuntime.resolve(recycled, ZOMBIE);
        assertSame(resolved, RandomEntitiesRuntime.resolve(recycled, ZOMBIE));
        assertEquals(4, extraInfo().size());
    }

    @Test
    void pruneThresholdAndClearKeepTheirAnswers() throws Exception {
        RandomEntitiesRuntime.install(zombiePack());

        // Past the 512-entry prune threshold the dead-entry sweep runs on
        // creation; with every entity still referenced nothing is pruned.
        List<EntityZombie> held = new ArrayList<>();
        for (int id = 200_000; id < 200_000 + 520; id++) {
            EntityZombie entity = zombie(id);
            held.add(entity);
            RandomEntitiesRuntime.resolve(entity, ZOMBIE);
        }
        assertEquals(520, extraInfo().size());
        assertEquals(520, held.size());

        RandomEntitiesRuntime.clear();
        assertTrue(extraInfo().isEmpty(), "clear drops every extra-info entry");
        assertFalse(RandomEntitiesRuntime.hasEntries());
    }
}
