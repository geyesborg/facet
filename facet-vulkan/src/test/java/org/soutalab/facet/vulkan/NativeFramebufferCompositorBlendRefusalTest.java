package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.Test;
import org.soutalab.facet.vulkan.lane2.Lane2ImmediateState;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The compositor's blend-state policy: an opaque composite writes with blending disabled, so it must ignore an
 * unsupported live blend rather than being refused by it; a non-opaque composite keeps the live blend state and
 * refuses when it cannot be expressed. The same refusal contract reaches {@link ModelReplay}'s caller-side counter
 * and message.
 */
class NativeFramebufferCompositorBlendRefusalTest {

    private static final int GL_SRC1_COLOR = 0x88F9;
    private static final int GL_SRC1_ALPHA = 0x8589;
    private static final int UNKNOWN_EQUATION = 0x8016;

    @Test
    void opaqueCompositeIgnoresUnsupportedLiveBlendAndQueuesBlendDisabled() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(GL_SRC1_COLOR, GL_SRC1_ALPHA, GL_SRC1_COLOR, GL_SRC1_ALPHA);
        state.blendEquation(UNKNOWN_EQUATION, 0x801A);
        Lane2ImmediateRecorder backend = backend(state);
        NativeFramebufferCompositor compositor = new NativeFramebufferCompositor(backend);

        int[] composite = compositor.facet$compositeState(true, 7, 0xA11CEL, false);

