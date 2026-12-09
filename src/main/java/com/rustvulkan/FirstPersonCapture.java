package com.rustvulkan;

import java.util.ArrayList;
import java.util.List;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlState;
import com.rustvulkan.mixin.RenderPlayerAccessor;

import org.apache.commons.lang3.tuple.Pair;

import net.minecraft.client.Minecraft;
import net.minecraft.client.entity.AbstractClientPlayer;
import net.minecraft.client.model.ModelPlayer;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.renderer.block.model.IBakedModel;
import net.minecraft.client.renderer.block.model.ItemCameraTransforms;
import net.minecraft.client.renderer.entity.Render;
import net.minecraft.client.renderer.entity.RenderPlayer;
import net.minecraft.client.renderer.texture.TextureMap;
import net.minecraft.item.EnumAction;
import net.minecraft.item.ItemMap;
import net.minecraft.item.ItemStack;
import net.minecraft.util.EnumHand;
import net.minecraft.util.EnumHandSide;
import net.minecraft.util.math.BlockPos;

/** Native first-person hands. Per rendered hand (after Forge's
 * RenderSpecificHandEvent), sends the hand's game state as one
 * {@code TAG_FIRST_PERSON} record plus the arm or item pose; Rust runs vanilla's
 * per-hand transform chain and draws it in its hand pass. Anything not covered
 * returns false and keeps vanilla's per-hand body: maps, built-in/TEISR items,
 * enchant glint, custom player renderers, models that can't export. */
public final class FirstPersonCapture {
    private static final int KIND_ARM = 1;
    private static final int KIND_ITEM = 2;
    private static final int ARM_FLAGS = 2 | 4 | 8 | 16 | 32; // depth test/write, blend, lighting, alpha test; no cull
    private static final int ITEM_FLAGS = ARM_FLAGS | 1;
    private static final int[] BLEND = {770, 771, 1, 0, 32774, 32774};
    private static final float[] IDENTITY = JavaModelCapture.translation(0, 0, 0);
    private static float fov = 70;

    private FirstPersonCapture() {
    }

    /** {@code getFOVModifier(partialTicks, false)} — renderHand's projection FOV. */
    public static void fov(float value) {
        fov = value;
    }

    private static int openSlot = -1;

    /** The hand (0 main, 1 off) whose vanilla body is running for the Java
     * renderer, or -1. */
    static int openSlot() {
        return openSlot;
    }

    /** {@code renderHand} returned: no hand body is running. */
    static void handClosed() {
        openSlot = -1;
    }

    public static boolean hand(AbstractClientPlayer player, float partialTicks, EnumHand hand, float swing,
            ItemStack stack, float equip) {
        openSlot = -1;
        FeedBuffer feed = EntityCapture.feed();
        Minecraft mc = Minecraft.getMinecraft();
        if (feed == null || !EntityCapture.frameOpen() || !JavaModelCapture.replaceEnabled()
                || !(fov > 0 && fov < 180) || mc.world == null) {
            return false;
        }
        boolean main = hand == EnumHand.MAIN_HAND;
        EnumHandSide side = main ? player.getPrimaryHand() : player.getPrimaryHand().opposite();
        boolean right = side == EnumHandSide.RIGHT;
        int slot = main ? 0 : 1;
        int light = mc.world.getCombinedLight(new BlockPos(player.posX, player.posY + player.getEyeHeight(), player.posZ), 0);
        float[] lightmap = {light & 65535, light >>> 16};
        try {
            if (stack.isEmpty()) {
                return main && !player.isInvisible() && arm(feed, mc, player, slot, right, swing, equip, lightmap);
            }
            if (JavaGpuProbe.active()) {
                // The Java renderer lets vanilla's per-hand body run: every
                // transform (swing, equip, eating, bow draw, blocking, a mod's
                // RenderSpecificHandEvent) lands in the GL modelview, and the
                // item model is drawn from it when RenderItem.renderModel is
                // reached (JavaModelCapture.handFlat). The hand-rebuilt chain
                // below drew some items at the wrong size.
                openSlot = slot;
                JavaFirstPerson.captureRaw(slot, right, GlState.projection());
                return false;
            }
            return !(stack.getItem() instanceof ItemMap)
                    && item(feed, mc, player, partialTicks, hand, slot, right, swing, stack, equip, lightmap);
        } catch (IllegalArgumentException unsupported) {
            if (!warned) {
                warned = true;
                RustVulkanMod.LOGGER.warn("Native first-person hand rejected, vanilla keeps it: {}", unsupported.getMessage());
            }
            return false;
        }
    }
    private static boolean warned;
    private static boolean warnedArm;
    private static boolean warnedNodes;
    private static boolean warnedRoot;

