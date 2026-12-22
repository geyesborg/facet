package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.lang.reflect.Method;
import java.util.Map;

import it.unimi.dsi.fastutil.objects.Object2IntMap;
import it.unimi.dsi.fastutil.objects.Object2IntOpenHashMap;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.shader.block_rendering.BlockRenderingSettings;
import org.soutalab.facet.shader.shaderpack.materialmap.NamespacedId;

/**
 * A block with no registry name under an active pack used to fall back to
 * the raw registry id, which is not in the packed {@code mc_Entity} form
 * ({@code ((id + 1) << 1) | fluid}), so the shader decoded it as an
 * arbitrary material instead of the unmapped -1 every other unmapped
 * block reads. The production seat is exercised reflectively, as it is
 * private.
 */
class ForgeBlockFaceDataNoRegistryNameContractTest {

    private static BlockRenderingSettings emptyPackSettings() {
        Object2IntMap<NamespacedId> empty = new Object2IntOpenHashMap<>();
        empty.defaultReturnValue(BlockRenderingSettings.UNMAPPED_ID);
        return new BlockRenderingSettings(
                Map.of(), empty, Map.of(), empty, empty, 1.0f, false, true, true);
    }

    private static short packMcEntity(Block block, boolean liquid,
            BlockRenderingSettings settings) throws ReflectiveOperationException {
        Method seat = ForgeBlockFaceData.class.getDeclaredMethod("packMcEntity",
                Block.class, IBlockState.class, boolean.class, BlockRenderingSettings.class);
        seat.setAccessible(true);
        return (short) seat.invoke(null, block, block.getDefaultState(), liquid, settings);
    }

    @Test
    void namelessBlockUnderAPackPacksToUnmapped() throws ReflectiveOperationException {
        Block nameless = new Block(Material.ROCK) {
        };
        BlockRenderingSettings settings = emptyPackSettings();

        assertEquals((short) 0, packMcEntity(nameless, false, settings),
                "packed UNMAPPED_ID with no fluid bit");
        assertEquals((short) 1, packMcEntity(nameless, true, settings),
                "packed UNMAPPED_ID keeps only the fluid bit");
    }

    @Test
    void namedUnmappedBlockStillPacksToUnmapped() throws ReflectiveOperationException {
        Block named = new Block(Material.ROCK) {
        };
        named.setRegistryName("mymod", "unmapped_stone");
        BlockRenderingSettings settings = emptyPackSettings();

        assertEquals((short) 0, packMcEntity(named, false, settings));
        assertEquals((short) 1, packMcEntity(named, true, settings));
    }
}
