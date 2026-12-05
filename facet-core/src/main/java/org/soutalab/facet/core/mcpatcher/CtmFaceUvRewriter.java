package org.soutalab.facet.core.mcpatcher;

import org.soutalab.facet.core.geometry.GeneralQuad;

/**
 * The face-UV rewrite seat (MP-2 consumer).
 *
 * <p>Facet's baked faces carry sprite-local UVs: {@code ForgeBlockFaceData}
 * packs {@code (atlasU - spriteMinU) / spriteWidth} into
 * {@link GeneralQuad} words, alongside the sprite's texture index. Two
 * consumer shapes follow from that, and this class owns both:</p>
 *
 * <ul>
 *   <li><b>Sprite-local consumer</b> (the baked-quad path): replacing a
 *       face's texture with a CTM tile is a texture-index swap plus a
 *       verbatim carry of the packed words — the face's local point
 *       (including a sub-rectangle of the original sprite, e.g. a slab
 *       side) samples the same local point of the tile sprite. See
 *       {@link #carryLocal(int[])}.</li>
 *   <li><b>Sheet-space consumer</b> (a path that bakes faces against a
 *       shared sheet texture, where words hold sheet-space UVs and each
 *       sprite is a sub-rect of the sheet): the face's sub-rectangle
 *       inside the source sprite's rect is mapped proportionally into
 *       the tile's rect. See {@link #remapBetweenSubRects(int[], SpriteRect, SpriteRect)}.</li>
 * </ul>
 */
public final class CtmFaceUvRewriter {

    private CtmFaceUvRewriter() {
    }

    /**
     * Sprite-local carry: the packed words are returned unchanged (a
     * copy), because both the original sprite and the replacement tile
     * are addressed in their own local 0..1 frame. The caller swaps the
     * quad's texture index to the tile sprite's index.
     */
    public static int[] carryLocal(int[] uvPacked) {
        if (uvPacked.length != 4) {
            throw new IllegalArgumentException("a face has 4 corners, got " + uvPacked.length);
        }
        return uvPacked.clone();
    }

    /** The canonical full-sprite words, for faces baked without UVs of their own. */
    public static int[] fullSprite() {
        return GeneralQuad.FULL_SPRITE_UV_PACKED.clone();
    }

    /**
     * Sheet-space remap: each corner's sheet-space UV is converted to
     * the source rect's local frame and back out into the target rect,
     * so a face occupying a sub-rectangle of the source sprite occupies
     * the proportional sub-rectangle of the tile.
     *
     * @param uvPacked 4 corner words holding sheet-space UVs inside {@code source}
     * @param source   the source sprite's rect in the sheet
     * @param target   the replacement tile's rect in the same sheet
     */
    public static int[] remapBetweenSubRects(int[] uvPacked, SpriteRect source, SpriteRect target) {
        if (uvPacked.length != 4) {
            throw new IllegalArgumentException("a face has 4 corners, got " + uvPacked.length);
        }
        int[] out = new int[4];
        for (int i = 0; i < 4; i++) {
            float sheetU = GeneralQuad.unpackUvU(uvPacked[i]);
            float sheetV = GeneralQuad.unpackUvV(uvPacked[i]);
            out[i] = GeneralQuad.packUv(
                    target.mapU(source.localU(sheetU)),
                    target.mapV(source.localV(sheetV)));
        }
        return out;
    }
}
