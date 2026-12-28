package org.soutalab.facet.forge.mcpatcher;

import java.io.IOException;
import java.util.Map;

import net.minecraft.entity.monster.EntityZombie;
import net.minecraft.entity.passive.EntityVillager;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.ResourceLocation;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.MobPackScanner;
import org.soutalab.facet.core.mcpatcher.PackResourceSource;
import org.soutalab.facet.core.mcpatcher.RandomEntityResolver;
import org.soutalab.facet.core.mcpatcher.RandomEntitySeed;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Executes {@link RandomEntitiesRuntime#resolve} - the per-living-entity,
 * per-frame Random Entities seat behind {@code Render.bindEntityTexture} -
 * with real entities and a scanned pack index.
 *
 * <p>The asset lookup is answered first and keyed by the texture's
 * {@link ResourceLocation}, so a texture the pack does not vary returns the
 * caller's instance without building the {@code texture:entityId} cache key
 * or the {@code assets/<ns>/<path>} string. These tests pin that the answers
 * are unchanged on both paths (unvaried, varied, cached, recycled entity id,
 * pack reinstall) and that the unvaried path no longer allocates per call.</p>
 */
class RandomEntitiesRuntimeAssetFastPathTest {

    private static final ResourceLocation ZOMBIE =
            new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png");
    private static final ResourceLocation VILLAGER =
            new ResourceLocation("minecraft", "textures/entity/villager/villager.png");
    private static final ResourceLocation PIG =
            new ResourceLocation("minecraft", "textures/entity/pig/pig.png");
    private static final byte[] PNG = {1, 2, 3};

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @AfterEach
    void resetRuntime() {
        RandomEntitiesRuntime.clear();
    }

    private static MobPackScanner.Index pack(String... pngPaths) throws IOException {
        Map<String, byte[]> files = new java.util.HashMap<>();
        for (String p : pngPaths) {
            files.put(p, PNG);
        }
        MobPackScanner.Index index = MobPackScanner.scan(PackResourceSource.ofMap(files)).index();
        assertFalse(index.isEmpty(), "fixture pack must be non-empty");
        return index;
    }

    private static MobPackScanner.Index zombiePack() throws IOException {
        return pack(
                "assets/minecraft/mcpatcher/mob/zombie/zombie_2.png",
                "assets/minecraft/mcpatcher/mob/zombie/zombie_3.png");
    }

    private static EntityZombie zombie(int entityId) {
        EntityZombie entity = new EntityZombie(null);
        entity.setEntityId(entityId);
        return entity;
    }

    /** The answer computed from the pure core resolver for {@code seed}, mapped the runtime's way. */
    private static ResourceLocation expected(MobPackScanner.Index index, ResourceLocation base, int seed) {
        String basePath = "assets/" + base.getNamespace() + "/" + base.getPath();
        MobPackScanner.MobAsset asset = index.lookup(basePath);
        assertNotNull(asset, "fixture texture must be varied by the pack");
        String chosen = RandomEntityResolver.resolveWithSeed(
                seed, basePath, asset.variants(), asset.rules(), 0, 0, 0, null);
        if (chosen.equals(basePath)) {
            return base;
        }
        String rest = chosen.substring("assets/".length());
        int slash = rest.indexOf('/');
        return new ResourceLocation(rest.substring(0, slash), rest.substring(slash + 1));
    }

    @Test
    void unvariedTextureReturnsTheCallersInstanceAndTouchesNoEntityState() throws IOException {
        RandomEntitiesRuntime.install(zombiePack());
        EntityZombie entity = zombie(11);

        assertSame(PIG, RandomEntitiesRuntime.resolve(entity, PIG));
        assertSame(PIG, RandomEntitiesRuntime.resolve(entity, PIG), "cached null asset answer");
        ResourceLocation pigCopy = new ResourceLocation("minecraft", "textures/entity/pig/pig.png");
        assertSame(pigCopy, RandomEntitiesRuntime.resolve(entity, pigCopy),
                "an equal but distinct location also returns the caller's instance");
        assertFalse(entity.getEntityData().hasKey(RandomEntitiesRuntime.NBT_SKIN),
                "an unvaried texture never seeds the entity");

        ResourceLocation notPng = new ResourceLocation("minecraft", "textures/entity/pig/pig");
        assertSame(notPng, RandomEntitiesRuntime.resolve(entity, notPng));
        assertNull(RandomEntitiesRuntime.resolve(entity, null));
        assertSame(PIG, RandomEntitiesRuntime.resolve(null, PIG));
    }

    @Test
    void variedTextureResolvesTheSeedVariantAndServesItFromTheCache() throws IOException {
        MobPackScanner.Index index = zombiePack();
        RandomEntitiesRuntime.install(index);

        for (int id = 40; id < 46; id++) {
            EntityZombie entity = zombie(id);
            ResourceLocation first = RandomEntitiesRuntime.resolve(entity, ZOMBIE);
            int seed = RandomEntitySeed.fromEntityId(id);
            assertEquals(expected(index, ZOMBIE, seed), first, "entity " + id);
            assertEquals(seed, (int) entity.getEntityData().getLong(RandomEntitiesRuntime.NBT_SKIN));
            assertSame(first, RandomEntitiesRuntime.resolve(entity, ZOMBIE), "cache hit, entity " + id);
            ResourceLocation zombieCopy = new ResourceLocation("minecraft", "textures/entity/zombie/zombie.png");
            assertSame(first, RandomEntitiesRuntime.resolve(entity, zombieCopy),
                    "an equal location shares the cache entry, entity " + id);
            // Interleaving an unvaried texture for the same entity changes nothing.
            assertSame(PIG, RandomEntitiesRuntime.resolve(entity, PIG));
            assertSame(first, RandomEntitiesRuntime.resolve(entity, ZOMBIE));
        }
    }

    @Test
    void recycledEntityIdIsReResolvedForTheNewEntity() throws IOException {
        MobPackScanner.Index index = zombiePack();
        RandomEntitiesRuntime.install(index);

        EntityZombie a = zombie(7);
        ResourceLocation forA = RandomEntitiesRuntime.resolve(a, ZOMBIE);
        int seedA = RandomEntitySeed.fromEntityId(7);
        assertEquals(expected(index, ZOMBIE, seedA), forA);

        // Same id, new instance, persisted seed chosen to land on a different variant (3 variants).
        int seedB = Math.floorMod(seedA, 3) + 1;
        EntityZombie b = zombie(7);
        b.getEntityData().setLong(RandomEntitiesRuntime.NBT_SKIN, seedB);
        // The unvaried texture first: it must not disturb the recycled-id handling.
        assertSame(PIG, RandomEntitiesRuntime.resolve(b, PIG));
        ResourceLocation forB = RandomEntitiesRuntime.resolve(b, ZOMBIE);
        assertEquals(expected(index, ZOMBIE, seedB), forB);
        assertNotEquals(forA, forB, "the stale cache entry of the old entity is not served");
        assertSame(forB, RandomEntitiesRuntime.resolve(b, ZOMBIE));
    }

    @Test
    void babyRuleReResolvesWhenTheEntityGrowsUp() throws IOException {
        Map<String, byte[]> files = new java.util.HashMap<>();
        files.put("assets/minecraft/mcpatcher/mob/zombie/zombie_2.png", PNG);
        files.put("assets/minecraft/mcpatcher/mob/zombie/zombie_3.png", PNG);
        files.put("assets/minecraft/mcpatcher/mob/zombie/zombie.properties",
                "skins.1=2\nbaby.1=true\nskins.2=3\n".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MobPackScanner.Index index = MobPackScanner.scan(PackResourceSource.ofMap(files)).index();
        assertFalse(index.isEmpty(), "fixture pack must be non-empty");
        RandomEntitiesRuntime.install(index);

        EntityZombie entity = zombie(21);
        entity.setChild(true);
        ResourceLocation baby = RandomEntitiesRuntime.resolve(entity, ZOMBIE);
        assertTrue(baby.getPath().endsWith("zombie_2.png"), "baby skin, got " + baby);
        assertSame(baby, RandomEntitiesRuntime.resolve(entity, ZOMBIE), "cached while still a baby");

        entity.setChild(false);
        ResourceLocation adult = RandomEntitiesRuntime.resolve(entity, ZOMBIE);
        assertTrue(adult.getPath().endsWith("zombie_3.png"),
                "growing up drops the cached baby answer, got " + adult);
        assertSame(adult, RandomEntitiesRuntime.resolve(entity, ZOMBIE), "cached while adult");

        entity.setChild(true);
        assertEquals(baby, RandomEntitiesRuntime.resolve(entity, ZOMBIE),
                "becoming a baby again re-resolves to the baby skin");
    }

    @Test
    void reinstallDropsTheTextureKeyedAssetAnswers() throws IOException {
        RandomEntitiesRuntime.install(zombiePack());
        EntityZombie entity = zombie(5);
        assertSame(PIG, RandomEntitiesRuntime.resolve(entity, PIG));

        MobPackScanner.Index pigPack = pack(
                "assets/minecraft/mcpatcher/mob/pig/pig_2.png",
                "assets/minecraft/mcpatcher/mob/pig/pig_3.png");
        RandomEntitiesRuntime.install(pigPack);
        int seed = RandomEntitySeed.fromEntityId(5);
        assertEquals(expected(pigPack, PIG, seed), RandomEntitiesRuntime.resolve(entity, PIG),
                "the previous pack's null answer for pig is gone");
        assertSame(ZOMBIE, RandomEntitiesRuntime.resolve(entity, ZOMBIE),
                "zombie is unvaried in the new pack");
    }

    @Test
    void concurrentReloadNeverPairsTheNewIndexWithTheOldPacksAsset() throws Exception {
        // install()/clear() clear the caches before publishing the new
        // index, so a lock-free probe that read the new index can never
        // obtain the previous pack's varied asset or cached miss. Race
        // resolvers against alternating installs: zombie is varied only
        // by the first pack and pig only by the second, so every answer
        // must be the base texture or that texture's own variant, and
        // once the final install has returned and the racers have joined,
        // answers are exactly the final pack's.
        MobPackScanner.Index zombiePack = zombiePack();
        MobPackScanner.Index pigPack = pack(
                "assets/minecraft/mcpatcher/mob/pig/pig_2.png",
                "assets/minecraft/mcpatcher/mob/pig/pig_3.png");
        RandomEntitiesRuntime.install(zombiePack);
        EntityZombie entity = zombie(5);
        assertSame(PIG, RandomEntitiesRuntime.resolve(entity, PIG),
                "seed the cached miss the reload must not pair with the pig pack");
        assertNotEquals(ZOMBIE, RandomEntitiesRuntime.resolve(entity, ZOMBIE),
                "seed the varied asset the reload must not pair with the pig pack");

        int racers = 4;
        java.util.concurrent.CountDownLatch start = new java.util.concurrent.CountDownLatch(1);
        java.util.concurrent.atomic.AtomicBoolean stop = new java.util.concurrent.atomic.AtomicBoolean();
        java.util.concurrent.atomic.AtomicReference<Throwable> failure =
                new java.util.concurrent.atomic.AtomicReference<>();
        Thread[] threads = new Thread[racers];
        for (int i = 0; i < racers; i++) {
            EntityZombie racerEntity = zombie(500 + i);
            threads[i] = new Thread(() -> {
                try {
                    start.await();
                    while (!stop.get()) {
                        ResourceLocation zombie = RandomEntitiesRuntime.resolve(racerEntity, ZOMBIE);
                        if (!zombie.equals(ZOMBIE)
                                && !zombie.getPath().startsWith("textures/entity/zombie/zombie_")) {
                            throw new AssertionError("zombie answered with " + zombie);
                        }
                        ResourceLocation pig = RandomEntitiesRuntime.resolve(racerEntity, PIG);
                        if (!pig.equals(PIG)
                                && !pig.getPath().startsWith("textures/entity/pig/pig_")) {
                            throw new AssertionError("pig answered with " + pig);
                        }
                    }
                } catch (Throwable t) {
                    failure.compareAndSet(null, t);
                    stop.set(true);
                }
            }, "re-asset-reload-racer-" + i);
            threads[i].start();
        }
        start.countDown();
        for (int round = 0; round < 200 && failure.get() == null; round++) {
            RandomEntitiesRuntime.install(round % 2 == 0 ? pigPack : zombiePack);
        }
        RandomEntitiesRuntime.install(pigPack);
        stop.set(true);
        for (Thread thread : threads) {
            thread.join(10_000);
            assertFalse(thread.isAlive(), "racer thread must finish: " + thread.getName());
        }
        if (failure.get() != null) {
            throw new AssertionError("concurrent reload racer failed", failure.get());
        }

        int seed = RandomEntitySeed.fromEntityId(5);
        assertSame(ZOMBIE, RandomEntitiesRuntime.resolve(entity, ZOMBIE),
                "zombie is unvaried in the final pack, no old-pack asset survives");
        assertEquals(expected(pigPack, PIG, seed), RandomEntitiesRuntime.resolve(entity, PIG),
                "pig is varied in the final pack, no old-pack cached miss survives");
    }

    @Test
    void unvariedTextureResolveDoesNotAllocatePerCall() throws IOException {
        java.lang.management.ThreadMXBean threads = java.lang.management.ManagementFactory.getThreadMXBean();
        Assumptions.assumeTrue(threads instanceof com.sun.management.ThreadMXBean,
                "per-thread allocation accounting needs the com.sun.management bean");
        com.sun.management.ThreadMXBean accounting = (com.sun.management.ThreadMXBean) threads;
        Assumptions.assumeTrue(accounting.isThreadAllocatedMemorySupported()
                && accounting.isThreadAllocatedMemoryEnabled(), "per-thread allocation accounting is off");

        RandomEntitiesRuntime.install(zombiePack());
        // Entity ids above the Integer cache range, as in a live world.
        EntityZombie[] entities = new EntityZombie[64];
        for (int i = 0; i < entities.length; i++) {
            entities[i] = zombie(100_000 + i);
        }
        int rounds = 100_000;
        ResourceLocation last = null;
        for (int r = 0; r < rounds; r++) {
            last = RandomEntitiesRuntime.resolve(entities[r & 63], PIG);
        }
        long thread = Thread.currentThread().threadId();
        long before = accounting.getThreadAllocatedBytes(thread);
        for (int r = 0; r < rounds; r++) {
            last = RandomEntitiesRuntime.resolve(entities[r & 63], PIG);
        }
        long allocated = accounting.getThreadAllocatedBytes(thread) - before;

        assertSame(PIG, last);
        // Before the change every call built "minecraft:<path>", "<that>:<id>" and
        // "assets/minecraft/<path>" (and boxed the id) - tens of megabytes over these rounds.
        assertTrue(allocated < 1_000_000L,
                "unvaried resolve allocated " + allocated + " bytes over " + rounds + " calls");
    }

    @Test
    void professionsRuleReResolvesWhenTheProfessionChanges() throws IOException {
        Map<String, byte[]> files = new java.util.HashMap<>();
        files.put("assets/minecraft/mcpatcher/mob/villager/villager_2.png", PNG);
        files.put("assets/minecraft/mcpatcher/mob/villager/villager_3.png", PNG);
        files.put("assets/minecraft/mcpatcher/mob/villager/villager.properties",
                "skins.1=2\nprofessions.1=0\nskins.2=3\n"
                        .getBytes(java.nio.charset.StandardCharsets.UTF_8));
        MobPackScanner.Index index = MobPackScanner.scan(PackResourceSource.ofMap(files)).index();
        assertFalse(index.isEmpty(), "fixture pack must be non-empty");
        RandomEntitiesRuntime.install(index);

        EntityVillager entity = new EntityVillager(null);
        entity.setEntityId(31);
        entity.setProfession(0);
        ResourceLocation farmer = RandomEntitiesRuntime.resolve(entity, VILLAGER);
        assertTrue(farmer.getPath().endsWith("villager_2.png"), "farmer skin, got " + farmer);
        assertSame(farmer, RandomEntitiesRuntime.resolve(entity, VILLAGER),
                "cached while still a farmer");

        entity.setProfession(1);
        ResourceLocation librarian = RandomEntitiesRuntime.resolve(entity, VILLAGER);
        assertTrue(librarian.getPath().endsWith("villager_3.png"),
                "changing profession drops the cached farmer answer, got " + librarian);
        assertSame(librarian, RandomEntitiesRuntime.resolve(entity, VILLAGER),
                "cached while a librarian");

        entity.setProfession(0);
        assertEquals(farmer, RandomEntitiesRuntime.resolve(entity, VILLAGER),
                "becoming a farmer again re-resolves to the farmer skin");

        // A non-villager resolving the same texture has no profession,
        // so the professions.N entry cannot match it.
        EntityZombie zombie = zombie(32);
        ResourceLocation zombieAnswer = RandomEntitiesRuntime.resolve(zombie, VILLAGER);
        assertTrue(zombieAnswer.getPath().endsWith("villager_3.png"),
                "no profession falls through to the plain entry, got " + zombieAnswer);
    }

    @Test
    void assetCacheCachedMissProbeIsLockFree() throws IOException {
        // Structural pin (labelled as such): the cached-miss answer is a
        // sentinel in a concurrent map, so resolve returns the unvaried
        // texture from one lock-free get instead of entering LOCK for a
        // containsKey+get on every per-entity call. Behavioural pins above
        // cover the answers, including reinstall dropping them; this pins
        // the probe shape those answers rely on.
        String source = java.nio.file.Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/mcpatcher/RandomEntitiesRuntime.java",
                "src/main/java/org/soutalab/facet/forge/mcpatcher/RandomEntitiesRuntime.java"));
        assertFalse(source.contains("ASSET_CACHE.containsKey"),
                "resolve must not double-probe ASSET_CACHE");
        assertTrue(source.contains("ConcurrentHashMap<ResourceLocation, MobPackScanner.MobAsset> ASSET_CACHE"),
                "ASSET_CACHE is concurrent so the cached-miss probe needs no lock");
        assertTrue(source.contains("NO_ASSET"), "cached misses are the NO_ASSET sentinel");
        // Publication order: install()/clear() clear ASSET_CACHE before
        // assigning mobIndex, so a probe that read the new index can never
        // pair it with the previous pack's cached asset or cached miss.
        for (String method : new String[] {"public static void clear()",
                "public static void install("}) {
            int at = source.indexOf(method);
            assertTrue(at >= 0, method + " must exist");
            int clear = source.indexOf("ASSET_CACHE.clear();", at);
            int publish = source.indexOf("mobIndex =", at);
            assertTrue(clear >= 0 && publish > clear,
                    method + " clears ASSET_CACHE before publishing mobIndex");
        }
        int resolve = source.indexOf("public static ResourceLocation resolve");
        int probe = source.indexOf("ASSET_CACHE.get(baseTexture)", resolve);
        int lock = source.indexOf("synchronized (LOCK)", resolve);
        assertTrue(probe >= 0 && probe < lock,
                "the cached-miss probe runs before LOCK is entered");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static java.nio.file.Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            java.nio.file.Path path = java.nio.file.Paths.get(candidate);
            if (java.nio.file.Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + java.nio.file.Paths.get("").toAbsolutePath());
    }
}
