package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.terrain.AtlasPbrCompanionComposer.ComposedCompanion;
import org.soutalab.facet.forge.terrain.AtlasPbrCompanionComposer.SpriteRect;
import org.soutalab.facet.shader.texture.PBRType;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The PBR companion composition (pack census item 10): a sprite carrying {@code _n} /
 * {@code _s} resources lands its real data in the atlas companions at its own rectangle,
 * a sprite without them samples exactly the executor's old constant defaults, and the
 * mip levels follow the LabPBR generators per sprite - never a whole-canvas average.
 */
class AtlasPbrCompanionComposerTest {

    private static final int ATLAS_W = 32;
    private static final int ATLAS_H = 16;

    private static final SpriteRect STONE = new SpriteRect("blocks/stone", 0, 0, 16, 16);
    private static final SpriteRect DIRT = new SpriteRect("blocks/dirt", 16, 0, 16, 16);

    /** ABGR packing (the PixelImage layout): A in the top byte, then B, G, R. */
    private static int abgr(int r, int g, int b, int a) {
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    /** The RGBA texel at (x, y) of one composed level, as four unsigned channel values. */
    private static int[] texel(ComposedCompanion composed, int level, int levelWidth, int x, int y) {
        byte[] data = composed.levels()[level];
        int offset = (y * levelWidth + x) * 4;
        return new int[]{data[offset] & 0xFF, data[offset + 1] & 0xFF,
                data[offset + 2] & 0xFF, data[offset + 3] & 0xFF};
    }

    private static void assertTexel(ComposedCompanion composed, int level, int levelWidth,
                                    int x, int y, int r, int g, int b, int a) {
        int[] actual = texel(composed, level, levelWidth, x, y);
        assertEquals(r, actual[0], "R at level " + level + " (" + x + "," + y + ")");
        assertEquals(g, actual[1], "G at level " + level + " (" + x + "," + y + ")");
        assertEquals(b, actual[2], "B at level " + level + " (" + x + "," + y + ")");
        assertEquals(a, actual[3], "A at level " + level + " (" + x + "," + y + ")");
    }

    @Test
    void spriteWithNormalsLandsRealDataCompanionlessSpriteKeepsTheConstant() {
        // Stone's normals: R = x*16, G = y*16, B = 255, A = 255. Dirt has none.
        AtlasPbrCompanionComposer.CompanionSource source = (iconName, type, w, h) -> {
            if (!iconName.equals("blocks/stone") || type != PBRType.NORMAL) {
                return null;
            }
            int[] pixels = new int[w * h];
            for (int y = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    pixels[y * w + x] = abgr(x * 16, y * 16, 255, 255);
                }
            }
            return pixels;
        };
        ComposedCompanion composed = AtlasPbrCompanionComposer.compose(
                ATLAS_W, ATLAS_H, 2, List.of(STONE, DIRT), PBRType.NORMAL, source);

        assertEquals(1, composed.spritesWithData());
        assertEquals(3, composed.levels().length, "levels 0..mipLevels");
        assertEquals(ATLAS_W * ATLAS_H * 4, composed.levels()[0].length);
        // Stone's rectangle carries its real data at level 0.
        assertTexel(composed, 0, ATLAS_W, 3, 5, 48, 80, 255, 255);
        assertTexel(composed, 0, ATLAS_W, 0, 0, 0, 0, 255, 255);
        // Dirt's rectangle is exactly the executor's flat-normal constant, per texel -
        // the fallback is per-sprite now, and for this sprite it is unchanged.
        assertTexel(composed, 0, ATLAS_W, 16, 0, 128, 128, 255, 255);
        assertTexel(composed, 0, ATLAS_W, 31, 15, 128, 128, 255, 255);
        // Level 1 is the per-sprite average of stone's own 2x2 blocks (R 32,48,32,48 ->
        // 40; G 64,64,80,80 -> 72), and dirt's half is still the constant - no bleed
        // across the sprite border.
        assertTexel(composed, 1, ATLAS_W / 2, 1, 2, 40, 72, 255, 255);
        assertTexel(composed, 1, ATLAS_W / 2, 15, 7, 128, 128, 255, 255);
    }

    @Test
    void noCompanionsAnywhereComposesNoData() {
        ComposedCompanion composed = AtlasPbrCompanionComposer.compose(
                ATLAS_W, ATLAS_H, 2, List.of(STONE, DIRT), PBRType.SPECULAR,
                (iconName, type, w, h) -> null);
        assertEquals(0, composed.spritesWithData(),
                "the offer carries null levels for this kind and the constant answers it");
        // The canvas underneath is the zero-specular constant everywhere.
        assertTexel(composed, 0, ATLAS_W, 0, 0, 0, 0, 0, 0);
        assertTexel(composed, 0, ATLAS_W, 31, 15, 0, 0, 0, 0);
    }

    @Test
    void specularMipsUseTheLabPbrDiscreteChannels() {
        // Stone's specular: R = 10, B = 20, A = 255 everywhere; the top-left 2x2 block's
        // G straddles the LabPBR metalness threshold: 250, 250, 100, 100.
        AtlasPbrCompanionComposer.CompanionSource source = (iconName, type, w, h) -> {
            if (!iconName.equals("blocks/stone") || type != PBRType.SPECULAR) {
                return null;
            }
            int[] pixels = new int[w * h];
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = abgr(10, 40, 20, 255);
            }
            pixels[0] = abgr(10, 250, 20, 255);
            pixels[1] = abgr(10, 250, 20, 255);
            pixels[w] = abgr(10, 100, 20, 255);
            pixels[w + 1] = abgr(10, 100, 20, 255);
            return pixels;
        };
        ComposedCompanion composed = AtlasPbrCompanionComposer.compose(
                ATLAS_W, ATLAS_H, 2, List.of(STONE, DIRT), PBRType.SPECULAR, source);
        assertEquals(1, composed.spritesWithData());
        // The discrete G channel averages only the majority type's values: 250, not the
        // arithmetic mean 175 a plain average would give. R stays linear (10), B and A
        // keep their constants.
        assertTexel(composed, 1, ATLAS_W / 2, 0, 0, 10, 250, 20, 255);
        // Dirt's specular region is the zero constant at every level.
        assertTexel(composed, 1, ATLAS_W / 2, 15, 7, 0, 0, 0, 0);
    }

    @Test
    void bilinearScaleIsIdentityAtEqualSizeAndAveragesADownscale() {
        int[] src = {abgr(0, 0, 0, 255), abgr(40, 0, 0, 255),
                abgr(80, 0, 0, 255), abgr(120, 0, 0, 255)};
        int[] same = AtlasPbrCompanionComposer.scaleBilinear(src, 2, 2, 2, 2);
        assertEquals(src[3], same[3], "equal size is the identity");
        int[] down = AtlasPbrCompanionComposer.scaleBilinear(src, 2, 2, 1, 1);
        assertEquals(abgr(60, 0, 0, 255), down[0],
                "a 2:1 downscale samples the block centre - the mean of the four texels");
    }
}
