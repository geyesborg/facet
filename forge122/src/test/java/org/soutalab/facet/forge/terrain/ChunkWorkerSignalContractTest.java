package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.client.renderer.chunk.ChunkCompileTaskGenerator;
import net.minecraft.util.math.BlockPos;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Mods learn that terrain is ready by hooking vanilla's {@code ChunkRenderWorker.processTask}. This
 * renderer never runs that worker, so {@link ChunkWorkerSignal} passes every accepted section through
 * the method as an already finished task. Both halves run here: the real vanilla method with the real
 * task, and the driver's real drain deciding which sections are reported.
 */
class ChunkWorkerSignalContractTest {

    /** Stands where a mod's hook stands: it sees every task the worker is handed, then vanilla runs. */
    private static final class ObservedSignal extends ChunkWorkerSignal {
        final List<BlockPos> built = new ArrayList<>();
        ChunkCompileTaskGenerator task;

        @Override
        protected void processTask(ChunkCompileTaskGenerator generator) throws InterruptedException {
            this.task = generator;
            this.built.add(generator.getRenderChunk().getPosition().toImmutable());
            super.processTask(generator);
        }
    }

    @Test
    void vanillaLeavesTheFinishedTaskAlone() {
        ObservedSignal signal = new ObservedSignal();

        signal.sectionBuilt(null, 3, 1, -2);
        signal.sectionBuilt(null, -4, 15, 0);

        assertEquals(List.of(new BlockPos(48, 16, -32), new BlockPos(-64, 240, 0)), signal.built,
                "each call must reach the hooked method once, with the section's own block position");
        assertTrue(signal.task.isFinished());
        assertEquals(ChunkCompileTaskGenerator.Status.DONE, signal.task.getStatus(),
                "vanilla must not start compiling the task");
        assertEquals(ChunkCompileTaskGenerator.Type.REBUILD_CHUNK, signal.task.getType());
        assertNull(signal.task.getCompiledChunk(), "vanilla must not build anything for the task");
    }

    @Test
    void onlyAcceptedSectionsAreReported() throws Exception {
        FacetTerrainDriver driver = new FacetTerrainDriver();
        TerrainBuildScheduler scheduler = new TerrainBuildScheduler(2);
        ObservedSignal signal = new ObservedSignal();
        boolean[] accept = {true};
        FacetBackend previous = FacetBackends.current();
        FacetBackends.install((FacetBackend) Proxy.newProxyInstance(FacetBackend.class.getClassLoader(),
                new Class<?>[]{FacetBackend.class}, (proxy, method, args) -> answer(method, accept[0])));
        try {
            setField(driver, "scheduler", scheduler);
            setField(driver, "faceDataGeneration", 1);
            setField(driver, "chunkWorkerSignal", signal);

            drain(driver, 3, 1, -2);
            assertEquals(List.of(new BlockPos(48, 16, -32)), signal.built);

            accept[0] = false;
            drain(driver, 4, 1, -2);
            assertEquals(1, signal.built.size(), "a refused section is not on screen and must not be reported");
        } finally {
            FacetBackends.install(previous);
            scheduler.close();
        }
    }

    private static Object answer(Method method, boolean accept) {
        String name = method.getName();
        if (name.startsWith("facet$lane1UploadSection") || "facet$lane1HasSection".equals(name)) {
            return accept;
        }
        Class<?> type = method.getReturnType();
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return 0;
        if (type == long.class) return 0L;
        if (type == float.class) return 0.0f;
        if (type == double.class) return 0.0;
        return null;
    }

    @SuppressWarnings("unchecked")
    private static void drain(FacetTerrainDriver driver, int x, int y, int z) throws Exception {
        Method keyOf = FacetTerrainDriver.class.getDeclaredMethod("key", int.class, int.class, int.class);
        keyOf.setAccessible(true);
        long key = (Long) keyOf.invoke(null, x, y, z);
        ((LongOpenHashSet) field(driver, "present")).add(key);
        Map<Long, CompletableFuture<?>> pending = (Map<Long, CompletableFuture<?>>) field(driver, "pending");
        pending.put(key, CompletableFuture.completedFuture(new MeshBuffers()));
        ((Long2IntOpenHashMap) field(driver, "pendingBuildGenerations")).put(key, 1);
        Method drain = FacetTerrainDriver.class.getDeclaredMethod("drainFinishedBuilds");
        drain.setAccessible(true);
        // The drain spreads its work over frames.
        for (int frame = 0; frame < 4 && !pending.isEmpty(); frame++) {
            drain.invoke(driver);
        }
        assertTrue(pending.isEmpty(), "the build was drained");
    }

    private static Object field(Object target, String name) throws Exception {
        Field field = FacetTerrainDriver.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.get(target);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = FacetTerrainDriver.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