    /** {@code RenderPlayer.renderRightArm}'s posing, read as part transforms. */
    private static boolean arm(FeedBuffer feed, Minecraft mc, AbstractClientPlayer player, int slot, boolean right,
            float swing, float equip, float[] lightmap) {
        Render<AbstractClientPlayer> render = mc.getRenderManager().getEntityRenderObject(player);
        if (render == null || render.getClass() != RenderPlayer.class) {
            if (!warnedArm) {
                warnedArm = true;
                RustVulkanMod.LOGGER.warn("first-person arm bail: renderer {}", render == null ? "null" : render.getClass().getName());
            }
            return false;
        }
        RenderPlayer renderer = (RenderPlayer) render;
        ModelPlayer model = renderer.getMainModel();
        EntityModels.Binding binding = EntityModels.register(model, JavaModelCapture.roots(model));
        if (binding == null) {
            if (!warnedArm) {
                warnedArm = true;
                RustVulkanMod.LOGGER.warn("first-person arm bail: model not registered");
            }
            return false;
        }
        ((RenderPlayerAccessor) renderer).rvSetModelVisibilities(player);
        model.swingProgress = 0.0F;
        model.isSneak = false;
        model.setRotationAngles(0, 0, 0, 0, 0, 0.0625F, player);
        ModelRenderer arm = right ? model.bipedRightArm : model.bipedLeftArm;
        ModelRenderer wear = right ? model.bipedRightArmwear : model.bipedLeftArmwear;
        arm.rotateAngleX = 0.0F;
        wear.rotateAngleX = 0.0F;
        Integer armNode = binding.index().get(arm);
        Integer wearNode = binding.index().get(wear);
        if (armNode == null || wearNode == null) {
            if (!warnedNodes) {
                warnedNodes = true;
                RustVulkanMod.LOGGER.warn("first-person arm bail: arm node {} wear node {}", armNode, wearNode);
            }
            return false;
        }
        List<EntityModels.Transform> parts = hidden(binding.index().size());
        parts.set(armNode, EntityModels.Transform.snapshot(arm));
        parts.set(wearNode, EntityModels.Transform.snapshot(wear));
        mc.getTextureManager().bindTexture(player.getLocationSkin());
        EntityModels.Material material = material(EntityTextures.capture(), new float[] {1, 1, 1, 1}, lightmap, ARM_FLAGS);
        writeHand(feed, slot, KIND_ARM, right, swing, equip, 0, 0, 0);
        return EntityModels.framePose(binding.model(), -1 - slot, 0, 0, 0, IDENTITY, material, parts);
    }

