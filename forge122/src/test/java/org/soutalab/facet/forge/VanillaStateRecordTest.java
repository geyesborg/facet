package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A mod that saves the drawing state from {@code GlStateManager}'s fields and writes it back must get back
 * the state that was in force. The hooks themselves are executed; nothing here reads source text.
 */
class VanillaStateRecordTest {
    private static final String HOOKS = "org.soutalab.facet.forge.mixin.core.GlStateManagerMixin";
    private static final String FOG_HOOKS = "org.soutalab.facet.forge.mixin.core.GlStateManagerFogMixin";
    private static final int GL_GREATER = 516;
    private static final int GL_ALWAYS = 519;
    private static final int GL_SRC_ALPHA = 770;
    private static final int GL_ONE_MINUS_SRC_ALPHA = 771;
    private static final int GL_TEXTURE0 = 0x84C0;

    /** Runs one hook the way the merged {@code GlStateManager} does, and requires that it consumed the call. */
    private static void call(String owner, String hook, Object... args) {
        try {
            for (Method method : Class.forName(owner).getDeclaredMethods()) {
                if (method.getName().equals(hook) && method.getParameterCount() == args.length + 1) {
                    CallbackInfo info = new CallbackInfo(hook, true);
                    Object[] all = java.util.Arrays.copyOf(args, args.length + 1);
                    all[args.length] = info;
                    method.setAccessible(true);
                    method.invoke(null, all);
                    assertTrue(info.isCancelled(), hook + " must cancel the vanilla body");
                    return;
                }
            }
        } catch (ReflectiveOperationException e) {
            throw new AssertionError(hook, e);
        }
        throw new AssertionError("no hook " + hook);
    }

    private static void state(String hook, Object... args) {
        call(HOOKS, hook, args);
    }

    @BeforeEach
    @AfterEach
    void startValues() {
        state("facet$setActiveTexture", GL_TEXTURE0);
        state("facet$disableAlpha");
        state("facet$alphaFunc", GL_ALWAYS, 0.0f);
        state("facet$disableBlend");
        state("facet$tryBlendFuncSeparateInt", 1, 0, 1, 0);
        state("facet$disableCull");
        state("facet$cullFace", 1029);
        state("facet$enableDepth");
        state("facet$depthMask", true);
        state("facet$depthFunc", 513);
        state("facet$disableLighting");
        state("facet$shadeModel", 7425);
        state("facet$color", 1.0f, 1.0f, 1.0f, 1.0f);
        state("facet$colorMask", true, true, true, true);
        state("facet$enableTexture2d");
        state("facet$bindTexture", 0);
    }

    @Test
    void savingAndRestoringAroundACustomItemKeepsTheStateInForce() {
        // What a menu has set when it draws an item: cut out clear pixels, blend, cull.
        state("facet$enableAlpha");
        state("facet$alphaFunc", GL_GREATER, 0.1f);
        state("facet$enableBlend");
        state("facet$tryBlendFuncSeparateInt", GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA, 1, 0);
        state("facet$enableCull");
        state("facet$enableLighting");

        // CodeChickenLib's GlStateTracker.pushState, field for field.
        boolean alpha = GlStateManager.alphaState.alphaTest.currentState;
        int alphaFunc = GlStateManager.alphaState.func;
        float alphaRef = GlStateManager.alphaState.ref;
        boolean blend = GlStateManager.blendState.blend.currentState;
        int src = GlStateManager.blendState.srcFactor;
        int dst = GlStateManager.blendState.dstFactor;
        boolean depth = GlStateManager.depthState.depthTest.currentState;
        boolean cull = GlStateManager.cullState.cullFace.currentState;
        int cullMode = GlStateManager.cullState.mode;
        boolean lighting = GlStateManager.lightingState.currentState;

        // The item draws a glow: other blending, no culling, no lighting.
        state("facet$blendFunc", GL_SRC_ALPHA, 1);
        state("facet$disableCull");
        state("facet$disableLighting");

        // GlStateTracker.popState.
        state(alpha ? "facet$enableAlpha" : "facet$disableAlpha");
        state("facet$alphaFunc", alphaFunc, alphaRef);
        state(blend ? "facet$enableBlend" : "facet$disableBlend");
        state("facet$blendFunc", src, dst);
        state(depth ? "facet$enableDepth" : "facet$disableDepth");
        state(cull ? "facet$enableCull" : "facet$disableCull");
        state("facet$cullFace", cullMode);
        state(lighting ? "facet$enableLighting" : "facet$disableLighting");

        RenderStateTable table = RenderStateTable.current();
        assertTrue(table.alphaTestEnabled());
        assertEquals(GL_GREATER, table.alphaFunc(), "text drawn after the item must still cut out its clear pixels");
        assertEquals(0.1f, table.alphaRef());
        assertTrue(table.blendEnabled());
        assertTrue(table.cullEnabled());
        assertTrue(table.lightingEnabled());
    }

