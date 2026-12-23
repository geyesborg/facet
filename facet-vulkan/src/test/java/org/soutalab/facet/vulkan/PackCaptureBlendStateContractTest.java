package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.shader.Lane2CaptureLedger;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;

import java.lang.reflect.Field;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A draw captured for a shader pack is translucent exactly when the game has blending enabled at that draw.
 *
 * <p>In single-table mode {@code GlStateManager.enableBlend/disableBlend} move only {@link RenderStateTable}. The
 * capture seats read {@link NativeRasterState}'s flag, which moves on a raw {@code glEnable} or a Lane 3 entry, so
 * every captured draw carried whatever blend state the last of those left behind and could change pass between frames.
 */
class PackCaptureBlendStateContractTest {

    private boolean savedTable;
    private boolean savedRaster;
    private int savedUnit;
    private int savedTexture;
    private boolean savedTexture2d;

    @BeforeEach
    void setUp() {
        assumeTrue(RenderStateTable.SINGLE_TABLE, "the manager route owns blending only in single-table mode");
        this.savedTable = RenderStateTable.current().blendEnabled();
        this.savedRaster = NativeRasterState.current().blendEnabled();
        // Texturing on with nothing bound: the batch seat then needs no texture registry, whatever ran before.
        RenderStateTable table = RenderStateTable.current();
        this.savedUnit = table.activeTextureUnit();
        this.savedTexture = table.boundTextureId(0);
        this.savedTexture2d = table.texture2dEnabled();
        table.setActiveTextureUnit(0);
        table.setTexture2dEnabled(true);
        table.bindTexture(0, 0);
    }

    @AfterEach
    void restore() {
        RenderStateTable.current().setBlendEnabled(this.savedTable);
        NativeRasterState.current().blendEnabled(this.savedRaster);
        RenderStateTable table = RenderStateTable.current();
        table.setActiveTextureUnit(0);
        table.setTexture2dEnabled(this.savedTexture2d);
        table.bindTexture(0, this.savedTexture);
        table.setActiveTextureUnit(this.savedUnit);
    }

    @Test
    void modelSeatFollowsTheGamesBlendState() throws Exception {
        for (boolean stale : new boolean[]{false, true}) {
            for (boolean live : new boolean[]{false, true}) {
                Lane2ImmediateRecorder funnel = harness();
                Method seat = ModelReplay.class.getDeclaredMethod("facet$captureModelInput", VulkanDynamicMesh.class,
                        int.class, float[].class, float[].class, float[].class, float[].class);
                seat.setAccessible(true);
                NativeRasterState.current().blendEnabled(stale);
                RenderStateTable.current().setBlendEnabled(live);
                VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
                setField(mesh, "vertices", TestInstances.allocate(VulkanHostBuffer.class));
                assertTrue((boolean) seat.invoke(funnel.modelReplay, mesh,
                        0, new float[16], new float[16], null, null), "the seat registers the model");
                assertEquals(live, only(funnel).translucent(), "stale=" + stale + " live=" + live);
            }
        }
    }

    @Test
    void batchSeatFollowsTheGamesBlendState() throws Exception {
        long vertices = MemoryUtil.nmemCalloc(1, 4096);
        try {
            for (boolean stale : new boolean[]{false, true}) {
                for (boolean live : new boolean[]{false, true}) {
                    Lane2ImmediateRecorder funnel = harness();
                    Method seat = Lane2ImmediateRecorder.class.getDeclaredMethod("facet$captureLane2Input",
                            int.class, long.class, int.class, int.class);
                    seat.setAccessible(true);
                    NativeRasterState.current().blendEnabled(stale);
                    RenderStateTable.current().setBlendEnabled(live);
                    assertTrue((int) seat.invoke(funnel, 0, vertices, 4, 7) != 0, "the seat registers the batch");
                    assertEquals(live, only(funnel).translucent(), "stale=" + stale + " live=" + live);
                }
            }
        } finally {
            MemoryUtil.nmemFree(vertices);
        }
    }

    @Test
    void bothSeatsCarryTheGamesBlendFunction() throws Exception {
        RenderStateTable table = RenderStateTable.current();
        int[] saved = {table.blendSrcRgb(), table.blendDstRgb(), table.blendSrcAlpha(), table.blendDstAlpha()};
        long vertices = MemoryUtil.nmemCalloc(1, 4096);
        try {
            table.setBlendEnabled(true);
            table.setBlendFuncSeparate(0x302, 1, 1, 0);
            int expected = org.soutalab.facet.core.shader.GameBlendState.pack(true, 0x302, 1, 1, 0,
                    0x8006, 0x8006, table.colorWriteMask());

            Lane2ImmediateRecorder batch = harness();
            Method batchSeat = Lane2ImmediateRecorder.class.getDeclaredMethod("facet$captureLane2Input",
                    int.class, long.class, int.class, int.class);
            batchSeat.setAccessible(true);
            assertTrue((int) batchSeat.invoke(batch, 0, vertices, 4, 7) != 0);
            assertEquals(expected, only(batch).gameBlend(), "the batch seat");

            Lane2ImmediateRecorder model = harness();
            Method modelSeat = ModelReplay.class.getDeclaredMethod("facet$captureModelInput", VulkanDynamicMesh.class,
                    int.class, float[].class, float[].class, float[].class, float[].class);
            modelSeat.setAccessible(true);
            VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
            setField(mesh, "vertices", TestInstances.allocate(VulkanHostBuffer.class));
            assertTrue((boolean) modelSeat.invoke(model.modelReplay, mesh,
                    0, new float[16], new float[16], null, null));
            assertEquals(expected, only(model).gameBlend(), "the model seat");
        } finally {
            table.setBlendFuncSeparate(saved[0], saved[1], saved[2], saved[3]);
            MemoryUtil.nmemFree(vertices);
        }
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
