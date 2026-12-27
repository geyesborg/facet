package org.soutalab.facet.forge;

import net.minecraft.client.renderer.GlStateManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.ImmediateFogState;
import org.soutalab.facet.vulkan.NativeRasterState;
import org.soutalab.facet.vulkan.NativeTextureBindings;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.lang.reflect.Array;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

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

    // Process-wide state the hooks write, captured before each test and put back after it, so
    // no other test in the same fork can observe this class's values (fog mode/density/start/end,
    // the table singleton, a texture name on unit 1, alpha ref, texture-2D enable, ...).
    private boolean alphaTest, blend, depthTest, depthMask, cull, lighting, fog;
    private int alphaFunc, srcFactor, dstFactor, srcFactorAlpha, dstFactorAlpha;
    private int depthFunc, cullMode, shadeModel, activeTextureUnit, fogMode;
    private float alphaRef, fogDensity, fogStart, fogEnd;
    private float red, green, blue, alpha;
    private boolean maskRed, maskGreen, maskBlue, maskAlpha;
    private boolean[] light;
    private int[] textureName;
    private boolean[] texture2d;
    // The whole Facet singletons the hooks write, field for field. RenderStateTable alone is
    // not enough: its fog write-through lands in ImmediateFogState (restoring the table by
    // direct field writes bypasses writeFogToOwner, so the fog owner would keep this class's
    // mode/density/start/end), and its cull/colour-mask setters delegate to NativeRasterState
    // (fields and version outside the table). startValues() only resets some of this to
    // defaults rather than to what was found. Snapshotting every instance field of all three
    // singletons (arrays cloned) and restoring them exactly is what keeps this class from
    // leaking into later tests in the same JVM, including fields added later. Direct field
    // writes move no dirty/version state and count as no fog feed.
    private Snapshot tableSnapshot;
    private Snapshot fogSnapshot;
    private Snapshot rasterSnapshot;
    private Snapshot bindingsSnapshot;
    private Snapshot mirrorSnapshot;
    private Snapshot registerSnapshot;
    // FacetFontGlyphCapture keeps its current colour in static fields, written by every
    // facet$color call in both modes; captured by name below, since the rest of that class
    // (capture windows, buffers, counters) is not written by these hooks.
    private float fontRed, fontGreen, fontBlue, fontAlpha;
    private int fontPackedColor;

    /**
     * Every instance field of one process-wide singleton, captured and put back exactly,
     * except named wiring fields. Listener/callback wiring is never snapshot state: in a
     * fresh JVM the raster snapshot would capture a null cull listener, the first hook would
     * initialize Lane2StateMirror and register its publishKey listener, and restoring the
     * captured null would detach it for the rest of the JVM, so later cull changes would
     * stop publishing the register key. Wiring fields are excluded by name and left as the
     * hooks found or made them. Final reference fields are likewise left alone (their
     * identity cannot change; a holder reached through one, such as the mirror's register,
     * gets its own snapshot), while final arrays and maps are restored in place.
     */
    private static final class Snapshot {
        private final Object owner;
        private final Field[] fields;
        private final Object[] values;

        private Snapshot(Object owner, String... wiringFields) {
            this.owner = owner;
            java.util.Set<String> wiring = new java.util.HashSet<>(java.util.Arrays.asList(wiringFields));
            java.util.List<Field> found = new java.util.ArrayList<>();
            for (Field field : owner.getClass().getDeclaredFields()) {
                if (!Modifier.isStatic(field.getModifiers()) && !wiring.contains(field.getName())) {
                    field.setAccessible(true);
                    found.add(field);
                }
            }
            fields = found.toArray(new Field[0]);
            values = new Object[fields.length];
            try {
                for (int i = 0; i < fields.length; i++) {
                    values[i] = copyOf(fields[i].get(owner));
                }
            } catch (IllegalAccessException e) {
                throw new AssertionError("capturing " + owner.getClass().getSimpleName(), e);
            }
        }

        /** Arrays are cloned deep (the mirror's projection stack is float[][]); maps by entry. */
        private static Object copyOf(Object value) {
            if (value == null) return null;
            if (value.getClass().isArray()) {
                int length = Array.getLength(value);
                Object copy = Array.newInstance(value.getClass().getComponentType(), length);
                for (int i = 0; i < length; i++) {
                    Array.set(copy, i, copyOf(Array.get(value, i)));
                }
                return copy;
            }
            if (value instanceof java.util.Map) {
                return new java.util.HashMap<>((java.util.Map<?, ?>) value);
            }
            return value;
        }

        private void restore() {
            try {
                for (int i = 0; i < fields.length; i++) {
                    Object value = values[i];
                    Object live = fields[i].get(owner);
                    if (value != null && value.getClass().isArray() && Modifier.isFinal(fields[i].getModifiers())) {
                        // Final arrays are restored in place, never swapped.
                        copyInto(value, live);
                    } else if (value instanceof java.util.Map && live instanceof java.util.Map) {
                        @SuppressWarnings("unchecked")
                        java.util.Map<Object, Object> liveMap = (java.util.Map<Object, Object>) live;
                        liveMap.clear();
                        liveMap.putAll((java.util.Map<?, ?>) value);
                    } else if (!Modifier.isFinal(fields[i].getModifiers())) {
                        fields[i].set(owner, value);
                    }
                    // A final non-array, non-map reference keeps its identity: writing the
                    // captured reference back could never restore its contents anyway.
                }
            } catch (IllegalAccessException e) {
                throw new AssertionError("restoring " + owner.getClass().getSimpleName(), e);
            }
        }

        private static void copyInto(Object from, Object into) {
            int length = Array.getLength(from);
            for (int i = 0; i < length; i++) {
                Object element = Array.get(from, i);
                if (element != null && element.getClass().isArray()) {
                    copyInto(element, Array.get(into, i));
                } else {
                    Array.set(into, i, element);
                }
            }
        }
    }

    private static Field fontField(String name) {
        try {
            Field field = Class.forName("org.soutalab.facet.impl.font.FacetFontGlyphCapture")
                    .getDeclaredField(name);
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException e) {
            throw new AssertionError("font capture field " + name, e);
        }
    }

    private void captureFontColor() {
        try {
            fontRed = fontField("colorRed").getFloat(null);
            fontGreen = fontField("colorGreen").getFloat(null);
            fontBlue = fontField("colorBlue").getFloat(null);
            fontAlpha = fontField("colorAlpha").getFloat(null);
            fontPackedColor = fontField("currentPackedColor").getInt(null);
        } catch (IllegalAccessException e) {
            throw new AssertionError("capturing font colour", e);
        }
    }

    private void restoreFontColor() {
        try {
            fontField("colorRed").setFloat(null, fontRed);
            fontField("colorGreen").setFloat(null, fontGreen);
            fontField("colorBlue").setFloat(null, fontBlue);
            fontField("colorAlpha").setFloat(null, fontAlpha);
            fontField("currentPackedColor").setInt(null, fontPackedColor);
        } catch (IllegalAccessException e) {
            throw new AssertionError("restoring font colour", e);
        }
    }

    @BeforeEach
    void setUp() {
        alphaTest = GlStateManager.alphaState.alphaTest.currentState;
        alphaFunc = GlStateManager.alphaState.func;
        alphaRef = GlStateManager.alphaState.ref;
        blend = GlStateManager.blendState.blend.currentState;
        srcFactor = GlStateManager.blendState.srcFactor;
        dstFactor = GlStateManager.blendState.dstFactor;
        srcFactorAlpha = GlStateManager.blendState.srcFactorAlpha;
        dstFactorAlpha = GlStateManager.blendState.dstFactorAlpha;
        depthTest = GlStateManager.depthState.depthTest.currentState;
        depthMask = GlStateManager.depthState.maskEnabled;
        depthFunc = GlStateManager.depthState.depthFunc;
        cull = GlStateManager.cullState.cullFace.currentState;
        cullMode = GlStateManager.cullState.mode;
        lighting = GlStateManager.lightingState.currentState;
        shadeModel = GlStateManager.activeShadeModel;
        red = GlStateManager.colorState.red;
        green = GlStateManager.colorState.green;
        blue = GlStateManager.colorState.blue;
        alpha = GlStateManager.colorState.alpha;
        maskRed = GlStateManager.colorMaskState.red;
        maskGreen = GlStateManager.colorMaskState.green;
        maskBlue = GlStateManager.colorMaskState.blue;
        maskAlpha = GlStateManager.colorMaskState.alpha;
        activeTextureUnit = GlStateManager.activeTextureUnit;
        light = new boolean[GlStateManager.lightState.length];
        for (int i = 0; i < light.length; i++) light[i] = GlStateManager.lightState[i].currentState;
        textureName = new int[GlStateManager.textureState.length];
        texture2d = new boolean[GlStateManager.textureState.length];
        for (int i = 0; i < textureName.length; i++) {
            textureName[i] = GlStateManager.textureState[i].textureName;
            texture2d[i] = GlStateManager.textureState[i].texture2DState.currentState;
        }
        fog = GlStateManager.fogState.fog.currentState;
        fogMode = GlStateManager.fogState.mode;
        fogDensity = GlStateManager.fogState.density;
        fogStart = GlStateManager.fogState.start;
        fogEnd = GlStateManager.fogState.end;
        tableSnapshot = new Snapshot(RenderStateTable.current());
        fogSnapshot = new Snapshot(ImmediateFogState.current());
        // beforeChange/cullChangeListener are wiring, not state: excluding them keeps a
        // listener registered during the test (Lane2StateMirror's publishKey) attached.
        rasterSnapshot = new Snapshot(NativeRasterState.current(), "beforeChange", "cullChangeListener");
        // facet$bindTexture writes the binding ledger in every mode and, through the
        // mirror, the register's bound texture id; the mirror's own setters publish the
        // register key. All three holders are process-wide, so all three are captured
        // (the register separately, since the mirror only holds it by final reference).
        bindingsSnapshot = new Snapshot(NativeTextureBindings.current());
        mirrorSnapshot = new Snapshot(Lane2StateMirror.current());
        registerSnapshot = new Snapshot(Lane2StateMirror.current().register());
        captureFontColor();
        startValues();
    }

    @AfterEach
    void tearDown() {
        // Reset Facet's table through the hooks first, then put the captured vanilla fields
        // and the whole Facet singletons back exactly as they were found. The singleton
        // restores write fields directly, so they move no dirty/version state and count as
        // no fog feed. The restore runs in finally: a hook assertion failing inside
        // startValues() must not leave this class's values in process-wide state.
        try {
            startValues();
        } finally {
            GlStateManager.alphaState.alphaTest.currentState = alphaTest;
            GlStateManager.alphaState.func = alphaFunc;
            GlStateManager.alphaState.ref = alphaRef;
            GlStateManager.blendState.blend.currentState = blend;
            GlStateManager.blendState.srcFactor = srcFactor;
            GlStateManager.blendState.dstFactor = dstFactor;
            GlStateManager.blendState.srcFactorAlpha = srcFactorAlpha;
            GlStateManager.blendState.dstFactorAlpha = dstFactorAlpha;
            GlStateManager.depthState.depthTest.currentState = depthTest;
            GlStateManager.depthState.maskEnabled = depthMask;
            GlStateManager.depthState.depthFunc = depthFunc;
            GlStateManager.cullState.cullFace.currentState = cull;
            GlStateManager.cullState.mode = cullMode;
            GlStateManager.lightingState.currentState = lighting;
            GlStateManager.activeShadeModel = shadeModel;
            GlStateManager.colorState.red = red;
            GlStateManager.colorState.green = green;
            GlStateManager.colorState.blue = blue;
            GlStateManager.colorState.alpha = alpha;
            GlStateManager.colorMaskState.red = maskRed;
            GlStateManager.colorMaskState.green = maskGreen;
            GlStateManager.colorMaskState.blue = maskBlue;
            GlStateManager.colorMaskState.alpha = maskAlpha;
            GlStateManager.activeTextureUnit = activeTextureUnit;
            for (int i = 0; i < light.length; i++) GlStateManager.lightState[i].currentState = light[i];
            for (int i = 0; i < textureName.length; i++) {
                GlStateManager.textureState[i].textureName = textureName[i];
                GlStateManager.textureState[i].texture2DState.currentState = texture2d[i];
            }
            GlStateManager.fogState.fog.currentState = fog;
            GlStateManager.fogState.mode = fogMode;
            GlStateManager.fogState.density = fogDensity;
            GlStateManager.fogState.start = fogStart;
            GlStateManager.fogState.end = fogEnd;
            tableSnapshot.restore();
            fogSnapshot.restore();
            rasterSnapshot.restore();
            bindingsSnapshot.restore();
            // Mirror before register: direct field writes publish nothing, and the
            // register restore then puts key and bound texture id back exactly.
            mirrorSnapshot.restore();
            registerSnapshot.restore();
            restoreFontColor();
        }
    }

    private void startValues() {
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
