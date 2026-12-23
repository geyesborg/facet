package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;
import org.soutalab.facet.vulkan.pack.PackCaptureRing;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A draw captured for a shader pack arrives with the game's texture matrix applied to its texture coordinates. The
 * pack's own {@code gl_TextureMatrix[0]} is the identity for every draw, so without this the enchantment glint is
 * neither scaled nor moving. Both capture seats and both stores are the production ones.
 */
class PackTextureMatrixContractTest {

    private static final int VERTICES = 4;

    private final float[] savedMatrix = new float[16];
    private int savedUnit;
    private int savedTexture;
    private boolean savedTexture2d;
    private long vertices;

    @BeforeEach
    void setUp() {
        assumeTrue(RenderStateTable.SINGLE_TABLE, "the seats read the table's matrix in single-table mode");
        RenderStateTable table = RenderStateTable.current();
        table.textureMatrix(0, this.savedMatrix);
        // Texturing on with nothing bound: the batch seat then needs no texture registry, whatever ran before.
        this.savedUnit = table.activeTextureUnit();
        this.savedTexture = table.boundTextureId(0);
        this.savedTexture2d = table.texture2dEnabled();
        table.setActiveTextureUnit(0);
        table.setTexture2dEnabled(true);
        table.bindTexture(0, 0);
        this.vertices = MemoryUtil.nmemCalloc(VERTICES, 32);
    }

    @AfterEach
    void restore() {
        if (this.vertices != 0L) {
            MemoryUtil.nmemFree(this.vertices);
            RenderStateTable table = RenderStateTable.current();
            table.setTextureMatrix(0, this.savedMatrix);
            table.setActiveTextureUnit(0);
            table.setTexture2dEnabled(this.savedTexture2d);
            table.bindTexture(0, this.savedTexture);
            table.setActiveTextureUnit(this.savedUnit);
        }
    }

    @ParameterizedTest
    @CsvSource({"false,false", "false,true", "true,false", "true,true"})
    void theCapturedCoordinatesCarryTheTextureMatrix(boolean model, boolean exclusive) throws Exception {
        // One vertex layout on both seats: position, colour, texture, normal, 28 bytes.
        int stride = 28;
        for (int v = 0; v < VERTICES; v++) {
            long at = this.vertices + (long) v * stride;
            MemoryUtil.memPutFloat(at, v + 1.0f);
            MemoryUtil.memPutInt(at + 12, 0x01020304);
            MemoryUtil.memPutFloat(at + 16, 0.25f * v);
            MemoryUtil.memPutFloat(at + 20, 1.0f - 0.25f * v);
            MemoryUtil.memPutInt(at + 24, 0x007F0000);
        }
        // Scale by a third, turn, then scroll: the shape of vanilla's glint matrix.
        float cos = (float) Math.cos(Math.toRadians(30.0));
        float sin = (float) Math.sin(Math.toRadians(30.0));
        float[] glint = {cos / 3, sin / 3, 0, 0, -sin / 3, cos / 3, 0, 0, 0, 0, 1, 0, 0.125f, 0.5f, 0, 1};
        float[] identity = {1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1};
        for (float[] m : new float[][]{glint, identity}) {
            RenderStateTable.current().setTextureMatrix(0, m);
            ByteBuffer out = ByteBuffer.wrap(capture(model, exclusive, 4, stride).vertices())
                    .order(ByteOrder.LITTLE_ENDIAN);
            for (int v = 0; v < VERTICES; v++) {
                int at = v * stride;
                float u = 0.25f * v;
                float t = 1.0f - 0.25f * v;
                assertEquals(m[0] * u + m[4] * t + m[12], out.getFloat(at + 16), 1.0e-6f, "u " + v);
                assertEquals(m[1] * u + m[5] * t + m[13], out.getFloat(at + 20), 1.0e-6f, "v " + v);
                assertEquals(v + 1.0f, out.getFloat(at), "position " + v);
                assertEquals(0x01020304, out.getInt(at + 12), "colour " + v);
                assertEquals(0x007F0000, out.getInt(at + 24), "normal " + v);
            }
        }
        // The game's own memory is read, never written.
        assertEquals(0.25f, MemoryUtil.memGetFloat(this.vertices + stride + 16));
    }

    @ParameterizedTest
    @CsvSource({"false", "true"})
    void aLayoutWithoutTextureCoordinatesIsLeftAlone(boolean exclusive) throws Exception {
        for (int i = 0; i < VERTICES * 4; i++) {
            MemoryUtil.memPutFloat(this.vertices + i * 4L, i + 1.0f);
        }
        RenderStateTable.current().setTextureMatrix(0,
                new float[]{3, 0, 0, 0, 0, 3, 0, 0, 0, 0, 1, 0, 7, 7, 0, 1});
        ByteBuffer out = ByteBuffer.wrap(capture(false, exclusive, 1, 16).vertices())
                .order(ByteOrder.LITTLE_ENDIAN);
        for (int i = 0; i < VERTICES * 4; i++) {
            assertEquals(i + 1.0f, out.getFloat(i * 4));
        }
    }

    private Lane2CaptureSession.Payload capture(boolean model, boolean exclusive, int formatId, int stride)
            throws Exception {
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        if (exclusive) {
            session.armExclusive(new PackCaptureRing());
        }
        Lane2ImmediateRecorder funnel = harness(session);
        if (model) {
            VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
            VulkanHostBuffer buffer = TestInstances.allocate(VulkanHostBuffer.class);
            setField(buffer, "mapped", this.vertices);
            setField(mesh, "vertices", buffer);
            setField(mesh, "vertexCount", VERTICES);
            Method seat = ModelReplay.class.getDeclaredMethod("facet$captureModelInput", VulkanDynamicMesh.class,
                    int.class, float[].class, float[].class, float[].class, float[].class);
            seat.setAccessible(true);
            assertTrue((boolean) seat.invoke(funnel.modelReplay, mesh, 0, new float[16], new float[16], null, null));
        } else {
            Method seat = Lane2ImmediateRecorder.class.getDeclaredMethod("facet$captureLane2Input",
                    int.class, long.class, int.class, int.class);
            seat.setAccessible(true);
            assertTrue((int) seat.invoke(funnel, formatId, this.vertices, VERTICES, 7) != 0);
        }
        Lane2CaptureSession.Payload payload = session.payload(1L);
        assertEquals(VERTICES * stride, payload.vertices().length);
        return payload;
    }

    private static Lane2ImmediateRecorder harness(Lane2CaptureSession session) throws ReflectiveOperationException {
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
        setField(frame, "captureSession", session);
        return funnel;
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
