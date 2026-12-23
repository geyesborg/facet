package org.soutalab.facet.vulkan;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.shader.PackVertexRepack;
import org.soutalab.facet.core.shader.PackVertexRepack.Attribute;
import org.soutalab.facet.core.shader.PackVertexRepack.Scalar;
import org.soutalab.facet.vulkan.lane2.RenderStateTable;
import org.soutalab.facet.vulkan.pack.Lane2CaptureSession;
import org.soutalab.facet.vulkan.pack.PackCaptureRing;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * A model drawn for a shader pack carries the game's current colour at every vertex. Vanilla's model lists hold no
 * colour, so wool dye, leather dye and the enchantment tint exist only as that colour, and a pack program reads it as
 * {@code gl_Color}, a vertex attribute. The capture seat, the session and the repack are the production ones.
 */
class PackModelColourContractTest {

    private static final int STRIDE = 28;
    private static final List<Attribute> ATTRIBUTES = List.of(
            new Attribute("iris_Vertex", 3, Scalar.FLOAT, 0),
            new Attribute("iris_Color", 4, Scalar.FLOAT, 1),
            new Attribute("iris_MultiTexCoord0", 2, Scalar.FLOAT, 2),
            new Attribute("iris_Normal", 3, Scalar.FLOAT, 4));

    private final float[] savedColour = new float[4];
    private long vertices;

    @BeforeEach
    void setUp() {
        assumeTrue(RenderStateTable.SINGLE_TABLE, "the seat reads the table's colour in single-table mode");
        RenderStateTable table = RenderStateTable.current();
        this.savedColour[0] = table.colorRed();
        this.savedColour[1] = table.colorGreen();
        this.savedColour[2] = table.colorBlue();
        this.savedColour[3] = table.colorAlpha();
        this.vertices = MemoryUtil.nmemCalloc(4, STRIDE);
        for (int v = 0; v < 4; v++) {
            long at = this.vertices + (long) v * STRIDE;
            MemoryUtil.memPutFloat(at, v);
            MemoryUtil.memPutInt(at + 12, 0xFFFFFFFF);
            MemoryUtil.memPutFloat(at + 16, 0.25f * v);
            MemoryUtil.memPutFloat(at + 20, 0.5f);
            MemoryUtil.memPutByte(at + 25, (byte) 127);
        }
    }

    @AfterEach
    void restore() {
        if (this.vertices != 0L) {
            MemoryUtil.nmemFree(this.vertices);
            RenderStateTable.current().setColor(this.savedColour[0], this.savedColour[1], this.savedColour[2],
                    this.savedColour[3]);
        }
    }

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void everyVertexCarriesTheDrawsColour(boolean exclusive) throws Exception {
        Lane2CaptureSession session = new Lane2CaptureSession(1L);
        PackCaptureRing ring = exclusive ? new PackCaptureRing() : null;
        if (exclusive) {
            session.armExclusive(ring);
        }
        Lane2ImmediateRecorder funnel = harness(session);
        VulkanDynamicMesh mesh = TestInstances.allocate(VulkanDynamicMesh.class);
        VulkanHostBuffer buffer = TestInstances.allocate(VulkanHostBuffer.class);
        setField(buffer, "mapped", this.vertices);
        setField(mesh, "vertices", buffer);
        setField(mesh, "vertexCount", 4);
        Method seat = ModelReplay.class.getDeclaredMethod("facet$captureModelInput", VulkanDynamicMesh.class,
                int.class, float[].class, float[].class, float[].class, float[].class);
        seat.setAccessible(true);

        // Vanilla's enchantment tint, LayerArmorBase.renderEnchantedGlint.
        RenderStateTable.current().setColor(0.38f, 0.19f, 0.608f, 1.0f);
        assertTrue((boolean) seat.invoke(funnel.modelReplay, mesh, 0, new float[16], new float[16], null, null));

        Lane2CaptureSession.Payload payload = session.payload(1L);
        PackVertexRepack.Result result = PackVertexRepack.repackExpanded(payload.vertices(), payload.formatId(),
                payload.vertexCount(), payload.drawMode(), ATTRIBUTES, 0, payload.constants());
        ByteBuffer out = ByteBuffer.wrap(result.vertices()).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(6, result.vertexCount());
        int[] corner = {0, 1, 2, 0, 2, 3};
        for (int v = 0; v < 6; v++) {
            int at = v * result.strideBytes();
            assertEquals(corner[v], out.getFloat(at), "position " + v);
            assertEquals(0.38f, out.getFloat(at + 12), 1.0e-6f, "red " + v);
            assertEquals(0.19f, out.getFloat(at + 16), 1.0e-6f, "green " + v);
            assertEquals(0.608f, out.getFloat(at + 20), 1.0e-6f, "blue " + v);
            assertEquals(1.0f, out.getFloat(at + 24), 1.0e-6f, "alpha " + v);
            assertEquals(0.25f * corner[v], out.getFloat(at + 28), "u " + v);
            assertEquals(0.5f, out.getFloat(at + 32), "v " + v);
            assertEquals(1.0f, out.getFloat(at + 40), 1.0e-6f, "normal y " + v);
        }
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
        setField(frame, "captureSession", session);
        return funnel;
    }

    private static void setField(Object target, String name, Object value) throws ReflectiveOperationException {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