        assertNotNull(composite,
                "an opaque composite must not be dropped for live blend factors/equations it never reads");
        assertEquals(0, composite[0], "opaque composite writes with blending disabled");
        assertEquals(0, composite[1]);
        assertEquals(0, composite[2]);
        assertEquals(0, composite[9]);
        assertEquals(0, composite[10]);
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD, composite[12]);
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD, composite[13]);
        assertEquals(7, composite[11], "vanilla framebufferRenderExt writes RGB, retaining destination alpha");
        assertEquals(0, composite[3], "depth test disabled");
        assertEquals(0, composite[4], "depth write disabled");
        assertEquals(0, composite[5], "culling disabled");
        assertEquals(0, composite[16], "polygon mode forced to fill");
        assertEquals(VulkanLogicOpState.DISABLED, composite[17], "logic op forced off");
        assertEquals(0, composite[6], "alpha reference disabled");
        assertEquals(0, composite[8], "lighting disabled");
        assertEquals(0, composite[14], "alpha test disabled");
        assertEquals(0L, counter(compositor, "compositeRefusals"));
        assertTrue(compositor.describe().contains("nativeCompositeRefusals=0"), compositor.describe());
    }

    @Test
    void opaqueCompositeDisablesEvenASupportedLiveBlend() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(770, 771, 1, 0);
        Lane2ImmediateRecorder backend = backend(state);
        NativeFramebufferCompositor compositor = new NativeFramebufferCompositor(backend);

        int[] composite = compositor.facet$compositeState(true, 7, 0L, false);

        assertNotNull(composite);
        assertEquals(0, composite[0], "opaque composite never inherits the live blend enable");
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD, composite[12]);
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_OP_ADD, composite[13]);
        assertEquals(0L, counter(compositor, "compositeRefusals"));
    }

    @Test
    void nonOpaqueCompositeRefusesUnsupportedLiveBlendFactor() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(GL_SRC1_COLOR, GL_SRC1_ALPHA, 1, 0);
        Lane2ImmediateRecorder backend = backend(state);
        NativeFramebufferCompositor compositor = new NativeFramebufferCompositor(backend);

        java.io.PrintStream saved = System.out;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        System.setOut(new java.io.PrintStream(captured));
        int[] composite;
        try {
            composite = compositor.facet$compositeState(false, 7, 0xA11CEL, false);
        } finally {
            System.setOut(saved);
        }

        assertNull(composite, "a non-opaque composite cannot express the dual-source live blend");
        assertEquals(1L, counter(compositor, "compositeRefusals"));
        assertTrue(captured.toString().contains("FACET_COMPOSITE_REFUSED texture=7"), captured.toString());
        assertTrue(captured.toString().contains("reason=unsupported blend state"), captured.toString());
        assertTrue(captured.toString().contains("0x88f9"), captured.toString());
        assertTrue(compositor.describe().contains("nativeCompositeRefusals=1"), compositor.describe());
    }

    @Test
    void nonOpaqueCompositeRefusesUnsupportedLiveBlendEquation() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(770, 771, 1, 0);
        state.blendEquation(UNKNOWN_EQUATION, 0x8006);
        Lane2ImmediateRecorder backend = backend(state);
        NativeFramebufferCompositor compositor = new NativeFramebufferCompositor(backend);

        int[] composite = compositor.facet$compositeState(false, 7, 0L, false);

        assertNull(composite, "a non-opaque composite cannot express an unknown live blend equation");
        assertEquals(1L, counter(compositor, "compositeRefusals"));
    }

    @Test
    void nonOpaqueCompositeKeepsSupportedLiveBlend() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(770, 771, 1, 0);
        Lane2ImmediateRecorder backend = backend(state);
        NativeFramebufferCompositor compositor = new NativeFramebufferCompositor(backend);

        int[] composite = compositor.facet$compositeState(false, 7, 0L, false);

        assertNotNull(composite, "a supported live blend composite still queues");
        assertEquals(1, composite[0], "non-opaque composite keeps the live blend enable");
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_SRC_ALPHA, composite[1]);
        assertEquals(org.lwjgl.vulkan.VK10.VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA, composite[2]);
        assertEquals(0L, counter(compositor, "compositeRefusals"));
    }

    @Test
    void modelReplayRefusalCountsAndNamesUnsupportedLiveBlend() throws Exception {
        Lane2ImmediateState state = new Lane2ImmediateState();
        state.blendEnabled(true);
        state.blendFunc(GL_SRC1_COLOR, 771, 1, 0);
        Lane2ImmediateRecorder backend = backend(state);
        ModelReplay replay = new ModelReplay(backend);

        assertNull(backend.facet$captureState(), "the capture refuses the dual-source factor");
        assertFalse(replay.facet$refuseUnsupportedBlendState(109),
                "the refusal helper answers false for the direct caller return");
        assertEquals(1, backend.modelDrawRefusals);
        assertTrue(backend.modelLastRefusal.contains("list 109"), backend.modelLastRefusal);
        assertTrue(backend.modelLastRefusal.contains("0x88f9"), backend.modelLastRefusal);
    }

    private static Lane2ImmediateRecorder backend(Lane2ImmediateState state) throws Exception {
        Lane2ImmediateRecorder b = TestInstances.allocate(Lane2ImmediateRecorder.class);
        setBackendField(b, "immediateState", state);
        setBackendField(b, "targetRegistry", new RenderTargetRegistry());
        setBackendField(b, "immediateStatistics", new ImmediateStatistics());
        setBackendField(b, "colorMaskHistogram", new long[16]);
        setBackendField(b, "facet$signatureCache", new int[ModelReplayFastPath.SIGNATURE]);
        setBackendField(b, "facet$signatureCacheState", -1L);
        setBackendField(b, "facet$signatureCacheEnvironment", -1L);
        setBackendField(b, "facet$signatureCacheWindowTarget", -1);
        setBackendField(b, "facet$stateSignature", new int[ModelReplayFastPath.SIGNATURE]);
        setBackendField(b, "facet$stateScratch", new int[18]);
        return b;
    }

    private static void setBackendField(Object target, String name, Object value) throws Exception {
        java.lang.reflect.Field field = Lane2ImmediateRecorder.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }

    private static long counter(NativeFramebufferCompositor compositor, String name) throws Exception {
        java.lang.reflect.Field field = NativeFramebufferCompositor.class.getDeclaredField(name);
        field.setAccessible(true);
        return field.getLong(compositor);
    }
}
