package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.Callback;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.backend.DirectGlStateTracker;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.glcompat.capture.GlFunctionTable;
import org.soutalab.facet.glcompat.capture.GlTrampolines;
import org.soutalab.facet.glcompat.ffp.FragmentKey;
import org.soutalab.facet.glcompat.stacks.AlphaStateStack;
import org.soutalab.facet.glcompat.stacks.BooleanStateStack;
import org.soutalab.facet.glcompat.stacks.LightStateStack;
import org.soutalab.facet.glcompat.stacks.TextureBindingStack;
import org.soutalab.facet.glcompat.stacks.TextureUnitBooleanStateStack;
import org.soutalab.facet.glcompat.states.Color4;
import org.soutalab.facet.glcompat.states.FogState;
import org.soutalab.facet.glcompat.states.LightModelState;
import org.soutalab.facet.glcompat.states.LightState;
import org.soutalab.facet.glcompat.states.TextureUnitArray;
import org.soutalab.facet.vulkan.GlsmEnableState;
import org.soutalab.facet.vulkan.lane2.Lane2StateMirror;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;

/**
 * Contract for the raw alpha-test and raw {@code glAlphaFunc} state paths (issue #6616):
 * <ul>
 *   <li>raw capability enable/disable mirrors into GLSM's {@code alphaTest} alongside the Lane 2
 *       table and flat release record, so {@link FragmentKey#packFromState(long[])} reflects it;</li>
 *   <li>{@code GLSMDepthStencilAlpha.glAlphaFunc} preserves the GL comparison enum and the exact
 *       reference float, and the hint route forwards raw calls to it after backend/query writes;</li>
 *   <li>the direct capture route handles {@code glAlphaFunc} with its float-row signature, updates
 *       GLSM, Lane 2 and the query fallback, and never counts the call as an unimplemented no-op;</li>
 *   <li>{@link org.soutalab.facet.glcompat.backend.DirectGlStateTracker#syncFromRegister(LightStateRegister)}
 *       seeds GLSM's alpha test and comparison from {@link RenderStateTable}, bumping fragment
 *       generation only on change.</li>
 * </ul>
 */
class RawAlphaTestGlsmStateContractTest {

    private static final int GL_ALPHA_TEST = 0x0BC0;
    private static final int GL_ALPHA_TEST_FUNC = 0x0BC1;
    private static final int GL_ALPHA_TEST_REF = 0x0BC2;
    private static final int GL_NEVER = 0x0200;
    private static final int GL_LESS = 0x0201;
    private static final int GL_EQUAL = 0x0202;
    private static final int GL_LEQUAL = 0x0203;
    private static final int GL_GREATER = 0x0204;
    private static final int GL_NOTEQUAL = 0x0205;
    private static final int GL_GEQUAL = 0x0206;
    private static final int GL_ALWAYS = 0x0207;

    private boolean savedTableAlphaTest;
    private int savedTableAlphaFunc;
    private float savedTableAlphaRef;
    private boolean savedGlsmAlphaTest;
    private int savedGlsmAlphaFunc;
    private float savedGlsmAlphaRef;
    private boolean savedFlatAlphaTest;
    private GlsmSnapshot savedGlsm;

