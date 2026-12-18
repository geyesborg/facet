package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.junit.jupiter.api.Test;

/**
 * Animated CTM textures: Facet composes each tile per source frame and registers it as an
 * animated sprite on the source's timeline, so vanilla's animation pass (and the atlas mirror
 * behind it) animates the tile in place. The mesher, merge key and vertex format never see
 * animation; the visible-only gate's ledger keys on the sampled texture index and
 * {@code hasAnimationMetadata}, which a composed tile now carries like any animated sprite.
 * Anything that cannot be composed faithfully - a strip that does not fit vanilla's shape,
 * sources on different timelines, frame data past the budget - stays with the CTM mod.
 */
class CtmAnimatedTextureContractTest {

    private static BufferedImage strip(int size, int... frameColours) {
        var image = new BufferedImage(size, size * frameColours.length, BufferedImage.TYPE_INT_ARGB);
        for (int frame = 0; frame < frameColours.length; frame++) {
            for (int y = 0; y < size; y++) {
                for (int x = 0; x < size; x++) {
                    image.setRGB(x, frame * size + y, frameColours[frame]);
                }
            }
        }
        return image;
    }

    private static AnimationMetadataSection section(int frameTime, boolean interpolate,
                                                    AnimationFrame... frames) {
        return new AnimationMetadataSection(List.of(frames), 16, 16, frameTime, interpolate);
    }

    @Test
    void aStripSlicesIntoSquareFramesWithItsSequenceMadeExplicit() {
        var source = CtmAtlas.parseSourceImage(strip(4, 0xFF000001, 0xFF000002, 0xFF000003),
                section(3, true));
        assertEquals(4, source.width());
        assertEquals(4, source.height(), "the frame height is the picture width, as vanilla slices it");
        assertEquals(3, source.frames().size());
        assertEquals(0xFF000002, source.frameFor(1).getRGB(0, 0));
        // No frame list in the section: the whole strip in order at the section's frame time.
        assertEquals(3, source.animation().getFrameCount());
        assertEquals(2, source.animation().getFrameIndex(2));
        assertEquals(3, source.animation().getFrameTimeSingle(0));
        assertTrue(source.animation().isInterpolate());
    }

    @Test
    void aStripThatDoesNotFitVanillasShapeIsRefused() {
        assertNull(CtmAtlas.parseSourceImage(new BufferedImage(4, 6, BufferedImage.TYPE_INT_ARGB),
                section(1, false)), "height not a whole number of square frames");
        assertNull(CtmAtlas.parseSourceImage(strip(4, 0xFF000001, 0xFF000002),
                section(1, false, new AnimationFrame(2))), "a frame past the end of the strip");
        assertNull(CtmAtlas.parseSourceImage(null, section(1, false)));
        var still = CtmAtlas.parseSourceImage(new BufferedImage(32, 16, BufferedImage.TYPE_INT_ARGB), null);
        assertEquals(1, still.frames().size());
        assertNull(still.animation());
        assertEquals(32, still.width(), "a still picture keeps its own shape");
    }

