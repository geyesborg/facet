package org.soutalab.facet.forge.mixin;

import net.minecraft.block.state.IBlockState;
import net.minecraft.client.renderer.BufferBuilder;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.block.model.ItemOverrideList;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.init.Bootstrap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.forge.mixin.core.RenderItemMixin;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Contract tests for the item mesh cache's empty/null-stack seat (found in
 * the #2844 audit, round 6 area B): plans key on (model, colour) only, and
 * the per-stack tint refusal in {@code facet$buildPlan} is gated on a
 * non-empty stack, so a direct-caller {@code renderModel(model, -1, EMPTY)}
 * draw against a tinted model built and cached a plan carrying the empty
 * stack's tint resolution. Every later real-stack draw at colour {@code -1}
 * then replayed those bytes and cancelled vanilla, so the stack's actual
 * tint never reached the screen. Colour {@code -1} with a {@code null}
 * stack also NPEd in the HEAD handler, where vanilla draws an untinted
 * model fine. Empty/null draws at colour {@code -1} must take the vanilla
 * path: no plan built or replayed, nothing cached or demoted, no cancel —
 * so a following real stack still gets its normal tint refusal.
 * <p>
 * The HEAD handler is driven directly on a concrete subclass whose
 * {@code renderQuads} only records calls (it emits nothing, so no GL work
 * is reached). No {@code Minecraft} instance can exist in this JVM (its
 * LWJGL2 types are absent from the test classpath), so the contract pinned
 * here is that the seat stands down before touching any game or cache
 * state: pre-fix the handler proceeded past the HEAD seat into
 * {@code Minecraft.getMinecraft()} and these tests failed there, where in
 * game the same proceed built and cached the poisoned plan (empty stack)
 * or NPEd in {@code facet$buildPlan} (null stack). The following
 * real-stack tint refusal is the pre-existing {@code facet$buildPlan}
 * path, unchanged by the guard and not driven here.
 */
class RenderItemMeshEmptyStackContractTest {

    @BeforeAll
    static void bootstrap() {
        Bootstrap.register();
    }

    /** Records the emissions the cache seat performs; emits nothing. */
    private static final class RecordingRenderItem extends RenderItemMixin {
        int renderQuadsCalls;

        @Override
        public void renderQuads(BufferBuilder renderer, List<BakedQuad> quads, int color, ItemStack stack) {
            this.renderQuadsCalls++;
        }
    }

    /** One quad on the null face, tinted or not; every other list empty. */
    private static final class StubModel implements IBakedModel {
        private final List<BakedQuad> quads;

        StubModel(boolean tinted) {
            this.quads = List.of(new BakedQuad(new int[28], tinted ? 0 : -1, EnumFacing.UP, null, true,
                    DefaultVertexFormats.ITEM));
        }

        @Override
        public List<BakedQuad> getQuads(IBlockState state, EnumFacing side, long rand) {
            return side == null ? this.quads : Collections.emptyList();
        }

        @Override public boolean isAmbientOcclusion() { return true; }
        @Override public boolean isGui3d() { return true; }
        @Override public boolean isBuiltInRenderer() { return false; }
        @Override public TextureAtlasSprite getParticleTexture() { return null; }
        @Override public ItemCameraTransforms getItemCameraTransforms() { return ItemCameraTransforms.DEFAULT; }
        @Override public ItemOverrideList getOverrides() { return ItemOverrideList.NONE; }
    }

    private final RecordingRenderItem renderItem = new RecordingRenderItem();

    /** Drives the HEAD handler; returns its CallbackInfo. */
    private CallbackInfo draw(IBakedModel model, int color, ItemStack stack) throws Exception {
        Method handler = RenderItemMixin.class.getDeclaredMethod(
                "facet$cachedItemModel", IBakedModel.class, int.class, ItemStack.class, CallbackInfo.class);
        handler.setAccessible(true);
        CallbackInfo info = new CallbackInfo("func_191967_a", true);
        try {
            handler.invoke(this.renderItem, model, color, stack, info);
        } catch (InvocationTargetException error) {
            fail("the HEAD handler must not throw for this draw", error.getCause());
        }
        return info;
    }

    private int cacheSize(String field) throws Exception {
        Field cache = RenderItemMixin.class.getDeclaredField(field);
        cache.setAccessible(true);
        return ((Map<?, ?>) cache.get(this.renderItem)).size();
    }

    private void assertNothingCachedOrDemoted() throws Exception {
        assertEquals(0, cacheSize("facet$untintedItemMeshes"), "no untinted plan may be stored");
        assertEquals(0, cacheSize("facet$itemMeshes"), "no keyed plan may be stored");
        assertEquals(0, cacheSize("facet$uncacheableMeshes"), "the demotion must not be spent");
    }

    @Test
    void emptyStackAtMinusOneLeavesTintedModelUncached() throws Exception {
        IBakedModel tinted = new StubModel(true);

        CallbackInfo empty = draw(tinted, -1, ItemStack.EMPTY);

        assertFalse(empty.isCancelled(), "an empty-stack draw takes the vanilla path, not a replay");
        assertEquals(0, this.renderItem.renderQuadsCalls,
                "the seat must not build a plan from the empty stack's tint resolution");
        assertNothingCachedOrDemoted();
    }

    @Test
    void emptyStackAtMinusOneLeavesUntintedModelUncached() throws Exception {
        CallbackInfo empty = draw(new StubModel(false), -1, ItemStack.EMPTY);

        assertFalse(empty.isCancelled(), "an empty-stack draw takes the vanilla path");
        assertEquals(0, this.renderItem.renderQuadsCalls, "no plan is built for an empty stack");
        assertNothingCachedOrDemoted();
    }

    @Test
    void nullStackAtMinusOneTakesTheVanillaPath() throws Exception {
        CallbackInfo info = draw(new StubModel(true), -1, null);

        assertFalse(info.isCancelled(), "a null-stack draw takes the vanilla path, not an NPE");
        assertEquals(0, this.renderItem.renderQuadsCalls, "no plan is built for a null stack");
        assertNothingCachedOrDemoted();
    }
}
