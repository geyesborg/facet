package org.soutalab.facet.shader.shaderpack;

import com.google.common.collect.ImmutableList;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Skeleton/wither skeleton, the horse family and zombie villager
 * split into separate registry entities in 1.11, so in 1.12.2 the
 * runtime lookup already asks for each by name and the pack's plain
 * entry resolves it, the same way stray and husk (which never had
 * rows) resolve. Their old pre-split NBT rows in
 * {@code EntityFlatteningMap} (Skeleton/SkeletonType,
 * EntityHorse/Type, Zombie/IsVillager) could never change a
 * resolution, but registering them made
 * {@code hasEntityNbtEntries()} true for any pack naming those
 * common entities, which disables the render seat's per-class id
 * memo and serializes every rendered entity to NBT instead.
 */
class EntityPreSplitNbtRowsContractTest {

    private static BlockRenderingSettings settings(Path tempDir, String entityProperties)
            throws IOException {
        Files.writeString(tempDir.resolve("entity.properties"), entityProperties,
                StandardCharsets.UTF_8);
        IdMap idMap = new IdMap(tempDir,
                new ShaderPackOptions(new IncludeGraph(tempDir, ImmutableList.of()), Map.of()),
                List.of(new StringPair("MC_VERSION", "11202")));
        return BlockRenderingSettings.fromIdMap(idMap, 1.0f, false, true, true);
    }

    private static NamespacedId id(String name) {
        return new NamespacedId("minecraft", name);
    }

    @Test
    void splitEntitiesResolveByPlainEntryWithoutNbtEntries(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:skeleton
                entity.11=minecraft:wither_skeleton
                entity.12=minecraft:stray
                entity.13=minecraft:horse
                entity.14=minecraft:donkey
                entity.15=minecraft:mule
                entity.16=minecraft:zombie_horse
                entity.17=minecraft:skeleton_horse
                entity.18=minecraft:zombie_villager
                entity.19=minecraft:husk
                entity.20=minecraft:zombie
                """);

        assertEquals(10, settings.resolveEntityId(id("skeleton")));
        assertEquals(11, settings.resolveEntityId(id("wither_skeleton")));
        assertEquals(12, settings.resolveEntityId(id("stray")));
        assertEquals(13, settings.resolveEntityId(id("horse")));
        assertEquals(14, settings.resolveEntityId(id("donkey")));
        assertEquals(15, settings.resolveEntityId(id("mule")));
        assertEquals(16, settings.resolveEntityId(id("zombie_horse")));
        assertEquals(17, settings.resolveEntityId(id("skeleton_horse")));
        assertEquals(18, settings.resolveEntityId(id("zombie_villager")));
        assertEquals(19, settings.resolveEntityId(id("husk")));
        assertEquals(20, settings.resolveEntityId(id("zombie")));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveEntityId(id("creeper")));
        // No NBT entries: the render seat keeps its per-class memo
        // instead of serializing every rendered entity to NBT.
        assertFalse(settings.hasEntityNbtEntries());
    }

    @Test
    void elderGuardianStillRegistersItsNbtSplit(@TempDir Path tempDir)
            throws IOException {
        BlockRenderingSettings settings = settings(tempDir, """
                entity.10=minecraft:skeleton
                entity.30=minecraft:elder_guardian
                entity.31=minecraft:guardian
                """);

        // The 1.13 elder split is the one row that must stay: the
        // runtime only ever asks for guardian, with Elder deciding.
        assertTrue(settings.hasEntityNbtEntries());
        assertEquals(30, settings.resolveEntityId(id("guardian"),
                Map.of("Elder", "1")::get));
        assertEquals(31, settings.resolveEntityId(id("guardian"),
                Map.of("Elder", "0")::get));
        assertEquals(10, settings.resolveEntityId(id("skeleton")));
    }
}
