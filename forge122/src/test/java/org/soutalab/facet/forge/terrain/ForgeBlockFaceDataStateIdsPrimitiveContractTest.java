package org.soutalab.facet.forge.terrain;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Perf-seat contract for {@code ForgeBlockFaceData}'s state-id table (issue #1822 seat 107).
 * <p>
 * The scanner asks {@code idOfState}/{@code denseIdOfState} per palette and actual state on
 * the meshing path. The table was an {@code IdentityHashMap<IBlockState, Integer>}, so every
 * lookup answered with a boxed {@code Integer} to dereference. It is now a
 * {@code Reference2IntOpenHashMap} (the {@code LodPalette} precedent): identity keying is
 * preserved exactly — an equals-keyed map would merge distinct-but-equal states onto one
 * row — values are primitive, and absent reads as the -1 default, which is exactly the old
 * null answer both readers already degraded on.
 */
class ForgeBlockFaceDataStateIdsPrimitiveContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void productionTableAnswersPrimitiveIdsAndMinusOneForAbsent() {
        List<IBlockState> states = ForgeBlockFaceData.denseStates();
        Reference2IntOpenHashMap<IBlockState> ids = ForgeBlockFaceData.denseStateIds(states);

        assertEquals(states.size(), ids.size(), "one entry per dense row");
        assertEquals(0, ids.getInt(Blocks.AIR.getDefaultState()), "air owns id 0, stored not absent");
        for (int id = 0; id < states.size(); id++) {
            assertEquals(id, ids.getInt(states.get(id)), "row " + id);
        }
        Set<Integer> paneIds = new HashSet<>();
        for (IBlockState state : Blocks.GLASS_PANE.getBlockState().getValidStates()) {
            paneIds.add(ids.getInt(state));
        }
        assertEquals(16, paneIds.size(), "identity keying keeps every pane state on its own row");
        assertEquals(-1, ids.getInt(null), "absent reads as -1, the old null answer");
    }

    @Test
    void identityKeyingDoesNotMergeEqualButDistinctKeys() {
        Reference2IntOpenHashMap<Object> ids = new Reference2IntOpenHashMap<>();
        ids.defaultReturnValue(-1);
        Object first = new String("state");
        Object second = new String("state");
        ids.put(first, 3);
        ids.put(second, 7);
        assertEquals(2, ids.size(), "equal-but-distinct keys keep separate rows");
        assertEquals(3, ids.getInt(first));
        assertEquals(7, ids.getInt(second));
        assertEquals(-1, ids.getInt(new String("state")), "a third equal instance is absent");
    }

    @Test
    void readersProbePrimitivelyWithNoBoxedGet() throws Exception {
        String source = readSource(
                "org/soutalab/facet/forge/terrain/ForgeBlockFaceData.java");
        assertTrue(source.contains(
                        "private final Reference2IntOpenHashMap<IBlockState> stateIds;"),
                "the state-id table is identity-keyed with primitive values");
        assertTrue(source.contains("int id = stateIds.getInt(state);"),
                "idOfState probes primitively");
        assertTrue(source.contains("return stateIds.getInt(state);"),
                "denseIdOfState probes primitively");
        assertTrue(source.contains("ids.defaultReturnValue(-1);"),
                "absent reads as -1, exactly the old null answer");
        assertFalse(source.contains("stateIds.get(state)"),
                "no boxed get left on the meshing-path readers");
        assertFalse(source.contains("tables.stateIds.get("),
                "no boxed get left on the build/census readers");
    }

    private static String readSource(String relPath) throws Exception {
        Path[] candidates = {
                Paths.get("forge122/src/main/java").resolve(relPath),
                Paths.get("src/main/java").resolve(relPath),
                Paths.get("../forge122/src/main/java").resolve(relPath),
        };
        for (Path p : candidates) {
            if (Files.isRegularFile(p)) {
                return Files.readString(p).replace("\r\n", "\n");
            }
        }
        throw new IllegalStateException("source file not found: " + relPath);
    }
}
