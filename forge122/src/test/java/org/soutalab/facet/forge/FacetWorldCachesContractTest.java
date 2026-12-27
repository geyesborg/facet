package org.soutalab.facet.forge;

import net.minecraft.client.multiplayer.WorldClient;
import net.minecraft.entity.Entity;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.hud.HudCacheController;
import org.soutalab.facet.forge.mcpatcher.FacetCustomSky;
import org.soutalab.facet.forge.terrain.FacetTerrainDriver;
import org.soutalab.facet.impl.FacetLightCache;
import org.soutalab.facet.impl.render.FacetRenderSettings;
import org.soutalab.facet.impl.render.entity.EntityGatherer;
import org.soutalab.facet.impl.render.entity.EntityMembershipEpoch;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Executes the production world-boundary seat ({@link FacetTerrainDriver#setWorld}, called by
 * {@code RenderGlobalMixin.onWorldChanged}) against the caches that used to retain or outlive a
 * client world: the HUD structural world/dimension pair, Custom Sky's last world and smoothing
 * state, the shader frame feeder's previous-frame/mood state, the combined-light cache's rolled
 * world and entries, the particle light cache, the entity gatherers, and the entity-membership
 * epoch fast path.
 * <p>
 * A switch and a full unload ({@code setWorld(null)}) both clear every one of them; a same-dimension
 * reload resets the feeder's {@code havePrevious} so the new world's first frame snaps instead of
 * carrying the old world's motion field. The mixin wiring assertion covers the {@code loadWorld}
 * seat that runs the same reset before the RenderGlobal hook.
 */
class FacetWorldCachesContractTest {

    @Test
    void worldSwitchClearsEveryRetainedWorldCache() throws Exception {
        WorldClient oldWorld = TestInstances.allocate(WorldClient.class);
        WorldClient newWorld = TestInstances.allocate(WorldClient.class);
        FacetTerrainDriver driver = new FacetTerrainDriver();
        driver.setWorld(oldWorld);
        EntityGatherer gatherer = new EntityGatherer();
        seedCaches(oldWorld, gatherer);

        driver.setWorld(newWorld);

        assertCachesCleared(gatherer);
        driver.setWorld(null);
    }

    @Test
    void worldUnloadClearsEveryRetainedWorldCache() throws Exception {
        WorldClient oldWorld = TestInstances.allocate(WorldClient.class);
        FacetTerrainDriver driver = new FacetTerrainDriver();
        driver.setWorld(oldWorld);
        EntityGatherer gatherer = new EntityGatherer();
        seedCaches(oldWorld, gatherer);

        driver.setWorld(null);

        assertCachesCleared(gatherer);
    }

    @Test
    void sameDimensionReloadResetsFeederPreviousFrameState() throws Exception {
        WorldClient first = TestInstances.allocate(WorldClient.class);
        WorldClient second = TestInstances.allocate(WorldClient.class);
        FacetTerrainDriver driver = new FacetTerrainDriver();
        driver.setWorld(first);

        setStatic(ShaderFrameStateFeeder.class, "havePrevious", true);
        setStaticInt(ShaderFrameStateFeeder.class, "lastDimension", 0);
        setStatic(ShaderFrameStateFeeder.class, "moodWorld", first);

        driver.setWorld(second);

        assertFalse(getStaticBool(ShaderFrameStateFeeder.class, "havePrevious"),
                "a new world object in the same dimension must snap the previous matrix pair");
        assertEquals(Integer.MIN_VALUE, getStaticInt(ShaderFrameStateFeeder.class, "lastDimension"));
        assertNull(getStatic(ShaderFrameStateFeeder.class, "moodWorld"));
        driver.setWorld(null);
    }

    @Test
    void hudFrameHeadRecordsUnloadWhenNoWorldIsPresent() throws Exception {
        // Game-bound seat (Minecraft.getMinecraft cannot initialize in the headless
        // test JVM), so the null-world unload branch is pinned at the source seam;
        // the field release itself is executed through the boundary seat above.
        String hud = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/hud/HudCacheController.java",
                "src/main/java/org/soutalab/facet/forge/hud/HudCacheController.java"));
        assertTrue(hud.contains("if (mc == null || mc.world == null)"),
                "the active frame head must observe a missing client world");
        assertTrue(hud.contains("resetWorldState();"),
                "a frame head with no client world must release the retained world");
        assertTrue(hud.contains("this.lastWorld = null;"),
                "the reset must drop the retained WorldClient reference");
    }

    @Test
    void loadWorldMixinRunsWorldCacheResetForSwitchAndExit() throws Exception {
        String mixin = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/forge/mixin/core/MinecraftFunnelSummaryMixin.java",
                "src/main/java/org/soutalab/facet/forge/mixin/core/MinecraftFunnelSummaryMixin.java"));
        assertEquals(2, occurrences(mixin, "FacetWorldCaches.resetWorldState()"),
                "both loadWorld overloads must reset the world caches, for switches and unloads");
        assertTrue(mixin.contains("FacetLightCache.printFunnelSummaryOnWorldExit()"),
                "the null-world exit summary print must stay in the same hook");
    }

    private static void seedCaches(WorldClient world, EntityGatherer gatherer) throws Exception {
        setInstance(HudCacheController.INSTANCE, "lastWorld", world);
        setInstanceInt(HudCacheController.INSTANCE, "lastDimension", 0);

        setStatic(FacetCustomSky.class, "lastWorld", world);

        setStatic(ShaderFrameStateFeeder.class, "havePrevious", true);
        setStaticLong(ShaderFrameStateFeeder.class, "lastFrameNanos", 123L);
        setStaticInt(ShaderFrameStateFeeder.class, "lastDimension", 0);
        setStatic(ShaderFrameStateFeeder.class, "moodWorld", world);
        setStaticLong(ShaderFrameStateFeeder.class, "moodWorldTime", 123L);
        setStaticFloat(ShaderFrameStateFeeder.class, "moodValue", 0.5f);

        setStatic(FacetLightCache.class, "rolledWorld", world);
        setStaticLong(FacetLightCache.class, "tick", 123L);
        setStaticLong(FacetLightCache.class, "lightEpochSeen", 123L);
        combinedMap("COMBINED").put(1L, 2L);
        combinedMap("BRIGHTNESS").put(3L, 4L);

        FacetRenderSettings.particleLightCache().store(world, 1, 64, 2, 0x00F000A0);

        EntityMembershipEpoch.current(world);
        setInstance(gatherer, "gatheredFromWorld", world);
        Entity[] gathered = (Entity[]) getInstance(gatherer, "gathered");
        gathered[0] = TestInstances.allocate(StubEntity.class);
        setInstanceInt(gatherer, "gatheredCount", 1);
    }

    private static void assertCachesCleared(EntityGatherer gatherer) throws Exception {
        assertNull(getInstance(HudCacheController.INSTANCE, "lastWorld"),
                "the HUD controller must drop the retired world");
        assertEquals(Integer.MIN_VALUE,
                getInstanceInt(HudCacheController.INSTANCE, "lastDimension"),
                "the HUD controller must drop the retired dimension");

        assertNull(getStatic(FacetCustomSky.class, "lastWorld"),
                "Custom Sky must release the retired world reference");

        assertFalse(getStaticBool(ShaderFrameStateFeeder.class, "havePrevious"),
                "the feeder must drop the previous-frame matrix pair");
        assertEquals(0L, getStaticLong(ShaderFrameStateFeeder.class, "lastFrameNanos"));
        assertEquals(Integer.MIN_VALUE, getStaticInt(ShaderFrameStateFeeder.class, "lastDimension"));
        assertNull(getStatic(ShaderFrameStateFeeder.class, "moodWorld"),
                "the mood tracker must release the retired world reference");
        assertEquals(Long.MIN_VALUE, getStaticLong(ShaderFrameStateFeeder.class, "moodWorldTime"));
        assertEquals(0.0f, getStaticFloat(ShaderFrameStateFeeder.class, "moodValue"), 1e-6f);

        assertNull(getStatic(FacetLightCache.class, "rolledWorld"),
                "the light cache must release its rolled world");
        assertEquals(Long.MIN_VALUE, getStaticLong(FacetLightCache.class, "tick"));
        assertEquals(Long.MIN_VALUE, getStaticLong(FacetLightCache.class, "lightEpochSeen"));
        assertTrue(combinedMap("COMBINED").isEmpty(),
                "old-world combined-light entries must not survive the boundary");
        assertTrue(combinedMap("BRIGHTNESS").isEmpty(),
                "old-world brightness entries must not survive the boundary");

        assertEquals(0, FacetRenderSettings.particleLightCache().size(),
                "particle light entries from the old world must not survive the boundary");

        assertEquals(0, getInstanceInt(gatherer, "gatheredCount"),
                "the entity gatherer must clear its gathered membership");
        assertNull(getInstance(gatherer, "gatheredFromWorld"),
                "the entity gatherer must release the retired world");
        assertNull(((Entity[]) getInstance(gatherer, "gathered"))[0],
                "the gathered entity slot must be released");

        assertNull(getStatic(EntityMembershipEpoch.class, "lastWorld"),
                "the membership epoch fast path must release the retired world");
    }

    @SuppressWarnings("unchecked")
    private static Map<Long, Long> combinedMap(String name) throws Exception {
        return (Map<Long, Long>) getStatic(FacetLightCache.class, name);
    }

    private static Object getStatic(Class<?> type, String name) throws Exception {
        return field(type, name).get(null);
    }

    private static void setStatic(Class<?> type, String name, Object value) throws Exception {
        field(type, name).set(null, value);
    }

    private static boolean getStaticBool(Class<?> type, String name) throws Exception {
        return field(type, name).getBoolean(null);
    }

    private static void setStatic(Class<?> type, String name, boolean value) throws Exception {
        field(type, name).setBoolean(null, value);
    }

    private static int getStaticInt(Class<?> type, String name) throws Exception {
        return field(type, name).getInt(null);
    }

    private static void setStaticInt(Class<?> type, String name, int value) throws Exception {
        field(type, name).setInt(null, value);
    }

    private static long getStaticLong(Class<?> type, String name) throws Exception {
        return field(type, name).getLong(null);
    }

    private static void setStaticLong(Class<?> type, String name, long value) throws Exception {
        field(type, name).setLong(null, value);
    }

    private static float getStaticFloat(Class<?> type, String name) throws Exception {
        return field(type, name).getFloat(null);
    }

    private static void setStaticFloat(Class<?> type, String name, float value) throws Exception {
        field(type, name).setFloat(null, value);
    }

    private static Object getInstance(Object target, String name) throws Exception {
        return field(target.getClass(), name).get(target);
    }

    private static void setInstance(Object target, String name, Object value) throws Exception {
        field(target.getClass(), name).set(target, value);
    }

    private static int getInstanceInt(Object target, String name) throws Exception {
        return field(target.getClass(), name).getInt(target);
    }

    private static void setInstanceInt(Object target, String name, int value) throws Exception {
        field(target.getClass(), name).setInt(target, value);
    }

    private static Field field(Class<?> type, String name) throws Exception {
        Field field = type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    /** Allocated without a constructor: the gatherer's slot only needs an identity. */
    private static final class StubEntity extends Entity {
        private StubEntity() {
            super(null);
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

    private static int occurrences(String text, String needle) {
        int count = 0;
        for (int at = text.indexOf(needle); at >= 0; at = text.indexOf(needle, at + needle.length())) {
            count++;
        }
        return count;
    }

    private static Path findRepoFile(String repoRelative, String moduleRelative) {
        for (String candidate : new String[] {repoRelative, moduleRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from "
                + Paths.get("").toAbsolutePath());
    }
}