    /** {@code RenderItem.renderItemModel} for a baked model: the model's
     * first-person display transform (Forge perspective, left-hand mirrored)
     * then {@code translate(-0.5)}, one flat pose per tint group. */
    private static boolean item(FeedBuffer feed, Minecraft mc, AbstractClientPlayer player, float partialTicks,
            EnumHand hand, int slot, boolean right, float swing, ItemStack stack, float equip, float[] lightmap) {
        IBakedModel model = mc.getRenderItem().getItemModelWithOverrides(stack, mc.world, player);
        if (model.isBuiltInRenderer()) {
            return false;
        }
        Pair<? extends IBakedModel, javax.vecmath.Matrix4f> perspective = model.handlePerspective(right
                ? ItemCameraTransforms.TransformType.FIRST_PERSON_RIGHT_HAND
                : ItemCameraTransforms.TransformType.FIRST_PERSON_LEFT_HAND);
        IBakedModel shown = perspective.getLeft();
        if (shown == null || shown.isBuiltInRenderer()) {
            return false;
        }
        ItemModels.Registered registered = ItemModels.register(shown, null);
        if (registered == null) {
            return false;
        }
        int using = 0;
        float useTicks = 0;
        float maxUse = 0;
        if (player.isHandActive() && player.getItemInUseCount() > 0 && player.getActiveHand() == hand) {
            EnumAction action = stack.getItemUseAction();
            using = action.ordinal() + 1;
            useTicks = player.getItemInUseCount() - partialTicks + 1.0F;
            maxUse = stack.getMaxItemUseDuration();
            if ((action == EnumAction.EAT || action == EnumAction.DRINK) && maxUse <= 0) {
                return false;
            }
        }
        float[] root = JavaModelCapture.mul(display(perspective.getRight(), !right), JavaModelCapture.translation(-0.5F, -0.5F, -0.5F));
        mc.getTextureManager().bindTexture(TextureMap.LOCATION_BLOCKS_TEXTURE);
        // renderItemModel draws with setBlurMipmap(false, false): nearest, no
        // mipmaps — keep only the atlas's wrap bits.
        EntityTextures.Binding atlas = EntityTextures.capture();
        EntityTextures.Binding bound = new EntityTextures.Binding(atlas.texture(), atlas.sampler() & (15 << 2));
        int[] tints = registered.tints();
        writeHand(feed, slot, KIND_ITEM, right, swing, equip, using, useTicks, maxUse);
        for (int i = 0; i < tints.length; i++) {
            int tint = tints[i] < 0 ? -1 : mc.getItemColors().colorMultiplier(stack, tints[i]);
            float[] color = tint < 0 ? new float[] {1, 1, 1, 1}
                    : new float[] {(tint >> 16 & 255) / 255.0F, (tint >> 8 & 255) / 255.0F, (tint & 255) / 255.0F, 1.0F};
            List<EntityModels.Transform> parts = new ArrayList<>(tints.length);
            for (int n = 0; n < tints.length; n++) {
                parts.add(n == i ? EntityModels.Transform.identity() : EntityModels.Transform.hidden());
            }
            if (!EntityModels.framePose(registered.id(), -1 - slot, 0, 0, 0, root,
                    material(bound, color, lightmap, ITEM_FLAGS), parts)) {
                return false;
            }
        }
        if (stack.hasEffect() && !glint(mc, registered, slot, root)) {
            return false;
        }
        return true;
    }

    /** Vanilla's renderEffect for the hand: two depth-equal additive redraws
     * of the whole model in the glint texture under its animated texture
     * matrices. The entity pipeline already keys blend/depth variants and
     * per-draw texture matrices from the material, same as the world glint. */
    private static final net.minecraft.util.ResourceLocation GLINT_RES =
            new net.minecraft.util.ResourceLocation("textures/misc/enchanted_item_glint.png");
    private static final int GLINT_FLAGS = 1 | 2 | 8 | 32; // cull, depth test, blend, alpha test — no depth write, no lighting

