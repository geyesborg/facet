package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The #429 section 10 contract: the state-dependent face-culling rule table is complete
 * (every subject carries exactly one coverage, and only the executed rows may change
 * pixels), the signed-duplicate detection is exact (corners unordered, normal/sprite/tint
 * signed), and the item-frame back-face predicate is the wall-solidity rule.
 */
class SpecialFaceCullRulesTest {

    @Test
    void tableCoversEverySubjectExactlyOnce() {
        List<SpecialFaceCullRules.Subject> subjects = SpecialFaceCullRules.subjects();
        assertEquals(SpecialFaceCullRules.Subject.values().length, subjects.size(),
                "the checklist enumerates every declared subject once");
        for (SpecialFaceCullRules.Subject subject : subjects) {
            assertNotNull(subject.coverage(), subject + " must name the mechanism that owns it");
            assertTrue(subject.note() != null && !subject.note().isBlank(),
                    subject + " must state why, so the checklist reads as a specification");
        }
        // The rule table is the specification; the executed rows are the only ones whose
        // implementation can change a pixel. Anything new here must come with a test.
        assertEquals(List.of(SpecialFaceCullRules.Subject.ITEM_FRAME,
                        SpecialFaceCullRules.Subject.DUPLICATE_MODEL_QUAD),
                SpecialFaceCullRules.executed(),
                "exactly two rows are executed by this table");
    }

    @Test
    void theModOwnedSubjectsAreNotClaimedAsCoveredByTheTable() {
        // Requests charge the table with the MoreCulling family's special cases; the honest
        // answer for the TESR subjects is that the entity draw path owns them, not the mesher.
        for (SpecialFaceCullRules.Subject subject : List.of(
                SpecialFaceCullRules.Subject.CHEST_FAMILY,
                SpecialFaceCullRules.Subject.SIGN,
                SpecialFaceCullRules.Subject.BANNER,
                SpecialFaceCullRules.Subject.SKULL)) {
            assertEquals(SpecialFaceCullRules.Coverage.LANE2_CONDITION, subject.coverage(),
                    subject + " is a TESR draw, not terrain geometry");
        }
        for (SpecialFaceCullRules.Subject subject : List.of(
                SpecialFaceCullRules.Subject.END_PORTAL_AND_GATEWAY,
                SpecialFaceCullRules.Subject.BEACON_BEAM,
                SpecialFaceCullRules.Subject.PISTON,
                SpecialFaceCullRules.Subject.STRUCTURE_BLOCK_OUTLINE)) {
            assertEquals(SpecialFaceCullRules.Coverage.NOT_CULLABLE, subject.coverage(),
                    subject + " has no static face to drop");
        }
    }

    /** Quad 0's corners: the unit square on y = 1, wound as (0,1,0) (1,1,0) (1,1,1) (0,1,1). */
    private static final float[] FACE = {0, 1, 0, 1, 1, 0, 1, 1, 1, 0, 1, 1};
    /** The same square, swept from corner 2: an unordered multiset match, not a byte match. */
    private static final float[] FACE_ROTATED = {1, 1, 1, 0, 1, 1, 0, 1, 0, 1, 1, 0};
    private static final float[] OTHER_FACE = {0, 0, 0, 1, 0, 0, 1, 0, 1, 0, 0, 1};
    private static final int UP = GeneralQuad.packNormal(0, 1, 0);
    private static final int DOWN = GeneralQuad.packNormal(0, -1, 0);

    private static float[] positions(float[]... quads) {
        float[] out = new float[quads.length * 12];
        for (int q = 0; q < quads.length; q++) {
            System.arraycopy(quads[q], 0, out, q * 12, 12);
        }
        return out;
    }

