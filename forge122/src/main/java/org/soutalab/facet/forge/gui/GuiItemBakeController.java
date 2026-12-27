package org.soutalab.facet.forge.gui;

import it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap;
import net.minecraft.block.state.IBlockState;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.ScaledResolution;
import net.minecraft.client.renderer.OpenGlHelper;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.renderer.vertex.DefaultVertexFormats;
import net.minecraft.client.renderer.vertex.VertexFormat;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumFacing;
import org.soutalab.facet.forge.ui.ShaderPackAccess;
import org.soutalab.facet.impl.extensions.SpriteExtension;
import org.soutalab.facet.impl.render.terrain.sprite.SpriteUtil;
import org.soutalab.facet.vulkan.gui.GuiItemBakeCache;
import org.soutalab.facet.vulkan.gui.GuiItemBakeRuntime;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;

/**
 * Forge-side control point for the GUI item bake cache (issue #429, Polydium Candidate 1),
 * mirroring {@link org.soutalab.facet.forge.hud.HudCacheController}.
 * <p>
 * Sits at {@code RenderItem.renderItemModelIntoGUI} ({@code func_191962_a}) rather than
 * {@code renderModel} ({@code func_191967_a}), because GUI-specific exclusions (TEISR
 * {@code isBuiltInRenderer}, enchantment glint {@code hasEffect}, GUI scale, screen position)
 * and the outer transform/state churn only exist at the GUI entry boundary.
 * <p>
 * Animation-phase contract:
 * <ul>
 * <li>Each eligible {@link IBakedModel}'s animated {@link TextureAtlasSprite}s are collected once
 * and memoized until the next resource reload.</li>
 * <li>On every GUI draw, the live animation phase is folded from each animated sprite's
 * {@link SpriteExtension#facet$animationGeneration()}.</li>
 * <li>On a cache HIT, every animated sprite of the model is explicitly marked active via
 * {@link SpriteUtil#markSpriteActive(TextureAtlasSprite)} so {@code animateOnlyVisibleTextures}
 * keeps ticking animated GUI items and advancing their phase even when {@code renderQuads} is
 * skipped.</li>
 * <li>When the animation phase advances, {@link GuiItemBakeCache} returns
 * {@link GuiItemBakeCache.LookupOutcome#MISS_PHASE_REBAKE} and reuses the same atlas cell in
 * place.</li>
 * </ul>
 */
public final class GuiItemBakeController {

    private static final EnumFacing[] FACINGS = EnumFacing.values();
    private static final int MODEL_INFO_CAP = 512;
    private static final int GUI_ITEM_SIZE = 16;
    private static final int UNUSED_SLOT = -1;
    private static final TextureAtlasSprite[] NO_ANIMATED_SPRITES = new TextureAtlasSprite[0];

    /** Package-private seam so unit tests can drive the controller without a live Vulkan device. */
    interface RuntimeBridge {
        boolean isActive();
        GuiItemBakeCache cacheOrNull();
        GuiItemBakeRuntime.BakeSeat seat();
        void invalidateAll();
    }

    private static final RuntimeBridge PRODUCTION_BRIDGE = new RuntimeBridge() {
        @Override
        public boolean isActive() {
            return GuiItemBakeRuntime.isActive();
        }

        @Override
        public GuiItemBakeCache cacheOrNull() {
            return GuiItemBakeRuntime.cacheOrNull();
        }

        @Override
        public GuiItemBakeRuntime.BakeSeat seat() {
            return GuiItemBakeRuntime.seat();
        }

        @Override
        public void invalidateAll() {
            GuiItemBakeRuntime.invalidateAll();
        }
    };

    /** Singleton driven by {@code core.RenderItemMixin}. */
    public static final GuiItemBakeController INSTANCE = new GuiItemBakeController(PRODUCTION_BRIDGE);

    private final RuntimeBridge bridge;
    private final IdentityHashMap<IBakedModel, ModelInfo> modelInfoCache = new IdentityHashMap<>(64);
    private static final int DETECTOR_ANIMATED = 1;
    private static final int DETECTOR_HAS_QUAD = 2;

    // Primitive-valued identity memo: detectorBits is probed on every GUI item draw
    // (hasAnimatedSprite and hasAnyQuad both ask), so the boxed Integer the old
    // identity map handed back was dereferenced per probe.
    // Reference2IntOpenHashMap keys by identity exactly as IdentityHashMap did; the
    // -1 default return separates "absent" from a stored 0 (a quad-less, unanimated
    // model), since scanDetectorBits only ever returns bits 0..3.
    private final Reference2IntOpenHashMap<IBakedModel> detectorCache = new Reference2IntOpenHashMap<>(64);
    private final GuiItemBakeCache.LookupResult lookupResult = new GuiItemBakeCache.LookupResult();

