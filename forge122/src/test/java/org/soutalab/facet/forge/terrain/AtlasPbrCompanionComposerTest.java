package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.terrain.AtlasPbrCompanionComposer.ComposedCompanion;
import org.soutalab.facet.forge.terrain.AtlasPbrCompanionComposer.SpriteRect;
import org.soutalab.facet.shader.texture.AtlasPbrCompanionSource;
import org.soutalab.facet.shader.texture.PBRType;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import java.util.zip.CRC32;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    /** Stone's normals (R = x*16, G = y*16, B = 255, A = 255); every other ask is absent. */
    private static AtlasPbrCompanionComposer.CompanionSource stoneNormalsSource() {
        return (iconName, type, w, h) -> {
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
    }

    // ------------------------------------------------------------ memory budget

    private static final long MIB = 1024L * 1024;
    private static final long GIB = 1024L * MIB;

    @Test
    void budgetIsASixteenthOfTheHeapCappedAt512MiB() {
        assertEquals(512 * MIB, AtlasPbrCompanionComposer.compositionBudgetBytes(8 * GIB));
        assertEquals(256 * MIB, AtlasPbrCompanionComposer.compositionBudgetBytes(4 * GIB));
        assertEquals(128 * MIB, AtlasPbrCompanionComposer.compositionBudgetBytes(2 * GIB));
        assertEquals(512 * MIB, AtlasPbrCompanionComposer.compositionBudgetBytes(32 * GIB),
                "the cap holds however large the heap is");
        assertEquals(0, AtlasPbrCompanionComposer.compositionBudgetBytes(0));
    }

    @Test
    void peakEstimatePricesTheMeasuredFailureFarOverBudget() {
        // The measured multipack failure (DIAG-MULTIPACK-LOADHANG-2026-12-02): a
        // 16384x16384 atlas at 4 mip levels on an 8 GiB heap put about 4 GiB of
        // composer-attributable humongous allocation on the load-phase heap.
        long estimate = AtlasPbrCompanionComposer.estimatePeakBytes(16384, 16384, 4);
        assertEquals(5_007_998_976L, estimate, "the model's exact price at the measured size");
        assertTrue(estimate > 4 * GIB,
                "the model stays on the conservative side of the measured allocation");
        assertTrue(!AtlasPbrCompanionComposer.withinBudget(16384, 16384, 4, 8 * GIB),
                "the failing stitch is refused at its own heap size");
    }

    @Test
    void peakEstimateBoundarySizes() {
        // 4096x4096 at 4 mip levels prices at 312,999,936 bytes: inside an 8 GiB
        // heap's budget, outside a 4 GiB heap's.
        assertEquals(312_999_936L, AtlasPbrCompanionComposer.estimatePeakBytes(4096, 4096, 4));
        assertTrue(AtlasPbrCompanionComposer.withinBudget(4096, 4096, 4, 8 * GIB));
        assertTrue(!AtlasPbrCompanionComposer.withinBudget(4096, 4096, 4, 4 * GIB));
        // 8192x8192 prices over the 512 MiB cap, so no heap size admits it.
        assertTrue(!AtlasPbrCompanionComposer.withinBudget(8192, 8192, 4, 32 * GIB));
        // An ordinary 2048x2048 atlas composes even on a 2 GiB heap.
        assertTrue(AtlasPbrCompanionComposer.withinBudget(2048, 2048, 4, 2 * GIB));
    }

    @Test
    void anEstimateExactlyAtTheBudgetIsWithin() {
        // 1024x1024 with no mip levels prices at exactly 16 MiB - the budget of a
        // 256 MiB heap. The boundary itself composes; one MiB of heap less refuses.
        assertEquals(16 * MIB, AtlasPbrCompanionComposer.estimatePeakBytes(1024, 1024, 0));
        assertTrue(AtlasPbrCompanionComposer.withinBudget(1024, 1024, 0, 256 * MIB));
        assertTrue(!AtlasPbrCompanionComposer.withinBudget(1024, 1024, 0, 255 * MIB));
    }

    @Test
    void anOverBudgetStitchPublishesTheEmptyOfferAndNeverAsksTheSource() {
        AtlasPbrCompanionSource.clear();
        // A previous stitch's real supply, which the refused stitch must retire.
        AtlasPbrCompanionComposer.composeAndOfferRects(7, List.of(STONE), stoneNormalsSource(),
                ATLAS_W, ATLAS_H, 2, 8 * GIB);
        assertTrue(AtlasPbrCompanionSource.current().hasNormals());
        long generation = AtlasPbrCompanionSource.current().generation();

        AtlasPbrCompanionComposer.CompanionSource forbidden = (iconName, type, w, h) -> {
            throw new AssertionError("an over-budget stitch must not read a single companion");
        };
        AtlasPbrCompanionComposer.composeAndOfferRects(9, List.of(STONE), forbidden,
                16384, 16384, 4, 8 * GIB);

        AtlasPbrCompanionSource.Companions offer = AtlasPbrCompanionSource.current();
        assertEquals(9, offer.atlasTextureId());
        assertEquals(16384, offer.width());
        assertEquals(16384, offer.height());
        assertTrue(!offer.hasNormals() && !offer.hasSpecular(),
                "the empty offer: both names fall back to the executor's constant defaults");
        assertEquals(0, offer.normalsSprites());
        assertEquals(0, offer.specularSprites());
        assertTrue(offer.generation() > generation,
                "the empty offer replaces the previous stitch's supply");
    }

    @Test
    void anInBudgetStitchComposesAndOffersRealData() {
        AtlasPbrCompanionSource.clear();
        AtlasPbrCompanionComposer.composeAndOfferRects(7, List.of(STONE, DIRT),
                stoneNormalsSource(), ATLAS_W, ATLAS_H, 2, 8 * GIB);
        AtlasPbrCompanionSource.Companions offer = AtlasPbrCompanionSource.current();
        assertEquals(7, offer.atlasTextureId());
        assertTrue(offer.hasNormals());
        assertEquals(1, offer.normalsSprites());
        assertTrue(!offer.hasSpecular(), "no sprite carried a specular companion");
        assertEquals(ATLAS_W * ATLAS_H * 4, offer.normalsLevels()[0].length);
    }

    // ------------------------------------------------------- companion decode cap

    /** A solid-colour PNG of the given size, as a pack would ship it. */
    private static byte[] png(int width, int height, int argb) throws IOException {
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                image.setRGB(x, y, argb);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        return out.toByteArray();
    }

    /** A PNG header (IHDR + IEND, no pixel data) claiming the given dimensions. */
    private static byte[] pngHeaderOnly(int width, int height) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(new byte[]{(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A});
        ByteArrayOutputStream ihdr = new ByteArrayOutputStream();
        ihdr.write("IHDR".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        for (int value : new int[]{width, height}) {
            ihdr.write(value >>> 24);
            ihdr.write(value >>> 16);
            ihdr.write(value >>> 8);
            ihdr.write(value);
        }
        ihdr.write(new byte[]{8, 6, 0, 0, 0});
        byte[] ihdrBytes = ihdr.toByteArray();
        CRC32 crc = new CRC32();
        crc.update(ihdrBytes);
        out.write(new byte[]{0, 0, 0, 13});
        out.write(ihdrBytes);
        int crcValue = (int) crc.getValue();
        out.write(crcValue >>> 24);
        out.write(crcValue >>> 16);
        out.write(crcValue >>> 8);
        out.write(crcValue);
        out.write(new byte[]{0, 0, 0, 0, 'I', 'E', 'N', 'D',
                (byte) 0xAE, 0x42, 0x60, (byte) 0x82});
        return out.toByteArray();
    }

    @Test
    void companionSourceCapBoundary() {
        assertTrue(AtlasPbrCompanionComposer.companionSourceWithinCap(4096, 4096),
                "the cap itself decodes");
        assertTrue(AtlasPbrCompanionComposer.companionSourceWithinCap(512, 32768),
                "an animated strip of the same area decodes");
        assertTrue(!AtlasPbrCompanionComposer.companionSourceWithinCap(4097, 4096));
        assertTrue(!AtlasPbrCompanionComposer.companionSourceWithinCap(16384, 16384),
                "the oversized companion for a small slot is refused");
        assertTrue(!AtlasPbrCompanionComposer.companionSourceWithinCap(0, 16));
        assertTrue(!AtlasPbrCompanionComposer.companionSourceWithinCap(16, -1));
    }

    @Test
    void oversizedCompanionDecodesToTheSlotAndOverCapHeaderIsRefused() throws IOException {
        // 2048x2048 authored for a 16x16 slot: decoded subsampled, scaled to the slot.
        int[] pixels = AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(png(2048, 2048, 0xFF204060)), 16, 16, PBRType.NORMAL);
        assertEquals(16 * 16, pixels.length);
        assertEquals(abgr(0x20, 0x40, 0x60, 0xFF), pixels[0]);
        assertEquals(abgr(0x20, 0x40, 0x60, 0xFF), pixels[255]);
        // A header claiming 16384x16384 is refused before any pixel decode.
        assertNull(AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(pngHeaderOnly(16384, 16384)), 16, 16, PBRType.SPECULAR));
        // Unreadable and absent streams stay the ordinary null.
        assertNull(AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(new byte[]{1, 2, 3}), 16, 16, PBRType.NORMAL));
        assertNull(AtlasPbrCompanionComposer.decodeCompanionPixels(null, 16, 16, PBRType.NORMAL));
    }

    @Test
    void animatedCompanionContributesItsFirstFrameOnly() throws IOException {
        // 32 wide, two 32-tall frames for a 16x16 slot: red over blue.
        BufferedImage image = new BufferedImage(32, 64, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < 64; y++) {
            for (int x = 0; x < 32; x++) {
                image.setRGB(x, y, y < 32 ? 0xFFFF0000 : 0xFF0000FF);
            }
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        int[] pixels = AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(out.toByteArray()), 16, 16, PBRType.NORMAL);
        assertEquals(16 * 16, pixels.length);
        for (int pixel : pixels) {
            assertEquals(abgr(255, 0, 0, 255), pixel, "first frame only, no blue frame");
        }
    }

    @Test
    void equalSizeCompanionDecodesUnchanged() throws IOException {
        int[] pixels = AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(png(16, 16, 0xFF102030)), 16, 16, PBRType.SPECULAR);
        assertEquals(16 * 16, pixels.length);
        assertEquals(abgr(0x10, 0x20, 0x30, 0xFF), pixels[0]);
        assertEquals(abgr(0x10, 0x20, 0x30, 0xFF), pixels[255]);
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

    @Test
    void specularScaleNeverInventsDiscreteChannelValues() {
        // LabPBR specular channels are discrete (metal id, thresholded flags):
        // canInterpolateValues(SPECULAR) is false, so scaling to the slot must
        // take authored texels whole, never an average between two ids.
        int[] src = {abgr(0, 0, 0, 255), abgr(40, 230, 0, 255),
                abgr(80, 0, 65, 255), abgr(120, 255, 255, 255)};
        int[] down = AtlasPbrCompanionComposer.scaleCompanion(
                src, 2, 2, 1, 1, PBRType.SPECULAR);
        assertEquals(src[3], down[0],
                "the destination centre falls in the bottom-right texel, taken whole");
        int[] up = AtlasPbrCompanionComposer.scaleCompanion(
                src, 2, 2, 4, 4, PBRType.SPECULAR);
        for (int pixel : up) {
            assertTrue(pixel == src[0] || pixel == src[1]
                            || pixel == src[2] || pixel == src[3],
                    "every upscaled texel is an authored texel");
        }
        assertEquals(src[0], up[0]);
        assertEquals(src[3], up[15]);
        // Normals stay interpolable: the same field averages as before.
        int[] normalDown = AtlasPbrCompanionComposer.scaleCompanion(
                src, 2, 2, 1, 1, PBRType.NORMAL);
        assertEquals(abgr(60, 121, 80, 255), normalDown[0],
                "normal downscale keeps the bilinear mean");
    }

    @Test
    void offSlotSpecularCompanionDecodesWithoutAveraging() throws IOException {
        // 2x2 specular authored for a 1x1 slot through the production decode:
        // the result is an authored texel, not the mean of the four.
        BufferedImage image = new BufferedImage(2, 2, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, 0xFF000000);
        image.setRGB(1, 0, 0xFF28E600);
        image.setRGB(0, 1, 0xFF500041);
        image.setRGB(1, 1, 0xFF78FFFF);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(image, "png", out);
        int[] pixels = AtlasPbrCompanionComposer.decodeCompanionPixels(
                new ByteArrayInputStream(out.toByteArray()), 1, 1, PBRType.SPECULAR);
        assertEquals(1, pixels.length);
        assertEquals(abgr(120, 255, 255, 255), pixels[0],
                "nearest authored texel, no invented discrete values");
    }
}