    @BeforeEach
    void snapshotAndResetAlphaState() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Lane2StateMirror.current().reset();
        this.savedGlsm = new GlsmSnapshot();
        RenderStateTable table = RenderStateTable.current();
        this.savedTableAlphaTest = table.alphaTestEnabled();
        this.savedTableAlphaFunc = table.alphaFunc();
        this.savedTableAlphaRef = table.alphaRef();
        BooleanStateStack alphaTest = GLStateManager.getAlphaTest();
        this.savedGlsmAlphaTest = alphaTest.isEnabled();
        AlphaStateStack alphaState = GLStateManager.getAlphaState();
        this.savedGlsmAlphaFunc = alphaState.getFunction();
        this.savedGlsmAlphaRef = alphaState.getReference();
        this.savedFlatAlphaTest = GlsmEnableState.current().enabled(GL_ALPHA_TEST);
        table.setAlphaTestEnabled(false);
        table.setAlphaFunc(GL_ALWAYS, 0.0f);
        if (alphaTest.isEnabled()) {
            alphaTest.setEnabled(false);
        }
        setGlsmAlphaFunc(GL_ALWAYS, 0.0f);
        GlsmEnableState.current().set(GL_ALPHA_TEST, false);
    }

    @AfterEach
    void restoreAlphaState() {
        RenderStateTable table = RenderStateTable.current();
        table.setAlphaTestEnabled(this.savedTableAlphaTest);
        table.setAlphaFunc(this.savedTableAlphaFunc, this.savedTableAlphaRef);
        BooleanStateStack alphaTest = GLStateManager.getAlphaTest();
        if (alphaTest.isEnabled() != this.savedGlsmAlphaTest) {
            alphaTest.setEnabled(this.savedGlsmAlphaTest);
        }
        setGlsmAlphaFunc(this.savedGlsmAlphaFunc, this.savedGlsmAlphaRef);
        if (GlsmEnableState.current().enabled(GL_ALPHA_TEST) != this.savedFlatAlphaTest) {
            GlsmEnableState.current().set(GL_ALPHA_TEST, this.savedFlatAlphaTest);
        }
        this.savedGlsm.restore();
        Lane2StateMirror.current().reset();
    }

    @Test
    void rawCapabilityEnableDisableUpdatesGlsmAndFragmentKey() {
        DirectGlCaptureEntry.setCapability(GL_ALPHA_TEST, true);
        assertTrue(GLStateManager.getAlphaTest().isEnabled(), "raw glEnable(GL_ALPHA_TEST) reaches GLSM");
        assertTrue(RenderStateTable.current().alphaTestEnabled(), "raw enable lands in the Lane 2 table");
        assertTrue(DirectGlCaptureEntry.sharedEnabled(GL_ALPHA_TEST), "query record stays consistent");
        FragmentKey enabled = fragmentKey();
        assertTrue(enabled.alphaTestEnabled(), "FragmentKey carries the GLSM enable bit");

        DirectGlCaptureEntry.setCapability(GL_ALPHA_TEST, false);
        assertFalse(GLStateManager.getAlphaTest().isEnabled(), "raw glDisable(GL_ALPHA_TEST) reaches GLSM");
        assertFalse(RenderStateTable.current().alphaTestEnabled(), "raw disable lands in the Lane 2 table");
        assertFalse(DirectGlCaptureEntry.sharedEnabled(GL_ALPHA_TEST), "query record stays consistent");
        assertFalse(fragmentKey().alphaTestEnabled(), "FragmentKey clears the GLSM enable bit");
    }

    @Test
    void glsmAlphaFuncMapsEveryComparisonAndPreservesReferencePrecision() {
        GLSMDepthStencilAlpha.enableAlphaTest();
        int[] functions = {GL_NEVER, GL_LESS, GL_EQUAL, GL_LEQUAL, GL_GREATER, GL_NOTEQUAL, GL_GEQUAL, GL_ALWAYS};
        for (int func : functions) {
            GLSMDepthStencilAlpha.glAlphaFunc(func, 0.5f);
            assertEquals(func, GLStateManager.getAlphaState().getFunction(),
                    "GLSM keeps the exact GL enum 0x" + Integer.toHexString(func));
            assertEquals(Float.floatToRawIntBits(0.5f),
                    Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()));
            FragmentKey key = fragmentKey();
            assertTrue(key.alphaTestEnabled());
            assertEquals(func, FragmentKey.decodeAlphaFunc(key.alphaTestFunc()),
                    "FragmentKey round-trips 0x" + Integer.toHexString(func));
        }

        GLSMDepthStencilAlpha.glAlphaFunc(GL_GREATER, 0.37f);
        assertEquals(Float.floatToRawIntBits(0.37f),
                Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()),
                "the reference float is not quantized or narrowed on its way into GLSM");

        GLSMDepthStencilAlpha.disableAlphaTest();
        assertFalse(fragmentKey().alphaTestEnabled());
        assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                "disabling the test leaves the comparison value in place");
        GLSMDepthStencilAlpha.enableAlphaTest();
        FragmentKey reEnabled = fragmentKey();
        assertTrue(reEnabled.alphaTestEnabled());
        assertEquals(GL_GREATER, FragmentKey.decodeAlphaFunc(reEnabled.alphaTestFunc()));
    }

    @Test
    void directRouterDispatchesGlAlphaFuncWithFloatReference() throws Exception {
        assertTrue(DirectGlCaptureEntry.isImplemented("glAlphaFunc"),
                "the routed SEM_NOOP row is implemented");
        GlFn row = DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get("glAlphaFunc"));
        assertArrayEquals(new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_FLOAT}, row.args,
                "the row declares the real (func, reference) signature so the float is marshalled");

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        LightStateRegister attachedRegister = DirectGlDispatcher.register();
        DirectGlDispatcher.attachRegister(null);
        try {
            DirectGlCaptureEntry.setCapability(GL_ALPHA_TEST, true);
            long before = DirectGlCaptureEntry.unimplementedNoopArrivals("glAlphaFunc");
            call(stub, "glAlphaFunc", GL_GREATER, Float.floatToRawIntBits(0.5f) & 0xFFFF_FFFFL);
            assertEquals(before, DirectGlCaptureEntry.unimplementedNoopArrivals("glAlphaFunc"),
                    "the routed call must not increment the unimplemented no-op counter");

            assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction());
            assertEquals(Float.floatToRawIntBits(0.5f),
                    Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()));
            assertEquals(GL_GREATER, RenderStateTable.current().alphaFunc());
            assertEquals(0.5f, RenderStateTable.current().alphaRef(), 0.0f);
            assertEquals(GL_GREATER, DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_FUNC),
                    "the query fallback records the dispatched comparison");
            assertEquals((int) (0.5f * (double) Integer.MAX_VALUE),
                    DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_REF),
                    "the integer GL_ALPHA_TEST_REF answer uses the color/ref fixed-point scale");
            FragmentKey key = fragmentKey();
            assertTrue(key.alphaTestEnabled());
            assertEquals(GL_GREATER, FragmentKey.decodeAlphaFunc(key.alphaTestFunc()));

            DirectGlCaptureEntry.setCapability(GL_ALPHA_TEST, false);
            assertFalse(GLStateManager.getAlphaTest().isEnabled());
            assertFalse(RenderStateTable.current().alphaTestEnabled());
            assertFalse(fragmentKey().alphaTestEnabled());
        } finally {
            DirectGlDispatcher.attachRegister(attachedRegister);
            installed.set(null, previousInstalled);
        }
    }

    @Test
    void alphaFuncTrampolineMarshalsIntThenFloatIntoTheDirectRoute() throws Exception {
        int id = DirectGlCaptureEntry.ids().get("glAlphaFunc");
        GlFn row = DirectGlCaptureEntry.row(id);
        assertEquals("glAlphaFunc", row.name);
        assertArrayEquals(new byte[] {GlFunctionTable.A_INT, GlFunctionTable.A_FLOAT}, row.args,
                "the row keeps its id and declares the real (func, reference) signature");

        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        LightStateRegister attachedRegister = DirectGlDispatcher.register();
        DirectGlDispatcher.attachRegister(null);
        try {
            Field trampolinesField = DirectGlCaptureEntry.class.getDeclaredField("glTrampolines");
            trampolinesField.setAccessible(true);
            GlTrampolines trampolines = (GlTrampolines) trampolinesField.get(stub);
            Method libffiTrampoline = GlTrampolines.class.getDeclaredMethod(
                    "libffiTrampoline", String.class, int.class, byte[].class);
            libffiTrampoline.setAccessible(true);
            Callback callback = (Callback) libffiTrampoline.invoke(trampolines, "glAlphaFunc", id, row.args);
            assertTrue(callback instanceof GlTrampolines.GlTrampolineIntFloatI,
                    "the int-then-float row selects the mixed upcall SAM");

            DirectGlCaptureEntry.setCapability(GL_ALPHA_TEST, true);
            long before = DirectGlCaptureEntry.unimplementedNoopArrivals("glAlphaFunc");
            long result = ((GlTrampolines.GlTrampolineIntFloatI) callback).invoke(
                    GL_GREATER, 0.5f, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L, 0L);
            assertEquals(0L, result);
            assertEquals(before, DirectGlCaptureEntry.unimplementedNoopArrivals("glAlphaFunc"),
                    "the trampoline arrival reaches the direct route, not the unimplemented counter");

            assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                    "the trampoline's int slot reaches the comparison, not the reference bits");
            assertEquals(Float.floatToRawIntBits(0.5f),
                    Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()),
                    "the trampoline's float slot reaches the reference exactly");
            assertEquals(GL_GREATER, RenderStateTable.current().alphaFunc());
            assertEquals(0.5f, RenderStateTable.current().alphaRef(), 0.0f);
            assertEquals(GL_GREATER, DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_FUNC));
            FragmentKey key = fragmentKey();
            assertTrue(key.alphaTestEnabled());
            assertEquals(GL_GREATER, FragmentKey.decodeAlphaFunc(key.alphaTestFunc()));
        } finally {
            DirectGlDispatcher.attachRegister(attachedRegister);
            installed.set(null, previousInstalled);
        }
    }

    @Test
    void syncFromRegisterSeedsGlsmAlphaTestFromRenderStateTable() throws Exception {
        RenderStateTable table = RenderStateTable.current();
        table.setAlphaTestEnabled(true);
        table.setAlphaFunc(GL_GREATER, 0.5f);
        int generationBefore = GLStateManager.ctx().fragmentGeneration;
        DirectGlExecutor executor = isolatedExecutor();

        executor.syncFromRegister(Lane2StateMirror.current().register());

        assertTrue(GLStateManager.getAlphaTest().isEnabled(),
                "syncFromRegister seeds GL_ALPHA_TEST from the table");
        assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction());
        assertEquals(Float.floatToRawIntBits(0.5f),
                Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()));
        FragmentKey seeded = fragmentKey();
        assertTrue(seeded.alphaTestEnabled());
        assertEquals(GL_GREATER, FragmentKey.decodeAlphaFunc(seeded.alphaTestFunc()));
        int generationAfter = GLStateManager.ctx().fragmentGeneration;
        assertTrue(generationAfter > generationBefore, "a seeded alpha change bumps fragment generation");

        executor.syncFromRegister(Lane2StateMirror.current().register());
        assertEquals(generationAfter, GLStateManager.ctx().fragmentGeneration,
                "an unchanged seed must not bump fragment generation");

        table.setAlphaTestEnabled(false);
        table.setAlphaFunc(GL_LEQUAL, 0.25f);
        executor.syncFromRegister(Lane2StateMirror.current().register());
        assertFalse(GLStateManager.getAlphaTest().isEnabled());
        assertEquals(GL_LEQUAL, GLStateManager.getAlphaState().getFunction());
        assertEquals(Float.floatToRawIntBits(0.25f),
                Float.floatToRawIntBits(GLStateManager.getAlphaState().getReference()));
        assertTrue(GLStateManager.ctx().fragmentGeneration > generationAfter);
    }

    @Test
    void hintAlphaFuncForwardsToGlsmAfterBackendAndQueryWrites() throws Exception {
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/facet/core/FacetGllessHint.java"));
        int method = hint.indexOf("public static void glAlphaFunc(int func, float reference)");
        assertTrue(method >= 0, "the hint's glAlphaFunc route exists");
        int end = hint.indexOf("\n    }", method);
        assertTrue(end > method, "the hint's glAlphaFunc body is delimited");
        String body = hint.substring(method, end);
        int backend = body.indexOf("backend.setAlphaFunc(func, reference)");
        int note = body.indexOf("DirectGlCaptureEntry.noteAlphaFunc(func, reference)");
        int glsm = body.indexOf("GLSMDepthStencilAlpha.glAlphaFunc(func, reference)");
        assertTrue(backend >= 0, "the hint writes the Lane 2 backend mirror");
        assertTrue(note > backend, "the hint records the query/attrib fallback after the backend");
        assertTrue(glsm > note, "the hint updates the GLSM owner after the existing writes");
        assertTrue(!body.contains("GLStateManager.glAlphaFunc"),
                "the hint calls the GLSM owner directly, avoiding a second routing hop");
    }

    /** A fresh executor so the sync test does not leave state in the production singleton. */
    private static DirectGlExecutor isolatedExecutor() throws Exception {
        Constructor<DirectGlExecutor> ctor = DirectGlExecutor.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        return ctor.newInstance();
    }

    /**
     * Snapshot of every shared GLSM/GLStateManager value {@code syncFromRegister} can touch: matrices,
     * texture units, lighting, fog, current colour, generation counters and the static lighting sync
     * counter. Restored so this test leaves the global singletons as it found them.
     */
    private static final class GlsmSnapshot {
        private final Matrix4f modelView;
        private final Matrix4f projection;
        private final Matrix4f texture0;
        private final Matrix4f texture1;
        private final Color4 color;
        private final boolean lightingEnabled;
        private final boolean colorMaterialEnabled;
        private final boolean[] lightEnabled = new boolean[2];
        private final LightState[] lightData = new LightState[2];
        private final LightModelState lightModel;
        private final boolean fogEnabled;
        private final FogState fogState;
        private final int[] textureBindings = new int[4];
        private final int[] textureTargets = new int[4];
        private final boolean[] texture2dEnabled = new boolean[4];
        private final int mvGeneration;
        private final int projGeneration;
        private final int texMatrixGeneration;
        private final int lightingGeneration;
        private final int fragmentGeneration;
        private final int colorGeneration;
        private final int batchStateGeneration;
        private final int maxBoundTextureUnit;
        private final long lightingSyncCount;

        GlsmSnapshot() {
            GLContextState context = GLStateManager.ctx();
            TextureUnitArray textures = context.textures;
            this.modelView = new Matrix4f().set(context.modelViewMatrix);
            this.projection = new Matrix4f().set(context.projectionMatrix);
            this.texture0 = new Matrix4f().set(textures.getTextureUnitMatrix(0));
            this.texture1 = new Matrix4f().set(textures.getTextureUnitMatrix(1));
            this.color = context.color.copy();
            this.lightingEnabled = GLStateManager.getLightingState().isEnabled();
            this.colorMaterialEnabled = GLStateManager.getColorMaterial().isEnabled();
            BooleanStateStack[] lightStates = GLStateManager.getLightStates();
            LightStateStack[] lightDataStates = GLStateManager.getLightDataStates();
            for (int light = 0; light < 2; light++) {
                this.lightEnabled[light] = lightStates[light].isEnabled();
                this.lightData[light] = lightDataStates[light].copy();
            }
            this.lightModel = GLStateManager.getLightModel().copy();
            this.fogEnabled = GLStateManager.getFogMode().isEnabled();
            this.fogState = GLStateManager.getFogState().copy();
            for (int unit = 0; unit < 4; unit++) {
                TextureBindingStack binding = textures.getTextureUnitBindings(unit);
                this.textureBindings[unit] = binding.getBinding();
                this.textureTargets[unit] = binding.getTarget();
                this.texture2dEnabled[unit] = textures.getTextureUnitStates(unit).isEnabled();
            }
            this.mvGeneration = context.mvGeneration;
            this.projGeneration = context.projGeneration;
            this.texMatrixGeneration = context.texMatrixGeneration;
            this.lightingGeneration = context.lightingGeneration;
            this.fragmentGeneration = context.fragmentGeneration;
            this.colorGeneration = context.colorGeneration;
            this.batchStateGeneration = context.batchStateGeneration;
            this.maxBoundTextureUnit = context.maxBoundTextureUnit;
            this.lightingSyncCount = lightingSyncCount();
        }

        void restore() {
            GLContextState context = GLStateManager.ctx();
            TextureUnitArray textures = context.textures;
            context.modelViewMatrix.set(this.modelView);
            context.projectionMatrix.set(this.projection);
            textures.getTextureUnitMatrix(0).set(this.texture0);
            textures.getTextureUnitMatrix(1).set(this.texture1);
            context.color.set(this.color);
            if (GLStateManager.getLightingState().isEnabled() != this.lightingEnabled) {
                GLStateManager.getLightingState().setEnabled(this.lightingEnabled);
            }
            if (GLStateManager.getColorMaterial().isEnabled() != this.colorMaterialEnabled) {
                GLStateManager.getColorMaterial().setEnabled(this.colorMaterialEnabled);
            }
            BooleanStateStack[] lightStates = GLStateManager.getLightStates();
            LightStateStack[] lightDataStates = GLStateManager.getLightDataStates();
            for (int light = 0; light < 2; light++) {
                if (lightStates[light].isEnabled() != this.lightEnabled[light]) {
                    lightStates[light].setEnabled(this.lightEnabled[light]);
                }
                lightDataStates[light].set(this.lightData[light]);
            }
            GLStateManager.getLightModel().set(this.lightModel);
            if (GLStateManager.getFogMode().isEnabled() != this.fogEnabled) {
                GLStateManager.getFogMode().setEnabled(this.fogEnabled);
            }
            GLStateManager.getFogState().set(this.fogState);
            for (int unit = 0; unit < 4; unit++) {
                TextureBindingStack binding = textures.getTextureUnitBindings(unit);
                if (binding.getBinding() != this.textureBindings[unit]
                        || binding.getTarget() != this.textureTargets[unit]) {
                    binding.setBinding(this.textureBindings[unit], this.textureTargets[unit]);
                }
                TextureUnitBooleanStateStack state = textures.getTextureUnitStates(unit);
                if (state.isEnabled() != this.texture2dEnabled[unit]) {
                    state.setEnabled(this.texture2dEnabled[unit]);
                }
            }
            context.mvGeneration = this.mvGeneration;
            context.projGeneration = this.projGeneration;
            context.texMatrixGeneration = this.texMatrixGeneration;
            context.lightingGeneration = this.lightingGeneration;
            context.fragmentGeneration = this.fragmentGeneration;
            context.colorGeneration = this.colorGeneration;
            context.batchStateGeneration = this.batchStateGeneration;
            context.maxBoundTextureUnit = this.maxBoundTextureUnit;
            setLightingSyncCount(this.lightingSyncCount);
        }
    }

    private static final Field LIGHTING_SYNC_COUNT = findLightingSyncCountField();

    private static Field findLightingSyncCountField() {
        try {
            Field field = DirectGlStateTracker.class.getDeclaredField("lightingSyncCount");
            field.setAccessible(true);
            return field;
        } catch (ReflectiveOperationException failure) {
            throw new ExceptionInInitializerError(failure);
        }
    }

    private static long lightingSyncCount() {
        try {
            return LIGHTING_SYNC_COUNT.getLong(null);
        } catch (IllegalAccessException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setLightingSyncCount(long value) {
        try {
            LIGHTING_SYNC_COUNT.setLong(null, value);
        } catch (IllegalAccessException failure) {
            throw new AssertionError(failure);
        }
    }

    private static void setGlsmAlphaFunc(int function, float reference) {
        AlphaStateStack alphaState = GLStateManager.getAlphaState();
        if (alphaState.getFunction() != function || Float.compare(alphaState.getReference(), reference) != 0) {
            alphaState.beforeModify();
            alphaState.setFunction(function);
            alphaState.setReference(reference);
        }
    }

    private static FragmentKey fragmentKey() {
        long[] packed = new long[16];
        int len = FragmentKey.packFromState(packed);
        return FragmentKey.fromPacked(packed, len);
    }

    @Test
    void directRouterRefusesInvalidAlphaFuncAndNanWithoutMovingMirrors() throws Exception {
        var ctor = DirectGlCaptureEntry.class.getDeclaredConstructor();
        ctor.setAccessible(true);
        Field installed = DirectGlCaptureEntry.class.getDeclaredField("installed");
        installed.setAccessible(true);
        DirectGlCaptureEntry previousInstalled = (DirectGlCaptureEntry) installed.get(null);
        DirectGlCaptureEntry stub = ctor.newInstance();
        installed.set(null, stub);
        LightStateRegister attachedRegister = DirectGlDispatcher.register();
        DirectGlDispatcher.attachRegister(null);
        try {
            call(stub, "glAlphaFunc", GL_GREATER, Float.floatToRawIntBits(0.5f) & 0xFFFF_FFFFL);
            int fallbackFunc = DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_FUNC);
            assertEquals(GL_GREATER, fallbackFunc);

            call(stub, "glAlphaFunc", 0x0208, Float.floatToRawIntBits(0.25f) & 0xFFFF_FFFFL);
            assertEquals(GL_GREATER, RenderStateTable.current().alphaFunc(),
                    "an undefined function must not move the Lane 2 table");
            assertEquals(0.5f, RenderStateTable.current().alphaRef(), 0.0f);
            assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                    "an undefined function must not move the GLSM comparison");
            assertEquals(0.5f, GLStateManager.getAlphaState().getReference(), 0.0f);
            assertEquals(fallbackFunc, DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_FUNC),
                    "an undefined function must not move the query fallback");

            call(stub, "glAlphaFunc", GL_LESS, Float.floatToRawIntBits(Float.NaN) & 0xFFFF_FFFFL);
            assertEquals(GL_GREATER, RenderStateTable.current().alphaFunc(),
                    "a NaN reference must not move the Lane 2 table");
            assertEquals(GL_GREATER, GLStateManager.getAlphaState().getFunction(),
                    "a NaN reference must not move the GLSM comparison");
            assertEquals(fallbackFunc, DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_FUNC),
                    "a NaN reference must not move the query fallback");
        } finally {
            DirectGlExecutor.EXECUTOR.getError();
            DirectGlDispatcher.attachRegister(attachedRegister);
            installed.set(null, previousInstalled);
        }
    }

    private static void call(DirectGlCaptureEntry entry, String name, long... callArgs) throws Exception {
        Method dispatch = DirectGlCaptureEntry.class.getDeclaredMethod(
                "dispatchArgs", GlFn.class, long[].class);
        dispatch.setAccessible(true);
        long[] args = new long[16];
        System.arraycopy(callArgs, 0, args, 0, callArgs.length);
        dispatch.invoke(entry, DirectGlCaptureEntry.row(DirectGlCaptureEntry.ids().get(name)), args);
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