    private int lastPackIdentity;
    private boolean packIdentityPrimed;
    private long frameCounter;

    // Active in-flight bake state (render-thread confined; guards against nested renderItemModelIntoGUI).
    private int nestingDepth;
    private int activeBakeSlot = UNUSED_SLOT;
    private float activeBakeU0;
    private float activeBakeV0;
    private float activeBakeU1;
    private float activeBakeV1;

    GuiItemBakeController(RuntimeBridge bridge) {
        this.bridge = bridge;
        this.detectorCache.defaultReturnValue(-1);
    }

    /** Clears model-info memo and invalidates all baked cells on resource reload. */
    public void onResourceReload() {
        // A reload may land mid-bake; close its seat redirect and release the slot before the
        // generation bump clears the cache, so no half-drawn cell outlives the reload.
        abortActiveBake();
        this.modelInfoCache.clear();
        this.detectorCache.clear();
        this.bridge.invalidateAll();
    }

    /**
     * Whether any quad of {@code model} uses an animated sprite. This is deliberately
     * separate from bake eligibility: a tinted or light-carrying model is ineligible for
     * the bake cache, but its animated sprite still has to live-exclude the HUD hotbar
     * (#2844 seat 1). Memoized by model identity until resource reload, so actual item
     * draws pay one identity lookup after the first draw of a model. A model whose quad
     * query throws answers false for this draw and is not memoized.
     */
    public boolean hasAnimatedSprite(IBakedModel model) {
        if (model == null) {
            return false;
        }
        try {
            return (detectorBits(model) & DETECTOR_ANIMATED) != 0;
        } catch (RuntimeException error) {
            return false;
        }
    }

    /**
     * Whether {@code model} returns any quad at all, from the same identity-memoized
     * scan as {@link #hasAnimatedSprite}. The HUD detector needs it because vanilla
     * {@code RenderItem.renderEffect} draws the enchantment foil by re-rendering the
     * model's quads: a quad-less model draws no foil however enchanted the stack is.
     * A model whose quad query throws answers true (unknown: assume foil is drawn,
     * the safe live direction) and is not memoized.
     */
    public boolean hasAnyQuad(IBakedModel model) {
        if (model == null) {
            return false;
        }
        try {
            return (detectorBits(model) & DETECTOR_HAS_QUAD) != 0;
        } catch (RuntimeException error) {
            return true;
        }
    }

    private int detectorBits(IBakedModel model) {
        int cached = this.detectorCache.getInt(model);
        if (cached >= 0) {
            return cached;
        }
        int bits = scanDetectorBits(model);
        if (this.detectorCache.size() >= MODEL_INFO_CAP) {
            this.detectorCache.clear();
        }
        this.detectorCache.put(model, bits);
        return bits;
    }

    static int scanDetectorBits(IBakedModel model) {
        int bits = 0;
        for (int i = 0; i < 7; i++) {
            EnumFacing face = i < FACINGS.length ? FACINGS[i] : null;
            List<BakedQuad> quads = model.getQuads((IBlockState) null, face, 0L);
            if (quads == null) {
                continue;
            }
            for (BakedQuad quad : quads) {
                if (quad == null) {
                    continue;
                }
                bits |= DETECTOR_HAS_QUAD;
                TextureAtlasSprite sprite = quad.getSprite();
                if (sprite != null && sprite.hasAnimationMetadata()) {
                    return bits | DETECTOR_ANIMATED;
                }
            }
        }
        return bits;
    }

    /**
     * Production HEAD hook for {@code RenderItem.renderItemModelIntoGUI} ({@code func_191962_a}).
     *
     * @return {@code true} when the baked cell was blitted and the caller should cancel the vanilla draw
     */
    public boolean onRenderItemModelIntoGuiHead(ItemStack stack, int x, int y, IBakedModel model) {
        if (!this.bridge.isActive()) {
            return false;
        }
        Minecraft mc = Minecraft.getMinecraft();
        int guiScale = mc != null ? new ScaledResolution(mc).getScaleFactor() : 1;
        int packIdentity = System.identityHashCode(ShaderPackAccess.activePackDirectives());
        return beginGuiItem(stack, model, x, y, guiScale, packIdentity,
                OpenGlHelper.lastBrightnessX, OpenGlHelper.lastBrightnessY);
    }

