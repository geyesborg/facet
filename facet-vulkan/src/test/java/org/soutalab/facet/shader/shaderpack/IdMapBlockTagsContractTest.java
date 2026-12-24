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

/**
 * The contract for {@code block.<id>=%<tag>} consumption: tag entries parsed into
 * {@link IdMap#getTagEntries()} previously had no caller, so packs mapping vanilla tags
 * (e.g. {@code block.2=%minecraft:leaves}) silently mapped nothing. The built settings
 * must resolve every 1.12.2 member block of the tag to the pack's id - members expand
 * through the same modern-name flattening literal entries get - while an unresolvable
 * tag name refuses loudly instead of widening to everything.
 */
class IdMapBlockTagsContractTest {

    private static ShaderPackOptions emptyOptions(Path root) {
        return new ShaderPackOptions(new IncludeGraph(root, ImmutableList.of()), Map.of());
    }

    private static IdMap load(Path tempDir) {
        return new IdMap(tempDir, emptyOptions(tempDir),
                List.of(new StringPair("MC_VERSION", "11202")));
    }

    @Test
    void leafTagResolvesEveryMemberBlock(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.7=%minecraft:leaves
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(7, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 0));
        assertEquals(7, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 3));
        assertEquals(7, settings.resolveBlockId(new NamespacedId("minecraft", "leaves2"), 0));
        assertEquals(7, settings.resolveBlockId(new NamespacedId("minecraft", "leaves2"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void colorAndFamilyTagsCoverTheMetaRange(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.3=%minecraft:wool
                block.5=%minecraft:planks %minecraft:stairs
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(3, settings.resolveBlockId(new NamespacedId("minecraft", "wool"), 0));
        assertEquals(3, settings.resolveBlockId(new NamespacedId("minecraft", "wool"), 15));
        assertEquals(5, settings.resolveBlockId(new NamespacedId("minecraft", "planks"), 5));
        assertEquals(5, settings.resolveBlockId(new NamespacedId("minecraft", "oak_stairs"), 0));
        assertEquals(5, settings.resolveBlockId(new NamespacedId("minecraft", "brick_stairs"), 0));
        assertEquals(5, settings.resolveBlockId(new NamespacedId("minecraft", "quartz_stairs"), 0));
    }

    @Test
    void explicitEntryBeatsTagMembership(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.2=%minecraft:leaves
                block.9=minecraft:leaves:3
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(9, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 3));
        assertEquals(2, settings.resolveBlockId(new NamespacedId("minecraft", "leaves"), 0));
        assertEquals(2, settings.resolveBlockId(new NamespacedId("minecraft", "leaves2"), 0));
    }

    @Test
    void anvilTagCoversAllThreeDamageStates(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.11=%minecraft:anvil
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Legacy anvil metas 0-3 undamaged, 4-7 chipped, 8-11 damaged (facing in low bits).
        assertEquals(11, settings.resolveBlockId(new NamespacedId("minecraft", "anvil"), 0));
        assertEquals(11, settings.resolveBlockId(new NamespacedId("minecraft", "anvil"), 7));
        assertEquals(11, settings.resolveBlockId(new NamespacedId("minecraft", "anvil"), 11));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void woodenFencesTagExcludesNetherBrickFence(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.12=%minecraft:wooden_fences
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Oak flattens to the legacy "fence" id; the other species keep their 1.12.2 names.
        assertEquals(12, settings.resolveBlockId(new NamespacedId("minecraft", "fence"), 0));
        assertEquals(12, settings.resolveBlockId(new NamespacedId("minecraft", "spruce_fence"), 0));
        assertEquals(12, settings.resolveBlockId(new NamespacedId("minecraft", "dark_oak_fence"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "nether_brick_fence"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void cropsTagIncludesMelonAndPumpkinStems(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.13=%minecraft:crops
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Vanilla's crops tag carries the stems beside the four planted crops;
        // stem metas are the age range, and the fruit blocks are not members.
        assertEquals(13, settings.resolveBlockId(new NamespacedId("minecraft", "wheat"), 7));
        assertEquals(13, settings.resolveBlockId(new NamespacedId("minecraft", "beetroots"), 3));
        assertEquals(13, settings.resolveBlockId(new NamespacedId("minecraft", "melon_stem"), 0));
        assertEquals(13, settings.resolveBlockId(new NamespacedId("minecraft", "melon_stem"), 7));
        assertEquals(13, settings.resolveBlockId(new NamespacedId("minecraft", "pumpkin_stem"), 7));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "melon_block"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "pumpkin"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "nether_wart"), 3));
    }

    @Test
    void terracottaTagCoversPlainAndColouredButNotGlazed(@TempDir Path tempDir)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.14=%minecraft:terracotta
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Plain terracotta flattens to hardened_clay; coloured members land on
        // stained_hardened_clay metas (white 0, red 14, black 15). Glazed
        // terracotta is not a member of vanilla's terracotta tag.
        assertEquals(14, settings.resolveBlockId(
                new NamespacedId("minecraft", "hardened_clay"), 0));
        assertEquals(14, settings.resolveBlockId(
                new NamespacedId("minecraft", "stained_hardened_clay"), 0));
        assertEquals(14, settings.resolveBlockId(
                new NamespacedId("minecraft", "stained_hardened_clay"), 14));
        assertEquals(14, settings.resolveBlockId(
                new NamespacedId("minecraft", "stained_hardened_clay"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(
                        new NamespacedId("minecraft", "white_glazed_terracotta"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void speciesLogTagsCoverOnlyTheirOwnSpecies(@TempDir Path tempDir)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.15=%minecraft:oak_logs
                block.16=%minecraft:dark_oak_logs
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Oak is log type 0: axis metas 0/4/8 from oak_log and the
        // bark meta 12 from oak_wood (the stripped pair flattens onto
        // the same metas). Spruce (type 1) and jungle (type 3) logs
        // are not oak_logs members.
        assertEquals(15, settings.resolveBlockId(new NamespacedId("minecraft", "log"), 0));
        assertEquals(15, settings.resolveBlockId(new NamespacedId("minecraft", "log"), 8));
        assertEquals(15, settings.resolveBlockId(new NamespacedId("minecraft", "log"), 12));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "log"), 1));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "log"), 3));
        // Dark oak is log2 type 1 (bark meta 13); acacia is log2
        // type 0 and must not widen into the dark_oak tag.
        assertEquals(16, settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 1));
        assertEquals(16, settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 9));
        assertEquals(16, settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 13));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 2));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "planks"), 0));
    }

    @Test
    void woolCarpetsTagUsesTheVanillaTagName(@TempDir Path tempDir)
            throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.17=%minecraft:wool_carpets
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        // Vanilla's carpet tag is wool_carpets (there is no vanilla
        // "carpets" tag). Members flatten onto the legacy carpet
        // block, meta = colour index (white 0, red 14, black 15);
        // the wool blocks themselves are not members.
        assertEquals(17, settings.resolveBlockId(new NamespacedId("minecraft", "carpet"), 0));
        assertEquals(17, settings.resolveBlockId(new NamespacedId("minecraft", "carpet"), 14));
        assertEquals(17, settings.resolveBlockId(new NamespacedId("minecraft", "carpet"), 15));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "wool"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void unknownTagMapsNothingInsteadOfWidening(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.4=%minecraft:no_such_tag %minecraft:sand
                block.6=minecraft:gravel
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(4, settings.resolveBlockId(new NamespacedId("minecraft", "sand"), 1));
        assertEquals(6, settings.resolveBlockId(new NamespacedId("minecraft", "gravel"), 0));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "stone"), 0));
    }

    @Test
    void tagStatePredicatesReachTheLegacyMetaSplit(@TempDir Path tempDir) throws IOException {
        Files.writeString(tempDir.resolve("block.properties"), """
                block.8=%minecraft:logs:axis=z
                """, StandardCharsets.UTF_8);

        BlockRenderingSettings settings = BlockRenderingSettings.fromIdMap(
                load(tempDir), 1.0f, false, true, true);

        assertEquals(8, settings.resolveBlockId(new NamespacedId("minecraft", "log"), 8));
        assertEquals(8, settings.resolveBlockId(new NamespacedId("minecraft", "log2"), 8));
        assertEquals(BlockRenderingSettings.UNMAPPED_ID,
                settings.resolveBlockId(new NamespacedId("minecraft", "log"), 0));
    }
}
