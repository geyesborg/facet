package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.shaderpack.include.IncludeGraph;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;
import org.soutalab.facet.shader.shaderpack.option.ShaderPackOptions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * {@code ItemFlatteningMap} collapsed only {@code oak_boat} onto the
 * plain 1.12.2 {@code boat} item (the other five original species
 * already carry their modern names), but the species added since -
 * {@code mangrove_boat} (1.19), {@code cherry_boat} and
 * {@code bamboo_raft} (1.20), {@code pale_oak_boat} (1.21.4) - had no
 * rows, so a pack naming them in {@code item.properties} registered
 * them by identity and the held boat reported no material id.
 * {@code EntityFlatteningMap} already collapses the same four names
 * onto the one boat entity; the item side now matches.
 */
class ItemFlatteningNewerBoatContractTest {

    private static IdMap idMap(Path tempDir, String itemProperties) throws IOException {
        Files.writeString(tempDir.resolve("item.properties"), itemProperties,
                StandardCharsets.UTF_8);
        return new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    private static int itemId(IdMap idMap, String name) {
        return idMap.getItemIdMap().getInt(new NamespacedId("minecraft", name));
    }

    @Test
    void newerSpeciesBoatsResolveToPlainBoat(@TempDir Path tempDir) throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10050=minecraft:mangrove_boat minecraft:cherry_boat "
                        + "minecraft:pale_oak_boat minecraft:bamboo_raft\n");

        assertEquals(10050, itemId(idMap, "boat"));
        // The original species keep their own 1.12.2 items; naming
        // the newer boats must not claim them.
        assertEquals(-1, itemId(idMap, "spruce_boat"));
        assertEquals(-1, itemId(idMap, "dark_oak_boat"));
    }

    @Test
    void explicitBoatEntryWinsOverNewerSpeciesCollapse(@TempDir Path tempDir)
            throws IOException {
        IdMap idMap = idMap(tempDir,
                "item.10051=minecraft:mangrove_boat\n"
                        + "item.10052=minecraft:boat\n");

        assertEquals(10052, itemId(idMap, "boat"));
    }

    @Test
    void chestBoatsStayUnmapped(@TempDir Path tempDir) throws IOException {
        // Distinct modern items with no 1.12.2 counterpart: collapsing
        // them onto boat is a maintainer call, not a rename.
        IdMap idMap = idMap(tempDir,
                "item.10053=minecraft:oak_chest_boat minecraft:mangrove_chest_boat "
                        + "minecraft:bamboo_chest_raft\n");

        assertEquals(-1, itemId(idMap, "boat"));
    }
}
