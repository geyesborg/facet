package org.soutalab.facet.forge.gui;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.impl.extensions.SpriteExtension;
import org.soutalab.facet.vulkan.gui.GuiItemBakeCache;
import org.soutalab.facet.vulkan.gui.GuiItemBakeRuntime;

import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Device-free contract tests executing {@link GuiItemBakeController}'s production paths with
 * real {@link IBakedModel} / {@link BakedQuad} / {@link TextureAtlasSprite} objects and a
 * recording fake {@link GuiItemBakeRuntime.BakeSeat} (issue #429, Polydium Candidate 1).
 */
class GuiItemBakeControllerContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    private static final class RecordingSeat implements GuiItemBakeRuntime.BakeSeat {
        boolean ready = true;
        boolean beginSucceeds = true;
        int begins;
        int ends;
        int blits;
        int clears;
        int lastBakeSlot = -1;
        int lastBakePixels = -1;
        int lastBlitSlot = -1;

        @Override
        public boolean canBake() {
            return this.ready;
        }

        @Override
        public boolean beginBakeCell(int slotIndex, int cellPixels) {
            if (!this.beginSucceeds) {
                return false;
            }
            this.begins++;
            this.lastBakeSlot = slotIndex;
            this.lastBakePixels = cellPixels;
            return true;
        }

        @Override
        public void endBakeCell(int slotIndex) {
            this.ends++;
        }

        @Override
        public void blitBakedCell(int slotIndex, float u0, float v0, float u1, float v1,
                                  int x, int y, int width, int height) {
            this.blits++;
            this.lastBlitSlot = slotIndex;
        }

        @Override
        public void clearAtlas() {
            this.clears++;
        }
    }

    private static final class FakeBridge implements GuiItemBakeController.RuntimeBridge {
        boolean active = true;
        final GuiItemBakeCache cache = new GuiItemBakeCache(4, 4);
        final RecordingSeat seat = new RecordingSeat();

        @Override
        public boolean isActive() {
            return this.active && this.seat.canBake();
        }

        @Override
        public GuiItemBakeCache cacheOrNull() {
            return this.cache;
        }

        @Override
        public GuiItemBakeRuntime.BakeSeat seat() {
            return this.seat;
        }

        @Override
        public void invalidateAll() {
            this.cache.invalidateAll();
            this.seat.clearAtlas();
        }
    }

    private static final class FakeSprite extends TextureAtlasSprite implements SpriteExtension {
        private final boolean animated;
        int animGen;
        int activeMarks;

        FakeSprite(String name, boolean animated) {
            super(name);
            this.animated = animated;
        }

        @Override
        public boolean hasAnimationMetadata() {
            return this.animated;
        }

        @Override
        public void celeritas$markActive() {
            this.activeMarks++;
        }

        @Override
        public boolean celeritas$shouldUpdate() {
            return this.activeMarks > 0;
        }

        @Override
        public int facet$animationGeneration() {
            return this.animGen;
        }
    }

    private static final class StubModel implements IBakedModel {
        private List<BakedQuad> quads;
        boolean throwOnQuads;
        int quadQueries;
        private final boolean builtIn;
        private final boolean gui3d;
        private final TextureAtlasSprite particle;

        StubModel(List<BakedQuad> quads, boolean builtIn, boolean gui3d, TextureAtlasSprite particle) {
            this.quads = quads;
            this.builtIn = builtIn;
            this.gui3d = gui3d;
            this.particle = particle;
        }

        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            this.quadQueries++;
            if (this.throwOnQuads) {
                throw new IllegalStateException("stub quad failure");
            }
            return side == null ? this.quads : Collections.emptyList();
        }

        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return this.gui3d; }
        @Override public boolean isBuiltInRenderer() { return this.builtIn; }
        @Override public TextureAtlasSprite getParticleTexture() { return this.particle; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private static ItemStack nonEmptyStack(boolean enchanted) {
        Item item = new Item() {
            @Override
            public boolean hasEffect(ItemStack stack) {
                return enchanted;
            }
        };
        return new ItemStack(item, 1);
    }

    private static BakedQuad quad(TextureAtlasSprite sprite, int tintIndex) {
        return new BakedQuad(new int[28], tintIndex, EnumFacing.UP, sprite, true, DefaultVertexFormats.ITEM);
    }

    @Test
    void animatedItemRebakesOnlyOnPhaseAdvanceAndMarksSpriteActiveOnHits() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:items/nether_star", true);
        IBakedModel model = new StubModel(List.of(quad(sprite, -1)), false, false, sprite);
        ItemStack stack = nonEmptyStack(false);

        // Frame 1: MISS_NEW_CELL -> opens redirect, RETURN commits and blits.
        assertFalse(controller.beginGuiItem(stack, model, 10, 20, 2, 42, 240f, 240f));
        assertEquals(1, bridge.seat.begins);
        assertEquals(32, bridge.seat.lastBakePixels);
        int bakedSlot = bridge.seat.lastBakeSlot;
        controller.endGuiItem(10, 20);
        assertEquals(1, bridge.seat.ends);
        assertEquals(1, bridge.seat.blits);

        // Frame 2 (same animation generation): HIT -> cancels vanilla draw, blits, marks sprite active.
        assertTrue(controller.beginGuiItem(stack, model, 10, 20, 2, 42, 240f, 240f));
        assertEquals(1, bridge.seat.begins);
        assertEquals(2, bridge.seat.blits);
        assertEquals(bakedSlot, bridge.seat.lastBlitSlot);
        assertEquals(1, sprite.activeMarks, "HIT must mark animated sprites active for animateOnlyVisibleTextures");

        // Frame 3 (sprite animation ticks): MISS_PHASE_REBAKE -> reuses exact same slot in place.
        sprite.animGen++;
        assertFalse(controller.beginGuiItem(stack, model, 10, 20, 2, 42, 240f, 240f));
        assertEquals(2, bridge.seat.begins);
        assertEquals(bakedSlot, bridge.seat.lastBakeSlot);
        controller.endGuiItem(10, 20);
        assertEquals(2, bridge.seat.ends);
        assertEquals(3, bridge.seat.blits);
        assertEquals(1, bridge.cache.snapshot().phaseRebakes());
        assertEquals(1, bridge.cache.snapshot().activeEntries());

        // Frame 4 (new phase held): HIT again.
        assertTrue(controller.beginGuiItem(stack, model, 10, 20, 2, 42, 240f, 240f));
        assertEquals(2, sprite.activeMarks);
        assertEquals(2, bridge.cache.snapshot().hits());
    }

    @Test
    void animatedSpriteDetectorIgnoresBakeEligibilityAndMemoizesUntilReload() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite animated = new FakeSprite("minecraft:items/clock", true);
        FakeSprite still = new FakeSprite("minecraft:blocks/stone", false);
        StubModel tintedAnimated = new StubModel(List.of(quad(animated, 0)), false, false, animated);
        StubModel staticModel = new StubModel(List.of(quad(still, -1)), false, false, still);

        assertTrue(controller.hasAnimatedSprite(tintedAnimated),
                "tinted models are bake-ineligible but still animated for HUD live exclusion");
        int queriesAfterFirst = tintedAnimated.quadQueries;
        assertTrue(controller.hasAnimatedSprite(tintedAnimated));
        assertEquals(queriesAfterFirst, tintedAnimated.quadQueries,
                "detector memo must avoid rescanning the same model identity");
        assertFalse(controller.hasAnimatedSprite(staticModel));
        assertFalse(controller.hasAnimatedSprite(null));

        tintedAnimated.quads = List.of(quad(still, 0));
        assertTrue(controller.hasAnimatedSprite(tintedAnimated),
                "memo stands until resource reload replaces model identities");
        controller.onResourceReload();
        assertFalse(controller.hasAnimatedSprite(tintedAnimated),
                "resource reload clears the animated-sprite memo");

        StubModel throwing = new StubModel(List.of(quad(animated, -1)), false, false, animated);
        throwing.throwOnQuads = true;
        assertFalse(controller.hasAnimatedSprite(throwing),
                "throwing model answers false instead of breaking the item draw");
        throwing.throwOnQuads = false;
        assertTrue(controller.hasAnimatedSprite(throwing),
                "throwing answer must not be memoized");
    }

    @Test
    void hasAnyQuadSharesDetectorMemoAndFailsSafeOnThrowingModel() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite still = new FakeSprite("minecraft:blocks/stone", false);
        StubModel withQuad = new StubModel(List.of(quad(still, -1)), false, false, still);
        StubModel quadLess = new StubModel(Collections.emptyList(), true, false, still);

        assertTrue(controller.hasAnyQuad(withQuad));
        int queriesAfterFirst = withQuad.quadQueries;
        assertFalse(controller.hasAnimatedSprite(withQuad));
        assertEquals(queriesAfterFirst, withQuad.quadQueries,
                "hasAnyQuad and hasAnimatedSprite share one memoized scan");
        assertFalse(controller.hasAnyQuad(quadLess), "quad-less model draws no foil");
        assertFalse(controller.hasAnyQuad(null));

        StubModel throwing = new StubModel(List.of(quad(still, -1)), false, false, still);
        throwing.throwOnQuads = true;
        assertTrue(controller.hasAnyQuad(throwing),
                "throwing model answers true: assume foil is drawn (safe live direction)");
        throwing.throwOnQuads = false;
        throwing.quads = Collections.emptyList();
        assertFalse(controller.hasAnyQuad(throwing), "throwing answer must not be memoized");
    }

    @Test
    void exclusionsBypassBuiltInEnchantedTintedAndEmptyModels() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:blocks/stone", false);

        IBakedModel builtIn = new StubModel(List.of(quad(sprite, -1)), true, true, sprite);
        IBakedModel normal = new StubModel(List.of(quad(sprite, -1)), false, true, sprite);
        IBakedModel tinted = new StubModel(List.of(quad(sprite, 0)), false, true, sprite);
        IBakedModel empty = new StubModel(Collections.emptyList(), false, true, sprite);

        assertFalse(controller.beginGuiItem(nonEmptyStack(false), builtIn, 0, 0, 2, 1, 240f, 240f));
        assertFalse(controller.beginGuiItem(nonEmptyStack(true), normal, 0, 0, 2, 1, 240f, 240f));
        assertFalse(controller.beginGuiItem(nonEmptyStack(false), tinted, 0, 0, 2, 1, 240f, 240f));
        assertFalse(controller.beginGuiItem(nonEmptyStack(false), empty, 0, 0, 2, 1, 240f, 240f));
        assertFalse(controller.beginGuiItem(ItemStack.EMPTY, normal, 0, 0, 2, 1, 240f, 240f));

        assertEquals(0, bridge.seat.begins);
        assertEquals(0, bridge.seat.blits);
        assertEquals(5, bridge.cache.snapshot().bypasses());
    }

    @Test
    void shaderPackSwitchAndResourceReloadInvalidateCachedCells() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:blocks/dirt", false);
        IBakedModel model = new StubModel(List.of(quad(sprite, -1)), false, true, sprite);
        ItemStack stack = nonEmptyStack(false);

        assertFalse(controller.beginGuiItem(stack, model, 0, 0, 2, 100, 240f, 240f));
        controller.endGuiItem(0, 0);
        assertTrue(controller.beginGuiItem(stack, model, 0, 0, 2, 100, 240f, 240f));

        // Shader pack switches from 100 -> 200: invalidates atlas and forces rebake.
        assertFalse(controller.beginGuiItem(stack, model, 0, 0, 2, 200, 240f, 240f));
        assertEquals(1, bridge.seat.clears);
        controller.endGuiItem(0, 0);
        assertTrue(controller.beginGuiItem(stack, model, 0, 0, 2, 200, 240f, 240f));

        // Resource reload clears model-info memo and atlas.
        controller.onResourceReload();
        assertEquals(2, bridge.seat.clears);
        assertFalse(controller.beginGuiItem(stack, model, 0, 0, 2, 200, 240f, 240f));
        controller.endGuiItem(0, 0);
    }

    @Test
    void nestedGuiItemDrawBypassesCleanlyWithoutCorruptingOuterBake() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:blocks/gold_block", false);
        IBakedModel outer = new StubModel(List.of(quad(sprite, -1)), false, true, sprite);
        IBakedModel inner = new StubModel(List.of(quad(sprite, -1)), false, false, sprite);
        ItemStack stack = nonEmptyStack(false);

        assertFalse(controller.beginGuiItem(stack, outer, 4, 4, 2, 1, 240f, 240f));
        // Nested draw while outer bake is in flight -> bypasses without touching seat.
        assertFalse(controller.beginGuiItem(stack, inner, 8, 8, 2, 1, 240f, 240f));
        controller.endGuiItem(8, 8);
        assertEquals(0, bridge.seat.ends, "inner return must not close the outer bake");
        assertEquals(1, bridge.cache.snapshot().bypasses());

        // Outer return closes and commits outer bake.
        controller.endGuiItem(4, 4);
        assertEquals(1, bridge.seat.ends);
        assertEquals(1, bridge.seat.blits);
        assertTrue(controller.beginGuiItem(stack, outer, 4, 4, 2, 1, 240f, 240f));
    }

    @Test
    void abortActiveBakeEndsCellReleasesSlotAndNextDrawEntersFreshBake() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:blocks/stone", false);
        IBakedModel outer = new StubModel(List.of(quad(sprite, -1)), false, true, sprite);
        IBakedModel inner = new StubModel(List.of(quad(sprite, -1)), false, false, sprite);
        ItemStack stack = nonEmptyStack(false);

        assertFalse(controller.beginGuiItem(stack, outer, 4, 4, 2, 7, 240f, 240f));
        assertEquals(1, bridge.seat.begins);
        assertEquals(1, bridge.cache.snapshot().activeEntries());
        int abortedSlot = bridge.seat.lastBakeSlot;

        // A nested draw is open when the exception escapes: abort closes the outer cell and
        // resets nesting so the next draw is not mistaken for a nested bypass.
        assertFalse(controller.beginGuiItem(stack, inner, 8, 8, 2, 7, 240f, 240f));
        controller.abortActiveBake();

        assertEquals(1, bridge.seat.ends, "abort must close the seat redirect");
        assertEquals(0, bridge.seat.blits, "an aborted cell must never be blitted");
        assertEquals(0, bridge.cache.snapshot().activeEntries(), "abortBake must release the slot");
        assertEquals(1, bridge.cache.snapshot().bypasses(), "only the nested draw bypassed");

        controller.abortActiveBake();
        assertEquals(1, bridge.seat.ends, "an idle abort is a no-op");

        // The next draw must open a fresh bake instead of hitting a stale cell.
        assertFalse(controller.beginGuiItem(stack, outer, 4, 4, 2, 7, 240f, 240f));
        assertEquals(2, bridge.seat.begins);
        assertEquals(1, bridge.cache.snapshot().activeEntries());
        assertEquals(abortedSlot, bridge.seat.lastBakeSlot, "the released slot is reusable");
        controller.endGuiItem(4, 4);
        assertEquals(2, bridge.seat.ends);
        assertEquals(1, bridge.seat.blits);
        assertEquals(abortedSlot, bridge.seat.lastBlitSlot);
        assertTrue(controller.beginGuiItem(stack, outer, 4, 4, 2, 7, 240f, 240f));
        assertEquals(2, bridge.seat.blits);
        assertEquals(1, bridge.cache.snapshot().hits());
    }

    @Test
    void resourceReloadAbortsInFlightBakeBeforeInvalidating() {
        FakeBridge bridge = new FakeBridge();
        GuiItemBakeController controller = new GuiItemBakeController(bridge);
        FakeSprite sprite = new FakeSprite("minecraft:blocks/stone", false);
        IBakedModel model = new StubModel(List.of(quad(sprite, -1)), false, true, sprite);
        ItemStack stack = nonEmptyStack(false);

        assertFalse(controller.beginGuiItem(stack, model, 0, 0, 2, 11, 240f, 240f));
        assertEquals(1, bridge.cache.snapshot().activeEntries());
        int abortedSlot = bridge.seat.lastBakeSlot;

        controller.onResourceReload();
        assertEquals(1, bridge.seat.ends, "reload must close the seat redirect of an in-flight bake");
        assertEquals(0, bridge.seat.blits, "an aborted cell must never be blitted");
        assertEquals(0, bridge.cache.snapshot().activeEntries());
        assertEquals(1, bridge.seat.clears, "reload still invalidates the atlas");

        controller.onResourceReload();
        assertEquals(1, bridge.seat.ends, "a reload with no bake in flight leaves the seat idle");
        assertEquals(2, bridge.seat.clears);

        assertFalse(controller.beginGuiItem(stack, model, 0, 0, 2, 11, 240f, 240f));
        assertEquals(2, bridge.seat.begins);
        assertEquals(abortedSlot, bridge.seat.lastBakeSlot);
        assertEquals(1, bridge.cache.snapshot().activeEntries());
        controller.endGuiItem(0, 0);
        assertEquals(2, bridge.seat.ends);
        assertEquals(1, bridge.seat.blits);
        assertTrue(controller.beginGuiItem(stack, model, 0, 0, 2, 11, 240f, 240f));
        assertEquals(2, bridge.seat.blits);
    }
}
