package org.soutalab.facet.forge.mcpatcher;

import net.minecraft.block.BlockDoublePlant;
import net.minecraft.block.BlockTallGrass;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Blocks;
import net.minecraft.init.Bootstrap;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.CustomColors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * Contract tests for the Custom Colors channel mapping (issue #2449).
 *
 * <p>{@link McPatcherRuntime#channelFor} must mirror the vanilla 1.12.2
 * {@code BlockColors} registrations that sample the grass/foliage tables:
 * tall grass, reeds (sugar cane) and the grass/fern double-plant
 * variants take the GRASS channel, vines take FOLIAGE like leaves, and
 * the flower double-plant
 * variants (whose vanilla handler returns -1) stay ungoverned. The real
 * registered blocks and states answer here; no world is needed because the
 * mapping is a pure function of the state.</p>
 */
class McPatcherCustomColorsChannelContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    @Test
    void grassTableBlocksTakeTheGrassChannel() {
        assertEquals(CustomColors.Channel.GRASS,
                McPatcherRuntime.channelFor(Blocks.GRASS.getDefaultState()));
        // Vanilla applies the grass table to sugar cane (reeds), so a
        // pack grass colour/colormap governs it too (round 23 F45).
        assertEquals(CustomColors.Channel.GRASS,
                McPatcherRuntime.channelFor(Blocks.REEDS.getDefaultState()));
        for (BlockTallGrass.EnumType type : BlockTallGrass.EnumType.values()) {
            // In-world the tall-grass handler samples the grass table for
            // every type, dead bush included.
            assertEquals(CustomColors.Channel.GRASS, McPatcherRuntime.channelFor(
                    Blocks.TALLGRASS.getDefaultState().withProperty(BlockTallGrass.TYPE, type)),
                    type.getName());
        }
        for (BlockDoublePlant.EnumBlockHalf half : BlockDoublePlant.EnumBlockHalf.values()) {
            for (BlockDoublePlant.EnumPlantType variant : new BlockDoublePlant.EnumPlantType[]{
                    BlockDoublePlant.EnumPlantType.GRASS, BlockDoublePlant.EnumPlantType.FERN}) {
                assertEquals(CustomColors.Channel.GRASS, McPatcherRuntime.channelFor(
                        doublePlant(variant, half)), variant.getName() + "/" + half.getName());
            }
        }
    }

    @Test
    void flowerDoublePlantsStayVanilla() {
        // Vanilla's double-plant handler returns -1 for these variants, so
        // the pack colour must not replace it.
        for (BlockDoublePlant.EnumPlantType variant : new BlockDoublePlant.EnumPlantType[]{
                BlockDoublePlant.EnumPlantType.SUNFLOWER, BlockDoublePlant.EnumPlantType.SYRINGA,
                BlockDoublePlant.EnumPlantType.ROSE, BlockDoublePlant.EnumPlantType.PAEONIA}) {
            for (BlockDoublePlant.EnumBlockHalf half : BlockDoublePlant.EnumBlockHalf.values()) {
                assertNull(McPatcherRuntime.channelFor(doublePlant(variant, half)),
                        variant.getName() + "/" + half.getName());
            }
        }
    }

    @Test
    void foliageTableBlocksTakeTheFoliageChannel() {
        assertEquals(CustomColors.Channel.FOLIAGE,
                McPatcherRuntime.channelFor(Blocks.LEAVES.getDefaultState()));
        assertEquals(CustomColors.Channel.FOLIAGE,
                McPatcherRuntime.channelFor(Blocks.LEAVES2.getDefaultState()));
        assertEquals(CustomColors.Channel.FOLIAGE,
                McPatcherRuntime.channelFor(Blocks.VINE.getDefaultState()));
    }

    @Test
    void waterAndNonTintedBlocksAreUnchanged() {
        assertEquals(CustomColors.Channel.WATER,
                McPatcherRuntime.channelFor(Blocks.WATER.getDefaultState()));
        assertEquals(CustomColors.Channel.WATER,
                McPatcherRuntime.channelFor(Blocks.FLOWING_WATER.getDefaultState()));
        assertNull(McPatcherRuntime.channelFor(Blocks.STONE.getDefaultState()));
        assertNull(McPatcherRuntime.channelFor(Blocks.DEADBUSH.getDefaultState()));
        assertNull(McPatcherRuntime.channelFor(Blocks.YELLOW_FLOWER.getDefaultState()));
        assertNull(McPatcherRuntime.channelFor(Blocks.LAVA.getDefaultState()));
    }

    private static IBlockState doublePlant(BlockDoublePlant.EnumPlantType variant,
                                           BlockDoublePlant.EnumBlockHalf half) {
        return Blocks.DOUBLE_PLANT.getDefaultState()
                .withProperty(BlockDoublePlant.VARIANT, variant)
                .withProperty(BlockDoublePlant.HALF, half);
    }
}
