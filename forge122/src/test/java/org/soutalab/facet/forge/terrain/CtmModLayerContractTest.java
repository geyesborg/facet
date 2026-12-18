package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.util.Set;

import net.minecraft.block.Block;
import net.minecraft.block.material.Material;
import net.minecraft.block.state.IBlockState;
import net.minecraft.init.Bootstrap;
import net.minecraft.util.BlockRenderLayer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * The layer half of the CTM mod's {@code "layer"} key. The CTM mod draws a quad in its
 * texture's layer, or, for a texture without one, in every layer the block renders in (it
 * answers {@code Block.canRenderInLayer} from the model). The static route draws a state in one
 * layer, so a CTM model may take it only when the state renders in exactly one layer. Runs the
 * production {@link CtmAtlas#onlyLayer} against blocks that answer the way the CTM mod's hook does.
 */
class CtmModLayerContractTest {
    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static IBlockState rendersIn(Set<BlockRenderLayer> layers) {
        return new Block(Material.GLASS) {
            @Override
            public boolean canRenderInLayer(IBlockState state, BlockRenderLayer layer) {
                return layers.contains(layer);
            }
        }.getDefaultState();
    }

    @Test
    void aStateInOneLayerNamesIt() {
        assertEquals(BlockRenderLayer.CUTOUT, CtmAtlas.onlyLayer(rendersIn(Set.of(BlockRenderLayer.CUTOUT))));
        assertEquals(BlockRenderLayer.TRANSLUCENT,
                CtmAtlas.onlyLayer(rendersIn(Set.of(BlockRenderLayer.TRANSLUCENT))));
    }

    @Test
    void aStateInSeveralLayersOrNoneStaysWithTheMod() {
        assertNull(CtmAtlas.onlyLayer(rendersIn(Set.of(BlockRenderLayer.SOLID, BlockRenderLayer.TRANSLUCENT))));
        assertNull(CtmAtlas.onlyLayer(rendersIn(Set.of(BlockRenderLayer.CUTOUT, BlockRenderLayer.CUTOUT_MIPPED))));
        assertNull(CtmAtlas.onlyLayer(rendersIn(Set.of())));
    }
}