    /** Production RETURN hook for {@code RenderItem.renderItemModelIntoGUI} ({@code func_191962_a}). */
    public void onRenderItemModelIntoGuiReturn(int x, int y) {
        if (this.nestingDepth <= 0) {
            return;
        }
        endGuiItem(x, y);
    }

    /**
     * Device-free core entry for HEAD: evaluates exclusions, shader-pack invalidation, animation
     * phase, and cache lookup; blits on HIT or opens cell redirect on MISS.
     *
     * @return {@code true} on HIT (caller cancels vanilla draw); {@code false} on MISS/BYPASS
     */
    boolean beginGuiItem(ItemStack stack, IBakedModel model, int x, int y,
                         int guiScale, int packIdentity, float brightnessX, float brightnessY) {
        if (!this.bridge.isActive()) {
            return false;
        }
        GuiItemBakeCache cache = this.bridge.cacheOrNull();
        GuiItemBakeRuntime.BakeSeat seat = this.bridge.seat();
        if (cache == null || seat == null) {
            return false;
        }

        // Guard nested renderItemModelIntoGUI calls (e.g. a mod rendering an inner item icon while
        // an outer cell bake is already redirected): let the inner draw run live without touching
        // the outer bake slot.
        if (this.nestingDepth > 0) {
            this.nestingDepth++;
            cache.recordBypass();
            return false;
        }

        if (!this.packIdentityPrimed) {
            this.lastPackIdentity = packIdentity;
            this.packIdentityPrimed = true;
        } else if (this.lastPackIdentity != packIdentity) {
            this.lastPackIdentity = packIdentity;
            this.bridge.invalidateAll();
        }

        if (stack == null || stack.isEmpty() || model == null
                || model.isBuiltInRenderer() || stack.hasEffect()) {
            cache.recordBypass();
            return false;
        }

        ModelInfo info = inspectModel(model);
        if (!info.eligible) {
            cache.recordBypass();
            return false;
        }

        int animationPhase = computeAnimationPhase(info.animatedSprites);
        int lightKey = quantizeLightKey(brightnessX, brightnessY, model.isGui3d());
        int clampedScale = Math.max(1, guiScale);

        cache.lookup(model, -1, animationPhase, clampedScale, lightKey, ++this.frameCounter, this.lookupResult);
        if (this.lookupResult.atlasCleared) {
            seat.clearAtlas();
        }

        if (this.lookupResult.outcome == GuiItemBakeCache.LookupOutcome.HIT) {
            markAnimatedSpritesActive(info.animatedSprites);
            seat.blitBakedCell(this.lookupResult.slotIndex,
                    this.lookupResult.u0, this.lookupResult.v0,
                    this.lookupResult.u1, this.lookupResult.v1,
                    x, y, GUI_ITEM_SIZE, GUI_ITEM_SIZE);
            return true;
        }

        if (this.lookupResult.outcome == GuiItemBakeCache.LookupOutcome.BYPASS) {
            return false;
        }

        int cellPixels = GUI_ITEM_SIZE * clampedScale;
        if (!seat.beginBakeCell(this.lookupResult.slotIndex, cellPixels)) {
            cache.abortBake(this.lookupResult.slotIndex);
            return false;
        }

        this.nestingDepth = 1;
        this.activeBakeSlot = this.lookupResult.slotIndex;
        this.activeBakeU0 = this.lookupResult.u0;
        this.activeBakeV0 = this.lookupResult.v0;
        this.activeBakeU1 = this.lookupResult.u1;
        this.activeBakeV1 = this.lookupResult.v1;
        return false;
    }

    /** Device-free core entry for RETURN: closes cell redirect, commits baked cell, and blits it. */
    void endGuiItem(int x, int y) {
        if (this.nestingDepth <= 0) {
            return;
        }
        this.nestingDepth--;
        if (this.nestingDepth > 0) {
            return;
        }
        int slot = this.activeBakeSlot;
        this.activeBakeSlot = UNUSED_SLOT;
        if (slot == UNUSED_SLOT) {
            return;
        }
        GuiItemBakeCache cache = this.bridge.cacheOrNull();
        GuiItemBakeRuntime.BakeSeat seat = this.bridge.seat();
        if (seat != null) {
            seat.endBakeCell(slot);
        }
        if (cache != null) {
            cache.commitBaked(slot);
        }
        if (seat != null) {
            seat.blitBakedCell(slot, this.activeBakeU0, this.activeBakeV0,
                    this.activeBakeU1, this.activeBakeV1, x, y, GUI_ITEM_SIZE, GUI_ITEM_SIZE);
        }
    }

