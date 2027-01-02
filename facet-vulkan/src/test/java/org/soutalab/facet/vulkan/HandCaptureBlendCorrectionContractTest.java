package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.core.shader.GameBlendState;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Issue #6485: vanilla {@code RenderPlayer} wraps the whole first-person arm render in
 * {@code GlStateManager.enableBlend() .. disableBlend()}, and the blend separation leg measured
 * 80/80 HAND inputs captured with blend=true under that bracket. The bracket is not a
 * translucency signal - the arm is opaque - so the model capture seat registers HAND inputs
 * opaque (program {@code gbuffers_hand}, packed blend state disabled) whatever the live blend
 * flag says, while every other kind keeps following the live state.
 */
class HandCaptureBlendCorrectionContractTest {

    private boolean savedTable;
    private boolean savedRaster;
    private int savedUnit;
    private int savedTexture;
    private boolean savedTexture2d;
    private int[] savedFunc;

    @BeforeEach
    void setUp() {
        assumeTrue(RenderStateTable.SINGLE_TABLE, "the manager route owns blending only in single-table mode");
        RenderStateTable table = RenderStateTable.current();
        this.savedTable = table.blendEnabled();
        this.savedRaster = NativeRasterState.current().blendEnabled();
        this.savedUnit = table.activeTextureUnit();
        this.savedTexture = table.boundTextureId(0);
        this.savedTexture2d = table.texture2dEnabled();
        this.savedFunc = new int[]{table.blendSrcRgb(), table.blendDstRgb(),
                table.blendSrcAlpha(), table.blendDstAlpha()};
        table.setActiveTextureUnit(0);
        table.setTexture2dEnabled(true);
        table.bindTexture(0, 0);
    }

    @AfterEach
    void restore() {
        RenderStateTable table = RenderStateTable.current();
        table.setBlendEnabled(this.savedTable);
        table.setBlendFuncSeparate(this.savedFunc[0], this.savedFunc[1], this.savedFunc[2], this.savedFunc[3]);
        NativeRasterState.current().blendEnabled(this.savedRaster);
        table.setActiveTextureUnit(0);
        table.setTexture2dEnabled(this.savedTexture2d);
        table.bindTexture(0, this.savedTexture);
        table.setActiveTextureUnit(this.savedUnit);
    }

    @Test
    void handInputIsRegisteredOpaqueInsideVanillasBlendBracket() throws Exception {
        Lane2ImmediateRecorder funnel = harness();
        RenderStateTable.current().setBlendEnabled(true);
        RenderStateTable.current().setBlendFuncSeparate(0x302, 1, 1, 0);
        FramePassTimings.begin("hand");
        try {
            assertTrue(captureModel(funnel), "the seat registers the arm model");
        } finally {
            FramePassTimings.end("hand");
        }
        Lane2CaptureLedger.Input input = only(funnel);
        assertEquals(Lane2CaptureLedger.InputKind.HAND, input.kind());
        assertFalse(input.translucent(),
                "the RenderPlayer blend bracket must not classify the opaque arm as translucent");
        assertEquals("gbuffers_hand", input.programName());
        assertFalse(GameBlendState.blends(input.gameBlend()),
                "the packed blend state of a HAND input is corrected to disabled with the flag");
    }

    @Test
    void handInputStaysOpaqueWhenTheBracketIsDown() throws Exception {
        Lane2ImmediateRecorder funnel = harness();
        RenderStateTable.current().setBlendEnabled(false);
        FramePassTimings.begin("hand");
        try {
            assertTrue(captureModel(funnel), "the seat registers the arm model");
        } finally {
            FramePassTimings.end("hand");
        }
        Lane2CaptureLedger.Input input = only(funnel);
        assertEquals(Lane2CaptureLedger.InputKind.HAND, input.kind());
        assertFalse(input.translucent());
        assertEquals("gbuffers_hand", input.programName());
    }

    @Test
    void modelInputOutsideTheHandSectionStillFollowsTheLiveBlendState() throws Exception {
        Lane2ImmediateRecorder funnel = harness();
        RenderStateTable.current().setBlendEnabled(true);
        RenderStateTable.current().setBlendFuncSeparate(0x302, 1, 1, 0);
        assertTrue(captureModel(funnel), "the seat registers the model");
        Lane2CaptureLedger.Input input = only(funnel);
        assertEquals(Lane2CaptureLedger.InputKind.MODEL, input.kind());
        assertTrue(input.translucent(), "the correction is scoped to HAND inputs only");
        assertTrue(GameBlendState.blends(input.gameBlend()));
    }

    private static boolean captureModel(Lane2ImmediateRecorder funnel) throws Exception {
        Method seat = ModelReplay.class.getDeclaredMethod("facet$captureModelInput", VulkanDynamicMesh.class,
                int.class, float[].class, float[].class, float[].class, float[].class);
        seat.setAccessible(true);
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        setField(mesh, "vertices", TestInstances.allocate(VulkanHostBuffer.class));
        return (boolean) seat.invoke(funnel.modelReplay, mesh,
                0, new float[16], new float[16], null, null);
    }

    private static Lane2CaptureLedger.Input only(Lane2ImmediateRecorder funnel) {
        var inputs = funnel.frame.captureSession().ledger().inputs();
        assertEquals(1, inputs.size());
        return inputs.get(0);
    }

    private static Lane2ImmediateRecorder harness() throws ReflectiveOperationException {
        VulkanContext context = TestInstances.allocate(VulkanContext.class);
        BackendDiagnostics reports = new BackendDiagnostics();
        FrameCoordinator frame = new FrameCoordinator(context, reports);
        Lane2ImmediateRecorder funnel = new Lane2ImmediateRecorder(context, frame, reports);
        VulkanBackendAdapter owner = TestInstances.allocate(VulkanBackendAdapter.class);
        frame.funnel = funnel;
        frame.owner = owner;
        funnel.owner = owner;
        funnel.worldPassActive = true;
        setField(owner, "copyReadSide", new CopyReadSide(frame, funnel, new PresentSwapchain(frame, funnel)));
        setField(frame, "captureSession", new Lane2CaptureSession(1L));
        return funnel;
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
