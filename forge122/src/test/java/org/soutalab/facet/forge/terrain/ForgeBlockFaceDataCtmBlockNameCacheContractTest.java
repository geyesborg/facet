package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Contract for the CTM block-name cache (#6817): {@code ctmBlockName} is asked per
 * face and per neighbour probe on mesh workers, so it must answer a cached immutable
 * string instead of allocating a fresh one from {@code ResourceLocation.toString()}
 * on every call, while keeping the old empty-string answer for a block with no
 * registry name and staying safe across table rebuilds and bounds.
 */
class ForgeBlockFaceDataCtmBlockNameCacheContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void repeatedCallsReturnTheSameCachedName() throws Exception {
        Block named = new Block(Material.ROCK) { };
        named.setRegistryName("facet", "cached_block");
        List<IBlockState> states = new ArrayList<>();
        states.add(Blocks.STONE.getDefaultState());
        List<IBlockState> paneStates = Blocks.GLASS_PANE.getBlockState().getValidStates();
        states.addAll(paneStates);
        states.add(named.getDefaultState());
        ForgeBlockFaceData data = table(states.toArray(new IBlockState[0]));

        String stone = data.ctmBlockName(0);
        assertEquals("minecraft:stone", stone);
        assertSame(stone, data.ctmBlockName(0),
                "a repeated probe returns the already cached string, not a fresh copy");

        String pane = data.ctmBlockName(1);
        assertEquals("minecraft:glass_pane", pane);
        for (int id = 1; id < 1 + paneStates.size(); id++) {
            assertSame(pane, data.ctmBlockName(id),
                    "all states of one block share the cached name string");
        }

        int namedId = 1 + paneStates.size();
        String custom = data.ctmBlockName(namedId);
        assertEquals("facet:cached_block", custom);
        assertSame(custom, data.ctmBlockName(namedId));
    }

    @Test
    void nullRegistryNameIsEmptyAndOutOfRangeIdsAreSafe() throws Exception {
        Block unnamed = new Block(Material.ROCK) { };
        ForgeBlockFaceData data = table(unnamed.getDefaultState());

        assertEquals("", data.ctmBlockName(0),
                "a block with no registry name keeps the empty-string answer");
        assertEquals("", data.ctmBlockName(-1),
                "a negative id outside the table answers nameless instead of throwing");
        assertEquals("", data.ctmBlockName(1),
                "an id past the table answers nameless instead of throwing");
        assertEquals("", data.ctmBlockName(Integer.MAX_VALUE));
    }

    @Test
    void rebuiltTableAnswersItsOwnNamesAndGrownIds() throws Exception {
        Block first = new Block(Material.ROCK) { };
        first.setRegistryName("facet", "first");
        ForgeBlockFaceData old = table(first.getDefaultState());
        assertEquals("facet:first", old.ctmBlockName(0));
        assertEquals("", old.ctmBlockName(1),
                "an id that only exists on a rebuilt grown table is out of bounds on the old one");

        Block second = new Block(Material.ROCK) { };
        second.setRegistryName("facet", "second");
        ForgeBlockFaceData grown = table(Blocks.DIRT.getDefaultState(),
                second.getDefaultState(), Blocks.STONE.getDefaultState());
        assertEquals("minecraft:dirt", grown.ctmBlockName(0));
        assertEquals("facet:second", grown.ctmBlockName(1));
        assertEquals("minecraft:stone", grown.ctmBlockName(2));
        assertEquals("", grown.ctmBlockName(3));
        assertEquals("facet:first", old.ctmBlockName(0),
                "a rebuilt table does not overwrite the old table's names");
    }

    @Test
    void concurrentFirstReadsShareTheSamePublishedStrings() throws Exception {
        Block named = new Block(Material.ROCK) { };
        named.setRegistryName("facet", "worker_block");
        List<IBlockState> states = new ArrayList<>();
        states.add(Blocks.STONE.getDefaultState());
        List<IBlockState> paneStates = Blocks.GLASS_PANE.getBlockState().getValidStates();
        states.addAll(paneStates);
        states.add(named.getDefaultState());
        IBlockState[] stateArray = states.toArray(new IBlockState[0]);
        ForgeBlockFaceData data = table(stateArray);

        int workers = 4;
        ExecutorService pool = Executors.newFixedThreadPool(workers);
        CountDownLatch start = new CountDownLatch(1);
        try {
            List<Future<String[]>> reads = new ArrayList<>();
            for (int worker = 0; worker < workers; worker++) {
                reads.add(pool.submit(() -> {
                    start.await();
                    String[] seen = new String[stateArray.length];
                    for (int id = 0; id < seen.length; id++) {
                        seen[id] = data.ctmBlockName(id);
                    }
                    return seen;
                }));
            }
            start.countDown();
            String[] first = reads.get(0).get(10, TimeUnit.SECONDS);
            assertEquals("minecraft:stone", first[0]);
            for (int id = 1; id < 1 + paneStates.size(); id++) {
                assertEquals("minecraft:glass_pane", first[id]);
            }
            assertEquals("facet:worker_block", first[stateArray.length - 1]);
            for (int worker = 1; worker < workers; worker++) {
                String[] other = reads.get(worker).get(10, TimeUnit.SECONDS);
                for (int id = 0; id < first.length; id++) {
                    assertSame(first[id], other[id],
                            "concurrent readers see the same cached string for state " + id);
                }
            }
        } finally {
            pool.shutdownNow();
        }
    }

    private static ForgeBlockFaceData table(IBlockState... states) throws Exception {
        ForgeBlockFaceData.Tables tables = new ForgeBlockFaceData.Tables();
        tables.size = states.length;
        tables.allocate();
        tables.statesList = List.of(states);
        Reference2IntOpenHashMap<IBlockState> ids = new Reference2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        for (int i = 0; i < states.length; i++) {
            ids.put(states[i], i);
        }
        tables.stateIds = ids;
        tables.columnTintCacheable = new boolean[states.length];
        tables.blockColorMapSize = -1;
        Constructor<ForgeBlockFaceData> ctor = ForgeBlockFaceData.class.getDeclaredConstructor(
                AtlasSpriteIndex.class, ForgeBlockFaceData.Tables.class,
                Class.forName("org.soutalab.facet.shader.block_rendering.BlockRenderingSettings"));
        ctor.setAccessible(true);
        return ctor.newInstance(new AtlasSpriteIndex(), tables, null);
    }
}