    /**
     * Pool meta layout: texture, normalPacked, tintIndex, shade|(alpha<<8). A row spec is
     * {@code texture | (up ? 0 : 1) << 8 | tint << 16}, so the three identity fields the mask
     * compares can be varied independently.
     */
    private static int[] meta(int... rows) {
        int[] out = new int[rows.length * 4];
        for (int q = 0; q < rows.length; q++) {
            int row = rows[q];
            int texture = row & 0xFF;
            boolean up = ((row >>> 8) & 0x1) == 0;
            int tint = (row >>> 16) & 0xFF;
            out[q * 4] = texture;
            out[q * 4 + 1] = up ? UP : DOWN;
            out[q * 4 + 2] = tint == 0 ? -1 : tint;
            out[q * 4 + 3] = 255;
        }
        return out;
    }

    private static byte[] duplicates(float[] positions, int[] meta, int quadCount) {
        byte[] out = new byte[quadCount];
        SpecialFaceCullRules.markDuplicateQuads(positions, meta, 0, quadCount, out);
        return out;
    }

    @Test
    void identicalQuadIsMarkedAndTheFirstOccurrenceIsKept() {
        float[] positions = positions(FACE, FACE);
        byte[] duplicates = duplicates(positions, meta(10, 10), 2);
        assertEquals(0, duplicates[0], "the first occurrence stays: it is the quad that draws");
        assertEquals(1, duplicates[1], "the second identical quad is the duplicate");
    }

    @Test
    void rotatedCornerOrderStillMatches() {
        // Providers emit the same plane with different winding starts; the corners are a
        // multiset, so the record is the same geometry and the duplicate must be caught.
        float[] positions = positions(FACE, FACE_ROTATED);
        byte[] duplicates = duplicates(positions, meta(10, 10), 2);
        assertEquals(1, duplicates[1], "a rotated corner order is the same quad");
    }

    @Test
    void opposedNormalIsNotADuplicate() {
        // Same footprint, opposite normal: the pair is a two-sided sheet, not a repeat, and
        // culling either side would open a hole from one viewpoint.
        float[] positions = positions(FACE, FACE);
        byte[] duplicates = duplicates(positions, meta(10, 10 | (1 << 8)), 2);
        assertEquals(0, duplicates[1], "a differently signed quad is not a duplicate");
    }

    @Test
    void differentSpriteOrTintIsNotADuplicate() {
        float[] sameSpriteDifferentTint = positions(FACE, FACE);
        assertEquals(0, duplicates(sameSpriteDifferentTint, meta(10, 10 | (1 << 16)), 2)[1],
                "a tinted quad and an untinted one resolve different colours");
        float[] differentSprite = positions(FACE, FACE);
        assertEquals(0, duplicates(differentSprite, meta(10, 11), 2)[1],
                "different sprites are different geometry as far as the record is concerned");
    }

    @Test
    void differentFootprintIsNotADuplicate() {
        float[] positions = positions(FACE, OTHER_FACE);
        byte[] duplicates = duplicates(positions, meta(10, 10), 2);
        assertEquals(0, duplicates[1], "a different footprint is a different face");
    }

