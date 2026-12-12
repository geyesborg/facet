package org.soutalab.facet.forge.terrain;

import net.minecraft.client.multiplayer.WorldClient;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.light.MinecraftDynamicLightService;
import org.soutalab.facet.vulkan.DynamicLightService;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.TestInstances;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

/**
 * Issue #1602 regression contract: the settings key, the gather implementation and the Lane 1
 * consumer all existed, but no production seat ever connected them. This executes the production
 * world boundary - {@link FacetTerrainDriver#setWorld} - against a recording backend and judges
 * the service it actually receives; no source-string pin is needed because the wiring is a
 * behavioural contract.
 * <p>
 * The second half pins the boundary's lifetime rule: the CPU mirror's snapshot names its world
 * strongly, so switching or leaving a world must drop that reference instead of pinning an
 * unloaded {@code WorldClient} until some later gather happens to overwrite it.
 */
class DynamicLightServiceWiringContractTest {

    /** Records only the dynamic-light seat; every other backend seat is a default. */
    private static final class RecordingBackend implements FacetBackend {
        final List<DynamicLightService> lightServices = new ArrayList<>();

        @Override
        public String getName() {
            return "dynamic-light-recording";
        }

        @Override
        public void updateTimings() {
        }

        @Override
        public String getTransferQueueDebugString() {
            return "";
        }

        @Override
        public void delete() {
        }

        @Override
        public void facet$setDynamicLightService(DynamicLightService service) {
            lightServices.add(service);
        }
    }

    private RecordingBackend backend;
    private FacetBackend previousBackend;

    @BeforeEach
    void installRecordingBackend() {
        previousBackend = FacetBackends.current();
        backend = new RecordingBackend();
        FacetBackends.install(backend);
    }

    @AfterEach
    void restoreBackend() {
        FacetBackends.install(previousBackend);
        MinecraftDynamicLightService.clearWorldSnapshot();
    }

    @Test
    void worldEntryInstallsTheMinecraftServiceAndWorldExitRemovesIt() throws Exception {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        WorldClient world = TestInstances.allocate(WorldClient.class);

        driver.setWorld(world);
        assertEquals(1, backend.lightServices.size(),
                "one world boundary pushes the service once");
        assertSame(MinecraftDynamicLightService.INSTANCE, backend.lightServices.get(0),
                "the pushed service is the Minecraft-backed gather");

        driver.setWorld(world);
        assertEquals(1, backend.lightServices.size(),
                "re-entering the same world is a no-op, not repeated boundary work");

        driver.setWorld(null);
        assertEquals(2, backend.lightServices.size(),
                "leaving the world updates the seat once");
        assertNull(backend.lightServices.get(1),
                "the menu backend gathers no dynamic lights");
    }

    @Test
    void worldBoundaryDropsTheSnapshotWorldReference() throws Exception {
        Field snapshotWorld = MinecraftDynamicLightService.class.getDeclaredField("snapshotWorld");
        Field snapshotCount = MinecraftDynamicLightService.class.getDeclaredField("snapshotCount");
        snapshotWorld.setAccessible(true);
        snapshotCount.setAccessible(true);
        WorldClient oldWorld = TestInstances.allocate(WorldClient.class);
        snapshotWorld.set(MinecraftDynamicLightService.INSTANCE, oldWorld);
        snapshotCount.setInt(MinecraftDynamicLightService.INSTANCE, 3);

        new FacetTerrainDriver().setWorld(TestInstances.allocate(WorldClient.class));

        assertNull(snapshotWorld.get(MinecraftDynamicLightService.INSTANCE),
                "a world switch must not pin the old client world");
        assertEquals(0, snapshotCount.getInt(MinecraftDynamicLightService.INSTANCE),
                "the old world's sources do not survive the boundary");
    }
}
