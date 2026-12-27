package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.state.LightStateRegister;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.glcompat.capture.DirectGlCaptureEntry;
import org.soutalab.facet.glcompat.capture.GlFn;
import org.soutalab.facet.glcompat.capture.GlFunctionTable;
import org.soutalab.facet.glcompat.ffp.FragmentKey;
import org.soutalab.facet.glcompat.stacks.AlphaStateStack;
import org.soutalab.facet.glcompat.stacks.BooleanStateStack;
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

    @BeforeEach
    void snapshotAndResetAlphaState() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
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
            assertEquals(1, DirectGlCaptureEntry.getInteger(GL_ALPHA_TEST_REF),
                    "0.5f rounds to the integer GL_ALPHA_TEST_REF answer");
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
    void syncFromRegisterSeedsGlsmAlphaTestFromRenderStateTable() {
        RenderStateTable table = RenderStateTable.current();
        table.setAlphaTestEnabled(true);
        table.setAlphaFunc(GL_GREATER, 0.5f);
        int generationBefore = GLStateManager.ctx().fragmentGeneration;

        DirectGlExecutor.EXECUTOR.syncFromRegister(Lane2StateMirror.current().register());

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

        DirectGlExecutor.EXECUTOR.syncFromRegister(Lane2StateMirror.current().register());
        assertEquals(generationAfter, GLStateManager.ctx().fragmentGeneration,
                "an unchanged seed must not bump fragment generation");

        table.setAlphaTestEnabled(false);
        table.setAlphaFunc(GL_LEQUAL, 0.25f);
        DirectGlExecutor.EXECUTOR.syncFromRegister(Lane2StateMirror.current().register());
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
