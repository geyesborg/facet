package org.soutalab.facet.impl;

import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

/**
 * Pins the frame-array contract behind the ctm_compact crash (q-facet-v041-0063):
 * {@code TextureUtil.generateMipmapData} reads frame slots {@code [1..mipmapLevels]} unconditionally, so a
 * sprite that supplies only level-0 pixels (a synthetic / composed sprite, e.g. the CTM compact composites)
 * died with {@code ArrayIndexOutOfBoundsException: Index 1 out of bounds for length 1} inside
 * {@code FacetAtlasLoader.generateMipmapsBody}. {@link FacetAtlasLoader#ensureMipmapFrameCapacity} must pad
 * any short frame array with nulls (the vanilla "downsample this level" spelling) for every sprite, and must
 * leave already-conforming frames untouched.
 */
class FacetAtlasLoaderMipmapContractTest {

    private static final int LEVELS = 4;
    private static final int SIZE = 16;
    private static final int COLOR = 0xFF336699;

    private static TextureAtlasSprite spriteWith(List<int[][]> frames) {
        TextureAtlasSprite sprite = new TextureAtlasSprite("facet:test/mipmap_contract") {};
        sprite.setIconWidth(SIZE);
        sprite.setIconHeight(SIZE);
        sprite.setFramesTextureData(new ArrayList<>(frames));
        return sprite;
    }

    private static int[] level0() {
        int[] pixels = new int[SIZE * SIZE];
        java.util.Arrays.fill(pixels, COLOR);
        return pixels;
    }

    @Test
    void level0OnlyFrameIsPaddedAndMipmapsGenerate() {
        int[] pixels = level0();
        TextureAtlasSprite sprite = spriteWith(List.<int[][]>of(new int[][]{pixels}));

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, LEVELS);

        int[][] frame = sprite.getFrameTextureData(0);
        assertEquals(LEVELS + 1, frame.length, "frame array must cover every mipmap slot");
        assertSame(pixels, frame[0], "level 0 pixels are carried over, not copied");
        for (int level = 1; level <= LEVELS; level++) {
            assertNull(frame[level], "missing levels stay null so vanilla downsamples them");
        }

        assertDoesNotThrow(() -> sprite.generateMipmaps(LEVELS),
                "the exact call that crashed on the composed compact sprite must now complete");

        int[][] generated = sprite.getFrameTextureData(0);
        assertEquals(LEVELS + 1, generated.length);
        int[] expectedLengths = {256, 64, 16, 4, 1};
        for (int level = 0; level <= LEVELS; level++) {
            assertEquals(expectedLengths[level], generated[level].length, "level " + level + " size");
            for (int pixel : generated[level]) {
                assertEquals(COLOR, pixel, "a solid colour downsamples to itself at level " + level);
            }
        }
    }

    @Test
    void fullLengthFrameIsUntouched() {
        int[][] frame = new int[LEVELS + 1][];
        frame[0] = level0();
        TextureAtlasSprite sprite = spriteWith(List.<int[][]>of(frame));

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, LEVELS);

        assertSame(frame, sprite.getFrameTextureData(0));
        assertSame(frame[0], sprite.getFrameTextureData(0)[0]);
    }

    @Test
    void longerFrameIsUntouched() {
        int[][] frame = new int[LEVELS + 3][];
        frame[0] = level0();
        TextureAtlasSprite sprite = spriteWith(List.<int[][]>of(frame));

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, LEVELS);

        assertSame(frame, sprite.getFrameTextureData(0));
    }

    @Test
    void nullAndShortFramesAreHandledPerFrame() {
        int[] pixels = level0();
        List<int[][]> frames = new ArrayList<>();
        frames.add(null);
        frames.add(new int[][]{pixels});
        TextureAtlasSprite sprite = spriteWith(frames);

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, LEVELS);

        assertEquals(2, sprite.getFrameCount(), "frame count is preserved");
        assertNull(sprite.getFrameTextureData(0), "null frames stay null (generateMipmaps skips them)");
        int[][] padded = sprite.getFrameTextureData(1);
        assertEquals(LEVELS + 1, padded.length);
        assertSame(pixels, padded[0]);
    }

    @Test
    void everyShortFrameIsPadded() {
        TextureAtlasSprite sprite = spriteWith(List.<int[][]>of(
                new int[][]{level0()}, new int[][]{level0()}, new int[][]{level0()}));

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, LEVELS);

        assertEquals(3, sprite.getFrameCount());
        for (int i = 0; i < 3; i++) {
            assertEquals(LEVELS + 1, sprite.getFrameTextureData(i).length, "frame " + i);
        }
        assertDoesNotThrow(() -> sprite.generateMipmaps(LEVELS));
    }

    @Test
    void zeroMipmapLevelsNeedsNoPadding() {
        int[][] frame = new int[][]{level0()};
        TextureAtlasSprite sprite = spriteWith(List.<int[][]>of(frame));

        FacetAtlasLoader.ensureMipmapFrameCapacity(sprite, 0);

        assertSame(frame, sprite.getFrameTextureData(0));
    }
}