    @Test
    void differentShadeAlphaCullFaceLayerFaceOrUvIsNotADuplicate() {
        float[] pos = positions(FACE, FACE);
        int[] baseMeta = meta(10, 10);
        int[] sameUvs = {1, 2, 3, 4, 1, 2, 3, 4};
        byte[] sameCull = {1, 1};
        byte[] sameLayer = {1, 1};

        // Control: identical across every field is marked duplicate.
        byte[] control = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(pos, baseMeta, sameUvs, sameCull, sameLayer, 0, 2, control);
        assertEquals(1, control[1], "identical full record is a duplicate");

        // Different shade/alpha word (meta[3]): e.g. translucent quad 0 vs opaque quad 1.
        int[] diffShadeAlpha = baseMeta.clone();
        diffShadeAlpha[3] = (128 << 8) | 1;
        diffShadeAlpha[7] = (255 << 8) | 1;
        byte[] outShade = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(pos, diffShadeAlpha, sameUvs, sameCull, sameLayer, 0, 2, outShade);
        assertEquals(0, outShade[1], "different shade/alpha word must not be treated as duplicate");

        // Different cullFace: if quad 0 is culled against a neighbor while quad 1 is unculled (-1),
        // dropping quad 1 would open a hole.
        byte[] diffCull = {1, -1};
        byte[] outCull = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(pos, baseMeta, sameUvs, diffCull, sameLayer, 0, 2, outCull);
        assertEquals(0, outCull[1], "different cullFace must not be treated as duplicate");

        // Different AO layerFace: shades differently.
        byte[] diffLayer = {1, -1};
        byte[] outLayer = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(pos, baseMeta, sameUvs, sameCull, diffLayer, 0, 2, outLayer);
        assertEquals(0, outLayer[1], "different AO layerFace must not be treated as duplicate");

        // Different per-corner UVs on identical positions (e.g. flipped/mirrored UV mapping).
        int[] diffUvs = {1, 2, 3, 4, 4, 3, 2, 1};
        byte[] outUv = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(pos, baseMeta, diffUvs, sameCull, sameLayer, 0, 2, outUv);
        assertEquals(0, outUv[1], "different per-corner UVs must not be treated as duplicate");

        // Rotated corner order WITH matching rotated UVs IS a duplicate.
        float[] rotatedPos = positions(FACE, FACE_ROTATED);
        int[] rotatedUvs = {1, 2, 3, 4, 3, 4, 1, 2};
        byte[] outRotatedMatch = new byte[2];
        SpecialFaceCullRules.markDuplicateQuads(rotatedPos, baseMeta, rotatedUvs, sameCull, sameLayer, 0, 2, outRotatedMatch);
        assertEquals(1, outRotatedMatch[1], "rotated corners carrying the matching rotated UVs are a duplicate");
    }

    @Test
    void pathologicalQuadCountsSkipThePairwisePass() {
        // Past the bound the pass is skipped for that state: the rule is an optimisation and
        // must never make the table build quadratic in a large pack.
        int count = SpecialFaceCullRules.MAX_PAIRWISE_QUADS + 1;
        float[] positions = new float[count * 12];
        int[] meta = new int[count * 4];
        for (int q = 0; q < count; q++) {
            System.arraycopy(FACE, 0, positions, q * 12, 12);
            meta[q * 4] = 10;
            meta[q * 4 + 1] = UP;
            meta[q * 4 + 2] = -1;
        }
        byte[] duplicates = new byte[count];
        SpecialFaceCullRules.markDuplicateQuads(positions, meta, 0, count, duplicates);
        for (byte value : duplicates) {
            assertEquals(0, value, "above the bound nothing is marked");
        }
    }

    @Test
    void translucencyKeepsDuplicates() {
        assertTrue(SpecialFaceCullRules.duplicateDroppable(false, 255),
                "opaque records are droppable");
        assertFalse(SpecialFaceCullRules.duplicateDroppable(true, 255),
                "blending the same quad twice is not the same as once");
        assertFalse(SpecialFaceCullRules.duplicateDroppable(false, 128),
                "a translucent vertex colour is not an opaque record");
    }

    @Test
    void itemFrameBackFaceIsDroppedOnlyAgainstASolidWall() {
        int wall = 2; // e.g. EnumFacing.NORTH
        assertTrue(SpecialFaceCullRules.cullItemFrameQuad(wall, wall, true),
                "the back quad against a solid wall is invisible");
        assertFalse(SpecialFaceCullRules.cullItemFrameQuad(wall, wall, false),
                "an unsupported frame keeps its back quad");
        assertFalse(SpecialFaceCullRules.cullItemFrameQuad(3, wall, true),
                "the front quad is never the back face");
        assertFalse(SpecialFaceCullRules.cullItemFrameQuad(-1, wall, true),
                "the unculled list carries no facing and is left alone");
    }
}
