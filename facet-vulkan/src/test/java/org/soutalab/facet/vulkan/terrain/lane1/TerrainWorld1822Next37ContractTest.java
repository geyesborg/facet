package org.soutalab.facet.vulkan.terrain.lane1;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.frame.CameraPose;
import org.soutalab.facet.core.frame.FrustumPlanes;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Contract for the #1822 next37 bundle: {@code TerrainWorld}'s
 * block-entity registry on main {@code 91ccab91d}.
 *
 * <p>Converted seat: {@code forEachBlockEntityIn} walked the fastutil
 * {@code Long2ObjectOpenHashMap.values()} in an enhanced-for, allocating
 * a fastutil iterator on every per-frame shadow gather (callers
 * {@code PackTerrainSnapshot} and {@code TerrainDrawStage}). The
 * registry is now a dense snapshot maintained on the rare put/remove
 * path (key-to-slot index plus swap-remove), and the gather is a plain
 * array scan.
 *
 * <p>Behaviour is exercised directly against the production code
 * (device-free). One pin is structural, as AGENTS.md permits when
 * stated so: the allocation contract itself is that the gather method
 * contains no {@code .values()} walk - its body is checked with
 * comments stripped.
 */
class TerrainWorld1822Next37ContractTest {

    private static final CameraPose ORIGIN = new CameraPose(0.0, 64.0, 0.0, 0.0f, 0.0f);

    private static Set<TerrainWorld.BlockEntityEntry> gathered(TerrainWorld world) {
        List<TerrainWorld.BlockEntityEntry> visited = new ArrayList<>();
        world.forEachBlockEntityIn(FrustumPlanes.permissive(), ORIGIN, visited::add);
        assertEquals(visited.size(), new HashSet<>(visited).size(), "gather visited an entry twice");
        return new HashSet<>(visited);
    }

    private static TerrainWorld.BlockEntityEntry e(int x, int y, int z, int t) {
        return new TerrainWorld.BlockEntityEntry(x, y, z, t);
    }

    @Test
    void gatherMatchesRegistryAfterGrowthOverwriteAndSwapRemoves() {
        TerrainWorld world = new TerrainWorld(null);
        Set<TerrainWorld.BlockEntityEntry> expected = new HashSet<>();
        // Grow past the initial dense capacity (8).
        for (int i = 0; i < 40; i++) {
            world.putBlockEntity(i, 64, i * 2, 100 + i);
            expected.add(e(i, 64, i * 2, 100 + i));
        }
        assertEquals(40, world.blockEntityCount());
        assertEquals(expected, gathered(world));
        assertEquals(expected, new HashSet<>(world.blockEntitiesIn(FrustumPlanes.permissive(), ORIGIN)));

        // Overwrite in place: same position, new type id, no duplicate.
        world.putBlockEntity(5, 64, 10, 999);
        expected.remove(e(5, 64, 10, 105));
        expected.add(e(5, 64, 10, 999));
        assertEquals(40, world.blockEntityCount());
        assertEquals(expected, gathered(world));

        // Remove a middle entry (swap-remove moves the last into its
        // slot), the last entry, and an absent entry.
        assertTrue(world.removeBlockEntity(5, 64, 10));
        expected.remove(e(5, 64, 10, 999));
        assertTrue(world.removeBlockEntity(39, 64, 78));
        expected.remove(e(39, 64, 78, 139));
        assertFalse(world.removeBlockEntity(5, 64, 10));
        assertFalse(world.removeBlockEntity(12345, 64, 0));
        assertEquals(38, world.blockEntityCount());
        assertEquals(expected, gathered(world));

        // Re-registering a removed position works and is gathered.
        world.putBlockEntity(5, 64, 10, 555);
        expected.add(e(5, 64, 10, 555));
        assertEquals(expected, gathered(world));

        // Drain to empty: every removal reports true exactly once.
        for (TerrainWorld.BlockEntityEntry entry : new ArrayList<>(expected)) {
            assertTrue(world.removeBlockEntity(entry.blockX(), entry.blockY(), entry.blockZ()),
                    "removal failed for " + entry);
        }
        assertEquals(0, world.blockEntityCount());
        assertTrue(gathered(world).isEmpty());
    }

    @Test
    void callbackAndListFormsAgreeAfterRemovals() {
        TerrainWorld world = new TerrainWorld(null);
        world.putBlockEntity(1, 64, 1, 7);
        world.putBlockEntity(2, 64, 2, 8);
        world.putBlockEntity(3, 65, 3, 9);
        world.removeBlockEntity(2, 64, 2);
        List<TerrainWorld.BlockEntityEntry> listed =
                world.blockEntitiesIn(FrustumPlanes.permissive(), ORIGIN);
        List<TerrainWorld.BlockEntityEntry> visited = new ArrayList<>();
        world.forEachBlockEntityIn(FrustumPlanes.permissive(), ORIGIN, visited::add);
        assertEquals(listed, visited);
        assertEquals(Set.of(e(1, 64, 1, 7), e(3, 65, 3, 9)), new HashSet<>(visited));
    }

    @Test
    void gatherBodyContainsNoValuesWalk() throws IOException {
        String source = read("facet-vulkan/src/main/java/org/soutalab/facet/vulkan/terrain/lane1/TerrainWorld.java");
        String code = source.replaceAll("(?s)/\\*.*?\\*/", "").replaceAll("//[^\\n]*", "");
        assertFalse(code.contains(".values()"), "gather still walks a map values() view");
        assertFalse(code.contains("Long2ObjectOpenHashMap"), "value map is still the registry store");
        String body = methodBody(code, "forEachBlockEntityIn");
        assertTrue(body.contains("denseEntries"), "gather does not scan the dense snapshot");
    }

    private static String read(String path) throws IOException {
        Path p = Paths.get(path);
        if (!Files.exists(p)) {
            p = Paths.get("..").resolve(path);
        }
        return Files.readString(p);
    }

    private static String methodBody(String source, String name) {
        int start = source.indexOf(name);
        assertTrue(start >= 0, "method not found: " + name);
        int brace = source.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < source.length(); i++) {
            char c = source.charAt(i);
            if (c == '{') {
                depth++;
            } else if (c == '}' && --depth == 0) {
                return source.substring(brace, i + 1);
            }
        }
        throw new AssertionError("unterminated method: " + name);
    }
}