    @Test
    void everyCancelledSetterLeavesTheFieldsAsVanillaWould() {
        state("facet$enableLight", 1);
        assertTrue(GlStateManager.lightState[1].currentState);
        state("facet$disableLight", 1);
        assertFalse(GlStateManager.lightState[1].currentState);
        state("facet$depthMask", false);
        assertFalse(GlStateManager.depthState.maskEnabled);
        state("facet$depthFunc", 515);
        assertEquals(515, GlStateManager.depthState.depthFunc);
        state("facet$disableDepth");
        assertFalse(GlStateManager.depthState.depthTest.currentState);
        state("facet$shadeModel", 7424);
        assertEquals(7424, GlStateManager.activeShadeModel);
        state("facet$color", 0.1f, 0.2f, 0.3f, 0.4f);
        assertEquals(0.1f, GlStateManager.colorState.red);
        assertEquals(0.4f, GlStateManager.colorState.alpha);
        state("facet$colorMask", true, false, true, false);
        assertTrue(GlStateManager.colorMaskState.red && GlStateManager.colorMaskState.blue);
        assertFalse(GlStateManager.colorMaskState.green || GlStateManager.colorMaskState.alpha);
        state("facet$tryBlendFuncSeparate", GlStateManager.SourceFactor.SRC_ALPHA,
                GlStateManager.DestFactor.ONE_MINUS_SRC_ALPHA, GlStateManager.SourceFactor.ONE,
                GlStateManager.DestFactor.ZERO);
        assertEquals(GL_SRC_ALPHA, GlStateManager.blendState.srcFactor);
        assertEquals(GL_ONE_MINUS_SRC_ALPHA, GlStateManager.blendState.dstFactor);
        state("facet$blendFunc", 1, 1);
        assertEquals(1, GlStateManager.blendState.dstFactor);
        assertEquals(0, GlStateManager.blendState.dstFactorAlpha, "the two-factor form leaves the alpha pair alone");
    }

    @Test
    void fogSettersAreRecorded() {
        call(FOG_HOOKS, "facetFog$enableFog");
        call(FOG_HOOKS, "facetFog$setFogMode", 9729);
        call(FOG_HOOKS, "facetFog$setFogDensity", 0.25f);
        call(FOG_HOOKS, "facetFog$setFogStart", 12.0f);
        call(FOG_HOOKS, "facetFog$setFogEnd", 34.0f);
        assertTrue(GlStateManager.fogState.fog.currentState);
        assertEquals(9729, GlStateManager.fogState.mode);
        assertEquals(0.25f, GlStateManager.fogState.density);
        assertEquals(12.0f, GlStateManager.fogState.start);
        assertEquals(34.0f, GlStateManager.fogState.end);
        call(FOG_HOOKS, "facetFog$disableFog");
        assertFalse(GlStateManager.fogState.fog.currentState);
    }

    @Test
    void textureStateLandsOnTheActiveUnit() {
        state("facet$bindTexture", 11);
        state("facet$setActiveTexture", GL_TEXTURE0 + 1);
        state("facet$bindTexture", 22);
        state("facet$disableTexture2d");
        assertEquals(11, GlStateManager.textureState[0].textureName);
        assertTrue(GlStateManager.textureState[0].texture2DState.currentState);
        assertEquals(22, GlStateManager.textureState[1].textureName);
        assertFalse(GlStateManager.textureState[1].texture2DState.currentState);
        // Facet's table has 16 units, vanilla's array 8: a higher unit has no slot and must not throw.
        state("facet$setActiveTexture", GL_TEXTURE0 + 12);
        state("facet$bindTexture", 33);
        state("facet$setActiveTexture", GL_TEXTURE0);
        assertEquals(11, GlStateManager.textureState[0].textureName);
    }
}
