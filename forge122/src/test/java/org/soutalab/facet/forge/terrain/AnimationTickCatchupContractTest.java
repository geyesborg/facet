package org.soutalab.facet.forge.terrain;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.mixin.features.textures.TextureAtlasSpriteMixin;
import org.soutalab.facet.impl.extensions.SpriteExtension;
import org.soutalab.facet.impl.render.terrain.sprite.SpriteActivityWindow;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The catch-up contract of seat 3A (NEON-PORTAL-B2-RULING-2026-11-30 section 4.1)
 * as extended by #3366 slice 1. The visible-only gate asks each sprite once per
 * client tick ({@code TextureMap.updateAnimations}), and one render frame can run
 * several catch-up ticks back to back. Resident sprites are re-fed at the head of
 * every animation pass - the production shape after the ruling, where
 * {@code TextureAtlasMixin.facet$animateOnlyVisible} calls
 * {@code FacetTerrainDriver.markAnimatedTexturesActive()} before its loop.
 * Draw-side seats (item replay, GUI-bake HIT, {@code getMinU}) mark once per drawn
 * frame with no re-feed, so activity is a deadline
 * ({@link SpriteActivityWindow#WINDOW_PASSES} passes), not a consume-once flag:
 * one mark covers every catch-up tick in the window, then the sprite stops.
 * <p>
 * The flag under test is the production one: {@link TextureAtlasSpriteMixin} itself,
 * instantiated directly because a unit test has no mixin runtime - its
 * {@code celeritas$markActive}/{@code celeritas$shouldUpdate} are the exact methods
 * the merged sprite class runs. The feed mirrors the driver's loop shape (the ledger's
 * active set, marked through the same extension calls), each pass advances the
 * production pass counter at its head as {@code facet$beginAnimationUploads} does,
 * and the consume loop mirrors the gate's pass. No render frame - no
 * {@code setupTerrain} - runs between the passes below; that absence is the
 * condition under test. The counter is process-wide and monotonic, so every
 * assertion is relative to the mark that precedes it, never to an absolute pass.
 */
class AnimationTickCatchupContractTest {

    private static final long SECTION = 7L;
    private static final int PORTAL = 3;
    private static final int EXTERNAL = 4;

    /** One sprite's activity deadline, the production implementation. */
    private static SpriteExtension flag() {
        return new TextureAtlasSpriteMixin() {
        };
    }

    /** The driver's feed shape: every texture the ledger holds active is marked. */
    private static void feed(AnimatedTextureActivity activity, Map<Integer, SpriteExtension> sprites) {
        activity.forEachActive(index -> {
            SpriteExtension sprite = sprites.get(index);
            if (sprite != null) {
                sprite.celeritas$markActive();
            }
        });
    }

    /** One animation pass head: the counter advances before the gate asks. */
    private static void beginPass() {
        SpriteActivityWindow.advancePass();
    }

    @Test
    void residentAndDrawSideSpritesTickOnEveryCatchUpPass() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION, new int[]{PORTAL});
        Map<Integer, SpriteExtension> sprites = new HashMap<>();
        SpriteExtension portal = flag();
        SpriteExtension external = flag();
        sprites.put(PORTAL, portal);
        sprites.put(EXTERNAL, external);
        // The non-resident sprite's only feed is the one-shot marking side effects give
        // it (a build-time UV query, an item render): marked once, before the passes.
        external.celeritas$markActive();

        // Three animation passes with no render frame in between - one frame's catch-up
        // ticks. The feed runs at the head of every pass, as the gate now does. The
        // external assertion is the #3366 flip: under the consume-once flag it stayed
        // consumed from pass 2 on, animating once per frame below 20 fps.
        for (int pass = 1; pass <= 3; pass++) {
            beginPass();
            feed(activity, sprites);
            assertTrue(portal.celeritas$shouldUpdate(),
                    "resident sprite dropped on catch-up pass " + pass);
            assertTrue(external.celeritas$shouldUpdate(),
                    "draw-side sprite dropped on catch-up pass " + pass);
        }
    }

    @Test
    void oneMarkCoversExactlyTheWindowThenStops() {
        SpriteExtension external = flag();
        assertFalse(external.celeritas$shouldUpdate(), "an unmarked sprite never ticks");
        external.celeritas$markActive();
        for (int pass = 1; pass <= SpriteActivityWindow.WINDOW_PASSES; pass++) {
            beginPass();
            assertTrue(external.celeritas$shouldUpdate(),
                    "marked sprite stopped inside its window on pass " + pass);
            // Asking again in the same pass moves nothing: the gate's question is a
            // read, not a consume.
            assertTrue(external.celeritas$shouldUpdate(),
                    "asking twice in one pass consumed the mark on pass " + pass);
        }
        beginPass();
        assertFalse(external.celeritas$shouldUpdate(),
                "the tail is bounded: one pass past the window the sprite stops");
        beginPass();
        assertFalse(external.celeritas$shouldUpdate(), "and stays stopped");
    }

    @Test
    void remarkingExtendsTheWindow() {
        SpriteExtension external = flag();
        external.celeritas$markActive();
        for (int pass = 1; pass < SpriteActivityWindow.WINDOW_PASSES; pass++) {
            beginPass();
        }
        // Drawn again near the end of the window: the deadline re-stamps from here.
        external.celeritas$markActive();
        for (int pass = 1; pass <= SpriteActivityWindow.WINDOW_PASSES; pass++) {
            beginPass();
            assertTrue(external.celeritas$shouldUpdate(),
                    "re-marked sprite stopped inside its new window on pass " + pass);
        }
        beginPass();
        assertFalse(external.celeritas$shouldUpdate(),
                "the extended window still ends");
    }

    @Test
    void retiredResidentSpriteTicksThroughTheBoundedTailThenStops() {
        AnimatedTextureActivity activity = new AnimatedTextureActivity();
        activity.setSection(SECTION, new int[]{PORTAL});
        Map<Integer, SpriteExtension> sprites = new HashMap<>();
        SpriteExtension portal = flag();
        sprites.put(PORTAL, portal);

        beginPass();
        feed(activity, sprites);
        assertTrue(portal.celeritas$shouldUpdate());
        activity.removeSection(SECTION);
        // No longer fed: the last feed's deadline carries a bounded tail (the sprite
        // may still be drawn by an item or GUI seat), then it stops for good.
        for (int pass = 1; pass <= SpriteActivityWindow.WINDOW_PASSES; pass++) {
            beginPass();
            feed(activity, sprites);
            assertTrue(portal.celeritas$shouldUpdate(),
                    "retired sprite stopped inside its tail on pass " + pass);
        }
        beginPass();
        feed(activity, sprites);
        assertFalse(portal.celeritas$shouldUpdate(),
                "once the tail ends, the retired sprite no longer ticks");
    }
}
