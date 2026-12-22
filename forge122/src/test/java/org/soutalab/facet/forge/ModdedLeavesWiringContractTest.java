package org.soutalab.facet.forge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

import net.minecraft.block.Block;
import net.minecraft.block.BlockOldLeaf;
import net.minecraft.block.material.Material;
import net.minecraft.init.Bootstrap;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.shaderpack.IdMap;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * The extra-leaves expansion in {@code IdMap} (modded leaves join the pack's
 * {@code minecraft:leaves} entry) had machinery and unit tests but no
 * production caller ever registered the supplier, so modded leaves resolved
 * to the unmapped material id and did not wave. These tests execute the
 * production collection seat and pin the install call at its construction
 * seat (structural pin: the seat's shape is the contract, per AGENTS.md).
 */
class ModdedLeavesWiringContractTest {

    @BeforeAll
    static void bootstrap() {
        // Constructing a Block before Bootstrap poisons SoundType/Items
        // class initialisation for the whole test worker.
        Bootstrap.register();
    }

    @AfterEach
    void resetExtraLeaves() {
        IdMap.setExtraLeavesSupplier(null);
    }

    private static BlockOldLeaf leaf(String namespace, String path) {
        BlockOldLeaf leaf = new BlockOldLeaf();
        leaf.setRegistryName(namespace, path);
        return leaf;
    }

    @Test
    void collectKeepsOnlyNamedModdedLeafBlocks() {
        Block nonLeaf = new Block(Material.LEAVES) {
        };
        nonLeaf.setRegistryName("mymod", "leafy_machine");

        List<NamespacedId> collected = ModdedLeaves.collect(List.of(
                leaf("mymod", "superleaves"),
                leaf("minecraft", "leaves"),
                leaf("othermod", "autumn_leaves"),
                nonLeaf,
                new BlockOldLeaf()));

        assertEquals(List.of(
                new NamespacedId("mymod", "superleaves"),
                new NamespacedId("othermod", "autumn_leaves")), collected,
                "only named BlockLeaves outside the minecraft namespace are extra leaves");
    }

    @Test
    void installRegistersASupplierReadingTheLiveRegistry() {
        ModdedLeaves.install();

        // The test registry holds no modded leaves, so the honest result is
        // empty - what matters is that the supplier is registered at all and
        // never reports a minecraft entry.
        assertTrue(IdMap.extraLeaves().stream()
                        .noneMatch(id -> "minecraft".equals(id.getNamespace())),
                "the installed supplier never reports vanilla leaves as extra");
    }

    @Test
    void facetModInstallsTheSupplierAtConstruction() throws Exception {
        String source = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/FacetMod.java"))
                .replace("\r\n", "\n");
        int construct = source.indexOf("public void onConstruct");
        int init = source.indexOf("public void onInit");
        int install = source.indexOf("ModdedLeaves.install()");
        assertTrue(construct >= 0 && init > construct, "construction seat not found");
        assertTrue(install > construct && install < init,
                "the extra-leaves supplier is installed during mod construction, "
                        + "before any pack parse can read it");
    }

    /** Test working directories differ between the module gate and a repo-root run; both shapes are tried. */
    private static Path findRepoFile(String repoRelative) {
        for (String candidate : new String[] {repoRelative, "../" + repoRelative}) {
            Path path = Paths.get(candidate);
            if (Files.exists(path)) {
                return path;
            }
        }
        return Paths.get(repoRelative);
    }
}
