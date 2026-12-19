package org.soutalab.facet.forge.terrain;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.awt.image.BufferedImage;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.data.AnimationFrame;
import net.minecraft.client.resources.data.AnimationMetadataSection;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.mcpatcher.TileRef;

/**
 * Animated CTM textures: Facet composes each tile per source frame and registers it as an
 * animated sprite on the source's timeline, so vanilla's animation pass (and the atlas mirror
 * behind it) animates the tile in place. The mesher, merge key and vertex format never see
 * animation; the visible-only gate's ledger keys on the sampled texture index and
 * {@code hasAnimationMetadata}, which a composed tile now carries like any animated sprite.
 * Sources on different timelines compose on the union of their frame-change times over the
 * least common multiple of their periods, interpolating sources pre-blended per tick. Anything
 * that cannot be composed faithfully - a strip that does not fit vanilla's shape, a combined
 * cycle past its caps, frame data past the budget - stays with the CTM mod.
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
    void sourcesShareOneTimelineOrCombineTheirTimelines() {
        var animated = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var still = CtmAtlas.parseSourceImage(new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), null);
        var same = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(2, false, new AnimationFrame(0, 2), new AnimationFrame(1, 5)));

        var one = CtmAtlas.animationPlan(List.of(still, animated), 4);
        assertFalse(one.conflict(), "a still source shows one frame throughout the other's timeline");
        assertEquals(2, one.composed().metadata().getFrameTime());
        assertEquals(7, one.composed().periodTicks());
        assertFalse(CtmAtlas.animationPlan(List.of(animated, same), 4).conflict(),
                "an explicit time equal to the frame time is the same timeline");
        assertNull(CtmAtlas.animationPlan(List.of(still, still), 4).composed());

        // Differing timelines combine instead of staying with the mod: a faster frame time, an
        // interpolating source beside a stepped one, a reversed sequence.
        var faster = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(1, false, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var blended = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, true, new AnimationFrame(0), new AnimationFrame(1, 5)));
        var reversed = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(1), new AnimationFrame(0, 5)));
        for (var other : List.of(faster, blended, reversed)) {
            var plan = CtmAtlas.animationPlan(List.of(animated, other), 4);
            assertFalse(plan.conflict());
            assertFalse(plan.composed().metadata().isInterpolate(),
                    "a combined section never interpolates; blends are pre-composed");
        }
    }

    /** The composed frame a plan shows at {@code tick} of its cycle, by its section's times. */
    private static List<CtmAtlas.SourceFrame> pictureAt(CtmAtlas.ComposedAnimation composed, int tick) {
        var metadata = composed.metadata();
        int start = 0;
        for (int step = 0; step < metadata.getFrameCount(); step++) {
            int ticks = metadata.getFrameTimeSingle(step);
            if (tick < start + ticks) {
                return composed.frames().get(metadata.getFrameIndex(step));
            }
            start += ticks;
        }
        throw new IllegalArgumentException("Tick " + tick + " past the cycle.");
    }

    @Test
    void conflictingTimelinesComposeOnTheUnionOfTheirChanges() {
        // The dirt wall: a base at frametime 11 beside a sheet at frametime 7, four frames
        // each. Periods 44 and 28 combine over 308 ticks; their changes union to 68 segments
        // showing all 16 frame combinations, each composed once.
        var base = CtmAtlas.parseSourceImage(strip(16, 1, 2, 3, 4), section(11, false));
        var sheet = CtmAtlas.parseSourceImage(strip(16, 5, 6, 7, 8), section(7, false));
        var plan = CtmAtlas.animationPlan(List.of(base, sheet), 16);
        assertFalse(plan.conflict());
        var composed = plan.composed();
        assertEquals(308, composed.periodTicks(), "the least common multiple of 44 and 28");
        assertEquals(68, composed.segmentCount(), "28 base changes and 44 sheet changes, 4 shared");
        assertEquals(16, composed.frameCount(), "every base frame meets every sheet frame");
        assertEquals(68, composed.metadata().getFrameCount());
        int cycle = 0;
        for (int step = 0; step < composed.metadata().getFrameCount(); step++) {
            cycle += composed.metadata().getFrameTimeSingle(step);
        }
        assertEquals(308, cycle, "the segments play the whole cycle");
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(0), CtmAtlas.SourceFrame.stepped(1)),
                pictureAt(composed, 7), "the sheet changes first, at tick 7");
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(1), CtmAtlas.SourceFrame.stepped(1)),
                pictureAt(composed, 11), "the base follows at tick 11");
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(3), CtmAtlas.SourceFrame.stepped(3)),
                pictureAt(composed, 77), "both change together every 77 ticks");
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(3), CtmAtlas.SourceFrame.stepped(3)),
                pictureAt(composed, 307), "the cycle ends on both sources' last frames");
        assertTrue(CtmAtlas.composedFits(47, composed.frameCount(), 16),
                "47 dirt tiles at 16 distinct frames is about 0.75 MB");
    }

    @Test
    void milderConflictsCombineExactly() {
        // Different order on the same timing: two segments, two pictures.
        var forwards = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var backwards = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(2, false, new AnimationFrame(1), new AnimationFrame(0)));
        var reversed = CtmAtlas.animationPlan(List.of(forwards, backwards), 4).composed();
        assertEquals(4, reversed.periodTicks());
        assertEquals(2, reversed.segmentCount());
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(0), CtmAtlas.SourceFrame.stepped(1)),
                pictureAt(reversed, 0));
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(1), CtmAtlas.SourceFrame.stepped(0)),
                pictureAt(reversed, 2));

        // Different frame counts: periods 4 and 6 combine over 12 ticks in 6 segments.
        var three = CtmAtlas.parseSourceImage(strip(4, 5, 6, 7), section(2, false));
        var counted = CtmAtlas.animationPlan(List.of(forwards, three), 4).composed();
        assertEquals(12, counted.periodTicks());
        assertEquals(6, counted.segmentCount());
        assertEquals(6, counted.frameCount());
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(0), CtmAtlas.SourceFrame.stepped(2)),
                pictureAt(counted, 4));

        // Different per-frame times: the union keeps each source's own boundaries.
        var uneven = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(1, false, new AnimationFrame(0, 3), new AnimationFrame(1, 1)));
        var timed = CtmAtlas.animationPlan(List.of(uneven, forwards), 4).composed();
        assertEquals(4, timed.periodTicks());
        assertEquals(3, timed.segmentCount(), "boundaries at 0, 2 and 3");
        assertEquals(2, timed.metadata().getFrameTimeSingle(0));
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(0), CtmAtlas.SourceFrame.stepped(1)),
                pictureAt(timed, 2));
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(1), CtmAtlas.SourceFrame.stepped(1)),
                pictureAt(timed, 3));
    }

    @Test
    void anInterpolatingSourceIsPreBlendedPerTick() {
        // Interpolation alone differing: the stepped source holds while the other blends.
        var blended = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, true, new AnimationFrame(0), new AnimationFrame(1)));
        var stepped = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var plan = CtmAtlas.animationPlan(List.of(blended, stepped), 4).composed();
        assertEquals(4, plan.periodTicks());
        assertEquals(4, plan.segmentCount(), "a blend changes every tick");
        assertEquals(new CtmAtlas.SourceFrame(0, 1, 1, 2), pictureAt(plan, 1).get(0),
                "one tick into a two-tick step, halfway to the next frame");
        assertEquals(CtmAtlas.SourceFrame.stepped(0), pictureAt(plan, 1).get(1));
        assertEquals(CtmAtlas.SourceFrame.stepped(1), pictureAt(plan, 2).get(0),
                "a step's first tick is its pure frame");
        assertEquals(new CtmAtlas.SourceFrame(1, 0, 1, 2), pictureAt(plan, 3).get(0),
                "the blend wraps to the sequence's first frame");

        // The blend itself is vanilla's: channels weighted by the tick's fraction, truncated.
        int[] pixels = {0xFF0064C8};
        CtmAtlas.blendPixels(pixels, new int[] {0x00FFC864},
                new CtmAtlas.SourceFrame(0, 1, 1, 4));
        assertEquals(0xBF3F7DAF, pixels[0]);
    }

    @Test
    void aCombinedCyclePastTheCapsStaysWithTheMod() {
        var slow = CtmAtlas.parseSourceImage(strip(4, 1),
                section(4097, false, new AnimationFrame(0)));
        var sheet = CtmAtlas.parseSourceImage(strip(4, 1, 2, 3, 4), section(7, false));
        assertTrue(CtmAtlas.animationPlan(List.of(slow, sheet), 4).conflict(),
                "a period past 4096 ticks is not combined");

        // Each period fits alone; their least common multiple does not.
        var sixtyFive = CtmAtlas.parseSourceImage(strip(4, 1),
                section(65, false, new AnimationFrame(0)));
        var sixtyFour = CtmAtlas.parseSourceImage(strip(4, 1),
                section(64, false, new AnimationFrame(0)));
        assertTrue(CtmAtlas.animationPlan(List.of(sixtyFive, sixtyFour), 4).conflict(),
                "65 and 64 combine over 4160 ticks, past the cap");

        // At the cap exactly it still combines.
        var atCap = CtmAtlas.parseSourceImage(strip(4, 1),
                section(4096, false, new AnimationFrame(0)));
        var halves = CtmAtlas.parseSourceImage(strip(4, 1, 2), section(2048, false));
        var plan = CtmAtlas.animationPlan(List.of(atCap, halves), 4);
        assertFalse(plan.conflict());
        assertEquals(4096, plan.composed().periodTicks());
        assertEquals(2, plan.composed().segmentCount());

        // A frame time that is not a positive number of ticks cannot be combined.
        var frozen = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(0, false, new AnimationFrame(0), new AnimationFrame(1)));
        var moving = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        assertTrue(CtmAtlas.animationPlan(List.of(frozen, moving), 4).conflict());
    }

    private static CtmAtlas.SourceImage stillSource() {
        return CtmAtlas.parseSourceImage(
                new BufferedImage(4, 4, BufferedImage.TYPE_INT_ARGB), null);
    }

    private static long countKind(List<CtmAtlas.CompactSlotPlan> plans,
                                  CtmAtlas.CompactSlotPlan.Kind kind) {
        return plans.stream().filter(plan -> plan.kind() == kind).count();
    }

    @Test
    void compactSlotsComposePerSlotWhenTwoSourceTimelinesConflict() {
        // Sources 1 and 4 animate on periods of 65 and 64 ticks: combined over 4160 ticks,
        // past the cap, so the five sources together conflict. A mixed slot using only one
        // of them (beside still sources) composes on that source's timeline alone; only the
        // slots using both stay uncomposed.
        var slow = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(1, false, new AnimationFrame(0, 64), new AnimationFrame(1, 1)));
        var fast = CtmAtlas.parseSourceImage(strip(4, 3, 4),
                section(1, false, new AnimationFrame(0, 63), new AnimationFrame(1, 1)));
        var images = List.of(stillSource(), slow, stillSource(), stillSource(), fast);
        assertTrue(CtmAtlas.animationPlan(images, 4).conflict(),
                "the five sources together cannot be combined");

        var plans = CtmAtlas.compactSlotPlans(images, 4, true);
        assertEquals(47, plans.size());
        assertEquals(5, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.UNIFORM),
                "one uniform slot per source keeps naming that source");
        assertEquals(22, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.SKIP),
                "every mixed slot using both animated sources is skipped");
        assertEquals(20, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.COMPOSED),
                "the remaining mixed slots compose");
        // Slot 25 draws quadrants from sources 2 and 1 only, slot 6 from 2 and 4 only,
        // slot 1 from still sources 0 and 3, slot 10 from both animated sources.
        assertEquals(List.of(2, 1), plans.get(25).sources());
        assertEquals(65, plans.get(25).plan().composed().periodTicks());
        assertEquals(2, plans.get(25).frameCount());
        assertEquals(List.of(2, 4), plans.get(6).sources());
        assertEquals(64, plans.get(6).plan().composed().periodTicks());
        assertNull(plans.get(1).plan().composed(), "still sources compose a still tile");
        assertEquals(1, plans.get(1).frameCount());
        assertEquals(CtmAtlas.CompactSlotPlan.Kind.SKIP, plans.get(10).kind());
        assertTrue(plans.get(10).plan().conflict());
        assertEquals(0, plans.get(10).frameCount(), "a skipped slot pins no frames");
        assertEquals(CtmAtlas.CompactSlotPlan.Kind.UNIFORM, plans.get(26).kind());
        assertEquals(List.of(1), plans.get(26).sources());
        long tileFrames = plans.stream().mapToLong(CtmAtlas.CompactSlotPlan::frameCount).sum();
        assertEquals(36, tileFrames,
                "16 one-animated slots at 2 frames plus 4 still slots at 1 frame");
        assertTrue(CtmAtlas.composedFits(tileFrames, 4),
                "the per-texture guard sums the composed slots' frame counts");
    }

    @Test
    void compactSlotsAllComposeWithAtMostOneAnimatedSource() {
        // Control: still sources beside one animated source never conflict, per slot or
        // together, so every mixed slot composes and none is skipped.
        var animated = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var images = List.of(stillSource(), animated, stillSource(), stillSource(),
                stillSource());
        assertFalse(CtmAtlas.animationPlan(images, 4).conflict());
        var plans = CtmAtlas.compactSlotPlans(images, 4, true);
        assertEquals(5, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.UNIFORM));
        assertEquals(42, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.COMPOSED));
        assertEquals(0, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.SKIP));
        assertEquals(72, plans.stream().mapToLong(CtmAtlas.CompactSlotPlan::frameCount).sum(),
                "30 slots using the animated source at 2 frames, 12 still slots at 1");

        var stillPlans = CtmAtlas.compactSlotPlans(
                List.of(stillSource(), stillSource(), stillSource(), stillSource(),
                        stillSource()), 4, true);
        assertEquals(42, countKind(stillPlans, CtmAtlas.CompactSlotPlan.Kind.COMPOSED));
        assertTrue(stillPlans.stream()
                        .filter(plan -> plan.kind() == CtmAtlas.CompactSlotPlan.Kind.COMPOSED)
                        .allMatch(plan -> plan.plan().composed() == null
                                && plan.frameCount() == 1),
                "all-still sources compose still tiles, one frame each");
    }

    @Test
    void compactSlotsSkipAnimationTheAtlasCannotRegister() {
        // Without animated-tile support a mixed slot that would carry animation is skipped,
        // but a still-only mixed slot still composes instead of dropping with the rest.
        var animated = CtmAtlas.parseSourceImage(strip(4, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var images = List.of(stillSource(), animated, stillSource(), stillSource(),
                stillSource());
        var plans = CtmAtlas.compactSlotPlans(images, 4, false);
        assertEquals(5, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.UNIFORM));
        assertEquals(12, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.COMPOSED),
                "only the still-only mixed slots compose");
        assertEquals(30, countKind(plans, CtmAtlas.CompactSlotPlan.Kind.SKIP),
                "every mixed slot using the animated source is skipped");
        assertEquals(CtmAtlas.CompactSlotPlan.Kind.COMPOSED, plans.get(1).kind(),
                "slot 1 uses still sources 0 and 3");
        assertEquals(CtmAtlas.CompactSlotPlan.Kind.SKIP, plans.get(25).kind(),
                "slot 25 uses the animated source 1");
    }

    @Test
    void aComposedTileCarriesTheSourcesTimingAndInterpolation() {
        var source = CtmAtlas.parseSourceImage(strip(16, 1, 2, 3), section(4, true,
                new AnimationFrame(2), new AnimationFrame(0, 7), new AnimationFrame(2)));
        var composed = CtmAtlas.animationPlan(List.of(source), 16).composed();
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
        assertEquals(List.of(CtmAtlas.SourceFrame.stepped(2)), composed.frames().get(0),
                "on a shared timeline every source contributes the same strip frame");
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

    /** One tile's frames: {@code frames} copies of a solid {@code size}-pixel picture. */
    private static List<int[]> solidFrames(int size, int frames, int colour) {
        int[] pixels = new int[size * size];
        java.util.Arrays.fill(pixels, colour);
        var framePixels = new ArrayList<int[]>(frames);
        for (int frame = 0; frame < frames; frame++) {
            framePixels.add(pixels);
        }
        return framePixels;
    }

    @Test
    void duplicateHeavyTexturesFitOnTheirUniqueTilesOnly() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        // Six identical joined textures (47 tiles, 32 frames, 32px): gross, each is about
        // 5.9 MiB and the fifth crossed the 28 MiB aggregate cap when the whole texture was
        // reserved before composing, even though every tile aliases the first texture's.
        // Charged per unique tile, all six commit and only one texture's tiles are pinned.
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        for (int texture = 0; texture < 6; texture++) {
            var scope = new CtmAtlas.ComposedScope(registered::add, "dup" + texture);
            for (int slot = 0; slot < 47; slot++) {
                scope.register(TileRef.sprite(
                        "assets/facet/ctm_generated/dup" + texture + "/" + slot + ".png"),
                        32, solidFrames(32, 32, 0xFF000000 | slot), null);
            }
            scope.commit();
        }
        assertEquals(47, registered.size(), "one unique tile set pinned across all six textures");
        assertEquals(47L * 32 * 4 * 32 * 32, CtmAtlas.composedBytesReserved(),
                "only the unique tiles stay charged");
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    @Test
    void uniqueTilesPastTheCapRefuseTheWholeTextureCleanly() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        // One 32px tile at 32 frames charges 131,072 bytes; 224 of them fill 28 MiB exactly.
        var fill = new CtmAtlas.ComposedScope(registered::add, "fill");
        for (int tile = 0; tile < 220; tile++) {
            fill.register(TileRef.sprite("assets/facet/ctm_generated/fill/" + tile + ".png"),
                    32, solidFrames(32, 32, 0xFF000000 | tile), null);
        }
        fill.commit();
        long charged = CtmAtlas.composedBytesReserved();
        assertEquals(220L * 131_072, charged);
        assertEquals(220, registered.size());

        // Four tiles of headroom: four unique tiles and an alias fit, the fifth unique
        // tile crosses the cap and the whole texture is refused - nothing staged is
        // registered, charged, or left in the dedup registry.
        var refused = new CtmAtlas.ComposedScope(registered::add, "refused");
        for (int tile = 0; tile < 3; tile++) {
            refused.register(TileRef.sprite("assets/facet/ctm_generated/refused/" + tile + ".png"),
                    32, solidFrames(32, 32, 0xFF100000 | tile), null);
        }
        refused.register(TileRef.sprite("assets/facet/ctm_generated/refused/alias.png"),
                32, solidFrames(32, 32, 0xFF000000), null);
        refused.register(TileRef.sprite("assets/facet/ctm_generated/refused/3.png"),
                32, solidFrames(32, 32, 0xFF100003), null);
        assertThrows(CtmAtlas.ComposedBudgetExceeded.class, () -> refused.register(
                TileRef.sprite("assets/facet/ctm_generated/refused/4.png"),
                32, solidFrames(32, 32, 0xFF100004), null));
        refused.abort();
        assertEquals(charged, CtmAtlas.composedBytesReserved(), "refused charges are undone");
        assertEquals(220, registered.size(), "no partial sprite set is registered");
        assertEquals(0, CtmAtlas.dedupedTileFrames(), "the refused alias is not counted");

        // A tile the refused texture staged registers and charges in its own right later,
        // and the remaining headroom admits exactly four unique tiles, filling the cap.
        var last = new CtmAtlas.ComposedScope(registered::add, "last");
        var restaged = TileRef.sprite("assets/facet/ctm_generated/last/0.png");
        assertSame(restaged, last.register(restaged, 32, solidFrames(32, 32, 0xFF100000), null),
                "an aborted tile is not aliased to the refused texture's staging");
        for (int tile = 1; tile < 4; tile++) {
            last.register(TileRef.sprite("assets/facet/ctm_generated/last/" + tile + ".png"),
                    32, solidFrames(32, 32, 0xFF200000 | tile), null);
        }
        last.commit();
        assertEquals(28L * 1024 * 1024, CtmAtlas.composedBytesReserved(), "the cap fills exactly");
        var past = new CtmAtlas.ComposedScope(registered::add, "past");
        assertThrows(CtmAtlas.ComposedBudgetExceeded.class, () -> past.register(
                TileRef.sprite("assets/facet/ctm_generated/past/0.png"),
                32, solidFrames(32, 32, 0xFF300000), null),
                "unique tiles past 28 MiB are still refused");
        past.abort();
        assertEquals(28L * 1024 * 1024, CtmAtlas.composedBytesReserved());
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    @Test
    void aTileLargerThanTheWholeBudgetIsRefusedWithoutCharging() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        var scope = new CtmAtlas.ComposedScope(registered::add, "huge");
        // 128px at 512 frames is 32 MiB in one tile, past the whole aggregate cap; the
        // per-texture gross guard refuses such a texture before composing, and the scope
        // charge is the backstop.
        assertThrows(CtmAtlas.ComposedBudgetExceeded.class, () -> scope.register(
                TileRef.sprite("assets/facet/ctm_generated/huge/0.png"),
                128, solidFrames(128, 512, 0xFF000001), null));
        scope.abort();
        assertEquals(0, CtmAtlas.composedBytesReserved());
        assertEquals(0, registered.size());
    }

    @Test
    void resettingPerRegistrationFreesTheBudgetAndTheDedupRegistry() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        var tile = TileRef.sprite("assets/facet/ctm_generated/reset/0.png");
        var first = new CtmAtlas.ComposedScope(registered::add, "first");
        first.register(tile, 32, solidFrames(32, 32, 0xFF000001), null);
        first.commit();
        assertEquals(131_072, CtmAtlas.composedBytesReserved());

        // A new atlas registration starts from an empty budget and registry: the same tile
        // registers and charges again instead of aliasing the previous registration's.
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        assertEquals(0, CtmAtlas.composedBytesReserved());
        var second = new CtmAtlas.ComposedScope(registered::add, "second");
        assertSame(tile, second.register(tile, 32, solidFrames(32, 32, 0xFF000001), null));
        second.commit();
        assertEquals(2, registered.size());
        assertEquals(131_072, CtmAtlas.composedBytesReserved());
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    @Test
    void aComposedTileIsAnAnimatedSpriteOnTheSourceTimeline() {
        var timeline = section(2, true, new AnimationFrame(1), new AnimationFrame(0, 3));
        var composed = CtmAtlas.animationPlan(
                List.of(CtmAtlas.parseSourceImage(strip(2, 9, 9), timeline)), 2).composed();
        int[] first = {0xFF000001, 0xFF000001, 0xFF000001, 0xFF000001};
        int[] second = {0xFF000002, 0xFF000002, 0xFF000002, 0xFF000002};
        var sprite = new CtmAtlas.CompactSprite("facet:ctm/test", 2, List.of(first, second),
                composed);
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
        var replanned = CtmAtlas.animationPlan(List.of(source,
                CtmAtlas.parseSourceImage(strip(2, 9, 9), timeline)), 2);
        assertFalse(replanned.conflict());
        assertTrue(replanned.composed().metadata().isInterpolate(),
                "back on the shared timeline, interpolation is vanilla's again");
    }

    @Test
    void ctmhSctmAndCtmvComposePerFrameOnTheSharedTimeline() {
        // ctmh/sctm: the animated picture's frame is the 2x2 quartered texture, so each
        // quarter cell is half the frame, composed per frame like a grid cell.
        var quartered = CtmAtlas.parseSourceImage(strip(32, 1, 2), section(2, false));
        assertEquals(16, CtmAtlas.gridCellSize(quartered.width(), quartered.height(), 2, 2));
        assertFalse(CtmAtlas.animationPlan(List.of(quartered), 16).conflict());

        // ctmv: either cap or sheet may be the animated source (the still one repeats its
        // frame). A pillar draws cap and quarters directly, each on its own timeline, so
        // differing timelines need no combining there; a joined texture combines them.
        var cap = CtmAtlas.parseSourceImage(strip(16, 1, 2),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var sheet = CtmAtlas.parseSourceImage(strip(32, 3, 4),
                section(2, false, new AnimationFrame(0), new AnimationFrame(1)));
        var stillSheet = CtmAtlas.parseSourceImage(
                new BufferedImage(32, 32, BufferedImage.TYPE_INT_ARGB), null);
        assertEquals(16, CtmAtlas.joinedTileSize(cap.width(), cap.height(),
                sheet.width(), sheet.height()));
        assertFalse(CtmAtlas.animationPlan(List.of(cap, sheet), 16).conflict(),
                "cap and sheet on the same timeline compose together");
        assertFalse(CtmAtlas.animationPlan(List.of(cap, stillSheet), 16).conflict(),
                "an animated cap beside a still sheet: the sheet quarters repeat");
        var fasterSheet = CtmAtlas.parseSourceImage(strip(32, 3, 4),
                section(1, false, new AnimationFrame(0), new AnimationFrame(1)));
        var combined = CtmAtlas.animationPlan(List.of(cap, fasterSheet), 16);
        assertFalse(combined.conflict(),
                "cap and sheet on different timelines combine for a joined texture");
        assertEquals(4, combined.composed().periodTicks(), "periods 4 and 2 over 4 ticks");
        assertEquals(4, combined.composed().frameCount());
        assertEquals(2, CtmAtlas.animationPlan(List.of(cap), 16).frameCount(),
                "a pillar's cap keeps its own two frames");
        assertEquals(2, CtmAtlas.animationPlan(List.of(fasterSheet), 16).frameCount(),
                "and its quarters keep the sheet's");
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

    @Test
    void identicalComposedTilesAliasInsteadOfRegisteringTwice() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        var scope = new CtmAtlas.ComposedScope(registered::add, "dedup");
        var one = TileRef.sprite("assets/facet/ctm_generated/a/0.png");
        var two = TileRef.sprite("assets/facet/ctm_generated/b/0.png");
        int[] pixels = {0xFF000001, 0x7F000002, 0xFF000003, 0xFF000004};
        assertSame(one, scope.register(one, 2, List.of(pixels), null));
        // Byte-identical content in a fresh array aliases the first tile; no second sprite,
        // and no second charge - staging registers nothing until the texture commits.
        assertSame(one, scope.register(two, 2, List.of(pixels.clone()), null),
                "identical frames draw pixel-identically from one sprite");
        assertEquals(0, registered.size(), "staged sprites reach the atlas only on commit");
        assertEquals(16, CtmAtlas.composedBytesReserved(), "the alias charges nothing");
        assertEquals(1, CtmAtlas.dedupedTileFrames());
        // Alpha is content: one translucent pixel differing is a different tile.
        int[] other = pixels.clone();
        other[1] = 0xFF000002;
        assertSame(two, scope.register(two, 2, List.of(other), null));
        scope.commit();
        assertEquals(2, registered.size());
        assertEquals(32, CtmAtlas.composedBytesReserved());
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    @Test
    void animatedTilesAliasOnlyOnTheSameTimeline() {
        CtmAtlas.resetComposedBudget();
        CtmAtlas.releaseComposedSources();
        var registered = new ArrayList<CtmAtlas.CompactSprite>();
        var scope = new CtmAtlas.ComposedScope(registered::add, "animated");
        var one = TileRef.sprite("assets/facet/ctm_generated/a/0.png");
        var two = TileRef.sprite("assets/facet/ctm_generated/b/0.png");
        var timeline = section(2, false, new AnimationFrame(0), new AnimationFrame(1));
        var composed = CtmAtlas.animationPlan(
                List.of(CtmAtlas.parseSourceImage(strip(2, 9, 9), timeline)), 2).composed();
        var faster = CtmAtlas.animationPlan(List.of(CtmAtlas.parseSourceImage(strip(2, 9, 9),
                section(1, false, new AnimationFrame(0), new AnimationFrame(1)))), 2).composed();
        int[] first = {1, 1, 1, 1};
        int[] second = {2, 2, 2, 2};
        assertSame(one, scope.register(one, 2, List.of(first, second), composed));
        assertSame(one, scope.register(two, 2,
                List.of(first.clone(), second.clone()), composed));
        assertSame(two, scope.register(two, 2,
                List.of(first.clone(), second.clone()), faster),
                "same pictures on a different timeline animate differently");
        scope.commit();
        assertEquals(2, registered.size());
        assertEquals(2, CtmAtlas.dedupedTileFrames(), "both frames of the alias are counted");
        CtmAtlas.releaseComposedSources();
        CtmAtlas.resetComposedBudget();
    }

    @Test
    void composedPixelsAreSharedNotClonedAndSourceCopyIsReleased() {
        int[] pixels = {0xFF000001, 0xFF000002, 0xFF000003, 0xFF000004};
        var sprite = new CtmAtlas.CompactSprite("facet:ctm/test", 2, pixels);
        assertSame(pixels, sprite.getFrameTextureData(0)[0],
                "one retained copy: source pixels and frame data are the same array");
        assertTrue(sprite.holdsSourcePixels());
        assertEquals(0xFF000001, sprite.sourceImage().frameFor(0).getRGB(0, 0));
        sprite.releaseSourcePixels();
        assertFalse(sprite.holdsSourcePixels(),
                "registration over: the source reference is dropped, a reload recomposes");
        assertSame(pixels, sprite.getFrameTextureData(0)[0],
                "frame data the stitch reads is untouched by the release");
    }
}