    /**
     * Aborts an in-flight bake if an exception escaped before RETURN. Closes the seat redirect
     * first and releases the cache slot so a half-drawn cell can never be presented.
     */
    public void abortActiveBake() {
        int slot = this.activeBakeSlot;
        this.activeBakeSlot = UNUSED_SLOT;
        this.nestingDepth = 0;
        if (slot == UNUSED_SLOT) {
            return;
        }
        GuiItemBakeRuntime.BakeSeat seat = this.bridge.seat();
        if (seat != null) {
            seat.endBakeCell(slot);
        }
        GuiItemBakeCache cache = this.bridge.cacheOrNull();
        if (cache != null) {
            cache.abortBake(slot);
        }
    }

    static int computeAnimationPhase(TextureAtlasSprite[] animatedSprites) {
        if (animatedSprites.length == 0) {
            return 0;
        }
        int hash = 1;
        for (TextureAtlasSprite sprite : animatedSprites) {
            int gen = (sprite instanceof SpriteExtension ext) ? ext.facet$animationGeneration() : 0;
            hash = 31 * hash + gen;
        }
        return hash;
    }

    static void markAnimatedSpritesActive(TextureAtlasSprite[] animatedSprites) {
        for (TextureAtlasSprite sprite : animatedSprites) {
            SpriteUtil.markSpriteActive(sprite);
        }
    }

    static int quantizeLightKey(float brightnessX, float brightnessY, boolean gui3d) {
        int bx = Math.round(brightnessX);
        int by = Math.round(brightnessY);
        return ((bx & 0xFFFF) << 16) ^ ((by & 0x7FFF) << 1) ^ (gui3d ? 1 : 0);
    }

    private ModelInfo inspectModel(IBakedModel model) {
        ModelInfo cached = this.modelInfoCache.get(model);
        if (cached != null) {
            return cached;
        }
        if (this.modelInfoCache.size() >= MODEL_INFO_CAP) {
            this.modelInfoCache.clear();
        }
        ModelInfo computed = analyzeModel(model);
        this.modelInfoCache.put(model, computed);
        return computed;
    }

    private static ModelInfo analyzeModel(IBakedModel model) {
        VertexFormat itemFormat = DefaultVertexFormats.ITEM;
        int quadCount = 0;
        List<TextureAtlasSprite> animated = null;
        for (int i = 0; i < 7; i++) {
            EnumFacing face = i < FACINGS.length ? FACINGS[i] : null;
            List<BakedQuad> quads = model.getQuads((IBlockState) null, face, 0L);
            if (quads == null || quads.isEmpty()) {
                continue;
            }
            for (BakedQuad quad : quads) {
                if (quad == null) {
                    continue;
                }
                quadCount++;
                // Stack-tinted quads vary per ItemStack NBT/meta beyond model identity.
                if (quad.hasTintIndex()) {
                    return ModelInfo.INELIGIBLE;
                }
                // Non-ITEM quads carrying their own lightmap UV element bypass to Forge's lit path.
                if (quad.getFormat() != itemFormat && quadHasLightElement(quad)) {
                    return ModelInfo.INELIGIBLE;
                }
                TextureAtlasSprite sprite = quad.getSprite();
                if (sprite != null && sprite.hasAnimationMetadata()) {
                    if (animated == null) {
                        animated = new ArrayList<>(2);
                    }
                    if (!containsIdentity(animated, sprite)) {
                        animated.add(sprite);
                    }
                }
            }
        }
        if (quadCount == 0) {
            return ModelInfo.INELIGIBLE;
        }
        TextureAtlasSprite[] sprites = animated == null
                ? NO_ANIMATED_SPRITES
                : animated.toArray(new TextureAtlasSprite[0]);
        return new ModelInfo(true, sprites);
    }

    private static boolean containsIdentity(List<TextureAtlasSprite> list, TextureAtlasSprite target) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == target) {
                return true;
            }
        }
        return false;
    }

    private static boolean quadHasLightElement(BakedQuad quad) {
        try {
            return quad.getFormat().hasUvOffset(1);
        } catch (RuntimeException error) {
            return true;
        }
    }

    private static final class ModelInfo {
        static final ModelInfo INELIGIBLE = new ModelInfo(false, NO_ANIMATED_SPRITES);

        final boolean eligible;
        final TextureAtlasSprite[] animatedSprites;

        ModelInfo(boolean eligible, TextureAtlasSprite[] animatedSprites) {
            this.eligible = eligible;
            this.animatedSprites = animatedSprites;
        }
    }
}