    private static boolean glint(Minecraft mc, ItemModels.Registered registered, int slot, float[] root) {
        mc.getTextureManager().bindTexture(GLINT_RES);
        EntityTextures.Binding glintTex = EntityTextures.capture();
        int packed = -8372020;
        float[] color = {(packed >> 16 & 255) / 255.0F, (packed >> 8 & 255) / 255.0F, (packed & 255) / 255.0F,
                (packed >> 24 & 255) / 255.0F};
        float[] lightmap = {240, 240};
        long time = Minecraft.getSystemTime();
        List<EntityModels.Transform> parts = new ArrayList<>();
        for (int n = 0; n < registered.tints().length; n++) {
            parts.add(EntityModels.Transform.identity());
        }
        for (int sweep = 0; sweep < 2; sweep++) {
            float f = sweep == 0 ? (time % 3000L) / 3000.0F / 8.0F : -((time % 4873L) / 4873.0F / 8.0F);
            float degrees = sweep == 0 ? -50.0F : 10.0F;
            float[] tex = scaleMatrix(8.0F);
            tex = JavaModelCapture.mul(tex, JavaModelCapture.translation(f, 0, 0));
            tex = JavaModelCapture.mul(tex, rotateZ(degrees));
            EntityModels.Material material = new EntityModels.Material(glintTex.texture(), glintTex.sampler(),
                    color, lightmap, GLINT_FLAGS, 514, new int[] {768, 1, 768, 1, 32774, 32774}, 516, 0.1F,
                    new float[4], new float[4], tex);
            if (!EntityModels.framePose(registered.id(), -1 - slot, 0, 0, 0, root, material, parts)) {
                return false;
            }
        }
        return true;
    }

    private static float[] scaleMatrix(float s) {
        float[] m = IDENTITY.clone();
        m[0] = m[5] = m[10] = s;
        return m;
    }

    /** Column-major rotation about Z, matching GlStateManager.rotate semantics. */
    private static float[] rotateZ(float degrees) {
        float[] m = IDENTITY.clone();
        float rad = degrees * 0.017453292F;
        float cos = (float) Math.cos(rad);
        float sin = (float) Math.sin(rad);
        m[0] = cos;
        m[1] = sin;
        m[4] = -sin;
        m[5] = cos;
        return m;
    }

    /** Forge's {@code handleCameraTransforms} matrix, column-major; the left
     * hand mirrors it across X on both sides. Identity when the model has none. */
    private static float[] display(javax.vecmath.Matrix4f matrix, boolean leftHanded) {
        if (matrix == null) {
            return IDENTITY.clone();
        }
        float[] out = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                float v = matrix.getElement(r, c);
                out[c * 4 + r] = leftHanded && (r == 0) != (c == 0) ? -v : v;
            }
        }
        return out;
    }

    private static List<EntityModels.Transform> hidden(int count) {
        List<EntityModels.Transform> parts = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            parts.add(EntityModels.Transform.hidden());
        }
        return parts;
    }

    private static EntityModels.Material material(EntityTextures.Binding bound, float[] color, float[] lightmap, int flags) {
        return new EntityModels.Material(bound.texture(), bound.sampler(), color, lightmap, flags, 515, BLEND,
                516, 0.1F, new float[4], new float[4], IDENTITY.clone());
    }

    /** One hand's game state; the base is the modelview vanilla set up before
     * the hand (hurt tilt, view bob, arm lag). */
    private static void writeHand(FeedBuffer feed, int slot, int kind, boolean right, float swing, float equip,
            int using, float useTicks, float maxUse) {
        feed.begin(FeedBuffer.TAG_FIRST_PERSON, 104).putInt(slot).putInt(kind).putInt(right ? 1 : 0)
                .putInt(Float.floatToRawIntBits(swing)).putInt(Float.floatToRawIntBits(equip)).putInt(using)
                .putInt(Float.floatToRawIntBits(useTicks)).putInt(Float.floatToRawIntBits(maxUse))
                .putInt(Float.floatToRawIntBits(fov));
        float[] mv = GlState.modelview();
        for (float v : mv) {
            feed.putInt(Float.floatToRawIntBits(v));
        }
        // The projection is the hand's own at this point (renderHand set it up):
        // capture it rather than redoing gluPerspective's near/far math.
        JavaFirstPerson.capture(slot, kind, right, swing, equip, using, useTicks, maxUse, mv, GlState.projection());
    }
}
