package org.soutalab.celtium.forge.terrain;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The contract for the occlusion seed of {@link ForgeBlockFaceData}: the table's occludes
 * bit is the answer of Forge's own rendering occlusion predicate
 * ({@code IBlockState.doesSideBlockRendering}), with the opaque-cube seed kept only as
 * the fallback for a state whose predicate throws against the stub access. The pairs
 * pinned by name below are the ones real blocks present, read from the decompiled
 * 1.12.2 sources: the predicate's default is the opaque-cube test alone
 * ({@code Block.doesSideBlockRendering}), so leaves, glass, ice and water answer false;
 * stairs and slabs override it ({@code BlockStairs.doesSideBlockRendering},
 * {@code BlockSlab.doesSideBlockRendering}) and answer true on their flat faces though
 * the block is no opaque cube - the answers the seed alone cannot express, and the
 * reason the table follows the predicate instead of the seed. The mesher's own tests
 * stub this table, which is why the production table's old face-shape fallback
 * (non-opaque plus SOLID occludes) was invisible to them - this pin calls the
 * production decision function itself, and the built table's real rows are pinned by
 * the CELTIUM_OCCLUDES_CENSUS print at table build.
 */
class ForgeBlockFaceDataOccludesTest {

    @Test
    void leavesGlassIceDoNotOcclude() {
        assertFalse(ForgeBlockFaceData.occludesFrom(false, Boolean.FALSE));
    }

    @Test
    void waterDoesNotOcclude() {
        assertFalse(ForgeBlockFaceData.occludesFrom(false, Boolean.FALSE));
    }

    @Test
    void opaqueCubeOccludes() {
        assertTrue(ForgeBlockFaceData.occludesFrom(true, Boolean.TRUE));
    }

    @Test
    void flatFaceOfSlabOrStairsOccludesThoughNotAnOpaqueCube() {
        assertTrue(ForgeBlockFaceData.occludesFrom(false, Boolean.TRUE));
    }

    @Test
    void predicateAnswerOverridesTheSeed() {
        assertFalse(ForgeBlockFaceData.occludesFrom(true, Boolean.FALSE));
    }

    @Test
    void thrownPredicateFallsBackToOpaqueSeed() {
        assertTrue(ForgeBlockFaceData.occludesFrom(true, null));
    }

    @Test
    void thrownPredicateFallsBackToNonOpaqueSeed() {
        assertFalse(ForgeBlockFaceData.occludesFrom(false, null));
    }
}
