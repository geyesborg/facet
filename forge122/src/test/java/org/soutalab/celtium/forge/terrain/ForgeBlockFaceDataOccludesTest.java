package org.soutalab.celtium.forge.terrain;

import net.minecraft.block.state.BlockFaceShape;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the occlusion seed of {@link ForgeBlockFaceData}: vanilla's neighbour
 * test ({@code Block.doesSideBlockRendering}) is the opaque-cube test alone, so the
 * table's occludes bit must be exactly the opaque-cube seed and must not depend on the
 * face shape. The pairs pinned by name below are the ones real blocks present: leaves,
 * glass and ice are not opaque cubes and none of them overrides
 * {@code getBlockFaceShape}, so SOLID is the shape the seat reads for them; water's
 * shape is UNDEFINED. The mesher's own tests stub this table with the vanilla-correct
 * values, which is why the production table's old face-shape fallback (non-opaque plus
 * SOLID occludes) was invisible to them - this pin calls the production decision
 * function itself, and the built table's real rows are pinned by the
 * CELTIUM_OCCLUDES_CENSUS print at table build.
 */
class ForgeBlockFaceDataOccludesTest {

    @Test
    void leavesGlassIceInputPairDoesNotOcclude() {
        assertFalse(ForgeBlockFaceData.occludesFrom(false, BlockFaceShape.SOLID));
    }

    @Test
    void waterInputPairDoesNotOcclude() {
        assertFalse(ForgeBlockFaceData.occludesFrom(false, BlockFaceShape.UNDEFINED));
    }

    @Test
    void opaqueCubeOccludesWhateverTheFaceShape() {
        for (BlockFaceShape shape : BlockFaceShape.values()) {
            assertTrue(ForgeBlockFaceData.occludesFrom(true, shape), shape.name());
        }
    }

    @Test
    void nonOpaqueNeverOccludesWhateverTheFaceShape() {
        for (BlockFaceShape shape : BlockFaceShape.values()) {
            assertFalse(ForgeBlockFaceData.occludesFrom(false, shape), shape.name());
        }
    }
}