    @Test
    void sourcesShareOneTimelineOrStayWithTheMod() {
        var animated = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var still = CtmAtlas.parseSourceImage(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), null);
        var same = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(2, false, new AnimationFrame(0, 2), new AnimationFrame(1, 5)));

        var one = CtmAtlas.commonTimeline(List.of(still, animated));
        assertFalse(one.conflict(), "a still source shows one frame throughout the other's timeline");
        assertEquals(2, one.animation().getFrameTime());
        assertFalse(CtmAtlas.commonTimeline(List.of(animated, same)).conflict(),
                "an explicit time equal to the frame time is the same timeline");
        assertNull(CtmAtlas.commonTimeline(List.of(still, still)).animation());

        var faster = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(1, false, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var blended = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, true, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var reversed = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(1), new AnimationFrame(0, 5)));
        assertTrue(CtmAtlas.commonTimeline(List.of(animated, faster)).conflict());
        assertTrue(CtmAtlas.commonTimeline(List.of(animated, blended)).conflict());
        assertTrue(CtmAtlas.commonTimeline(List.of(animated, reversed)).conflict());
    }

    @Test
    void aComposedTileCarriesTheSourcesTimingAndInterpolation() {
        var timeline = section(4, true,
                new AnimationFrame(2), new AnimationFrame(0, 7), new AnimationFrame(2));
        var composed = CtmAtlas.composedAnimation(timeline, 16);
        assertEquals(List.of(2, 0), composed.stripFrames(),
                "only the strip frames the sequence uses are composed, in first-use order");
        var metadata = composed.metadata();
        assertEquals(16, metadata.getFrameWidth());
        assertEquals(4, metadata.getFrameTime());
        assertTrue(metadata.isInterpolate());
        assertEquals(3, metadata.getFrameCount());
        assertEquals(0, metadata.getFrameIndex(0), "strip frame 2 is composed frame 0");
        assertEquals(1, metadata.getFrameIndex(1));
        assertEquals(0, metadata.getFrameIndex(2));
        assertEquals(4, metadata.getFrameTimeSingle(0), "the section's frame time where a frame has none");
        assertEquals(7, metadata.getFrameTimeSingle(1), "a frame's own time is kept");
        assertNull(CtmAtlas.composedAnimation(null, 16));
    }

    @Test
    void frameDataPastTheBudgetStaysWithTheMod() {
        assertTrue(CtmAtlas.composedFits(47, 32, 16), "47 joined tiles at 32 frames is about 1.5 MB");
        assertTrue(CtmAtlas.composedFits(47, 32, 32));
        assertFalse(CtmAtlas.composedFits(47, 256, 64));
        assertTrue(CtmAtlas.composedFits(5, 256, 64),
                "a pillar draws its five sources directly, so the same frames fit its budget");
        assertTrue(CtmAtlas.composedFits(4, 256, 64),
                "ctmh/sctm draw four quarters, budgeted as four tiles");
        assertFalse(CtmAtlas.composedFits(47, 0, Integer.MAX_VALUE));
    }

    @Test
    void aComposedTileIsAnAnimatedSpriteOnTheSourceTimeline() {
        var timeline = new CtmAtlas.Timeline(section(2, true,
                new AnimationFrame(1), new AnimationFrame(0, 3)), false);
        var composed = CtmAtlas.composedAnimation(timeline.animation(), 2);
        int[] first = {0xFF000001, 0xFF000001, 0xFF000001, 0xFF000001};
        int[] second = {0xFF000002, 0xFF000002, 0xFF000002, 0xFF000002};
        var sprite = new CtmAtlas.CompactSprite("facet:ctm/test", 2, List.of(first, second),
                composed, timeline);
        assertTrue(sprite.hasAnimationMetadata(),
                "the stitch lists it as animated and the gate's ledger covers its texture index");
        assertEquals(2, sprite.getFrameCount());
        assertArrayEquals(first, sprite.getFrameTextureData(0)[0]);
        assertArrayEquals(second, sprite.getFrameTextureData(1)[0]);
        // Back as a composition source it reports the original timeline and strip positions, so
        // a joined texture's cells and base agree instead of falsely conflicting.
        var source = sprite.sourceImage();
        assertEquals(0xFF000001, source.frameFor(1).getRGB(0, 0), "composed frame 0 is strip frame 1");
        assertEquals(0xFF000002, source.frameFor(0).getRGB(0, 0));
        assertFalse(CtmAtlas.commonTimeline(List.of(source,
                CtmAtlas.parseSourceImage(strip(2, 9, 9), timeline.animation()))).conflict());
    }

    @Test
    void ctmhSctmAndCtmvComposePerFrameOnTheSharedTimeline() {
        // ctmh/sctm: the animated picture's frame is the 2x2 quartered texture, so each
        // quarter cell is half the frame, composed per frame like a grid cell.
        var quartered = CtmAtlas.parseSourceImage(strip(32, 1, 2), section(2, false));
        assertEquals(16, CtmAtlas.gridCellSize(quartered.width(), quartered.height(), 2, 2));
        assertFalse(CtmAtlas.commonTimeline(List.of(quartered)).conflict());

        // ctmv: cap and sheet share one timeline. Either may be the animated source (the
        // still one repeats its frame); two animated sources must agree exactly.
        var cap = CtmAtlas.parseSourceImage(strip(16, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var sheet = CtmAtlas.parseSourceImage(strip(32, 3, 4),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var stillSheet = CtmAtlas.parseSourceImage(
                new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), null);
        assertEquals(16, CtmAtlas.joinedTileSize(cap.width(), cap.height(),
                sheet.width(), sheet.height()));
        assertFalse(CtmAtlas.commonTimeline(List.of(cap, sheet)).conflict(),
                "cap and sheet on the same timeline compose together");
        assertFalse(CtmAtlas.commonTimeline(List.of(cap, stillSheet)).conflict(),
                "an animated cap beside a still sheet: the sheet quarters repeat");
        var fasterSheet = CtmAtlas.parseSourceImage(strip(32, 3, 4),
                section(1, false, new AnimationFrame(0), new AnimationFrame(1)));
        assertTrue(CtmAtlas.commonTimeline(List.of(cap, fasterSheet)).conflict(),
                "cap and sheet on different timelines stay with the CTM mod");
    }

    @Test
    void opacityPromotionChecksEveryFrame() {
        var sprite = new TextureAtlasSprite("facet:test") {
        };
        var frames = new ArrayList<int[][]>();
        frames.add(new int[][]{{0xFF000001, 0xFF000002}});
        frames.add(new int[][]{{0xFF000003, 0xFF000004}});
        sprite.setFramesTextureData(frames);
        assertTrue(AtlasSpriteIndex.computeSpriteOpaque(sprite),
                "an animated sprite opaque in every frame promotes like a static one");
        frames.set(1, new int[][]{{0xFF000003, 0x7F000004}});
        assertFalse(AtlasSpriteIndex.computeSpriteOpaque(sprite),
                "one translucent frame keeps the cutout layer");
        frames.set(1, null);
        assertFalse(AtlasSpriteIndex.computeSpriteOpaque(sprite), "a hole in the strip is not opaque");
    }
}
