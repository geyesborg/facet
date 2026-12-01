package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.facet.core.glcompat.DirectGlVulkanSink;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.glcompat.GLSMBuffers;
import org.soutalab.facet.glcompat.GLSMVertexInput;

/**
 * glprobe checker residue, seat (A): the checker quad arrives all-white because its
 * UVs reach the fragment stage as the constant (0,0) - texel (0,0) of the 2x2
 * checker is white - while position and colour flow. The submission side is proven
 * good (the probe's immediate-mode UVs and the POSITION_TEXTURE_COLOR layout:
 * position at 0, UV at 12 as f32x2, colour at 20, stride 24), so the contract
 * pinned here is the supply chain the streaming draw uses: the fixed-function
 * client-array calls a {@code VertexFormat.setupBufferState} issues
 * (glVertexPointer / glTexCoordPointer / glColorPointer plus the client-state
 * enables) must land in the vertex array's record - the single ledger the draw
 * assembler reads - with the texcoord live at location 2, and the span handed to
 * the sink must carry the submitted UV floats at location 2's slot.
 *
 * <p>The second test pins the other half of the seat: a format without
 * TEXTURE_BIT supplies no location-2 attribute at all, so the fixed-function
 * shader's constant path ({@code u_CurrentTexCoord}) is the only UV source -
 * no fabricated attribute may appear in the span.
 *
 * <p>The drive goes through the real GLSM entry points (the same statics the
 * stub GL classes delegate to) into the real executor with a fake sink, the
 * harness shape of {@link DirectGlElementBindingVaoContractTest}.
 */
final class DirectGlTexcoordStreamingContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_ARRAY = 0x8074;
    private static final int GL_COLOR_ARRAY = 0x8076;
    private static final int GL_TEXTURE_COORD_ARRAY = 0x8078;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** POSITION_TEXTURE_COLOR: pos f32x3 @0, uv f32x2 @12, colour u8x4 @20. */
    private static final int STRIDE = 24;

    private DirectGlExecutorTest.FakeSink sink;
    private DirectGlExecutor executor;

    @BeforeEach
    void connectSink() {
        sink = new DirectGlExecutorTest.FakeSink();
        executor = DirectGlExecutor.EXECUTOR;
        executor.setSink(sink);
        linkProgram();
    }

    @AfterEach
    void disconnectSink() {
        // The GLSM context is process-wide in this JVM and later classes draw
        // through it: hand back the client states this class enabled and the
        // default vertex array binding, or the leftover conventional arrays
        // (colour/texcoord still enabled on this class's array) poison the
        // next class's draws at the assembler's gates.
        GLSMVertexInput.glDisableClientState(GL_COLOR_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_VERTEX_ARRAY);
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
        executor.setSink(null);
    }

    @Test
    void texcoordReachesTheSpanAtLocation2WithLiveUvData() {
        int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, buffer);
        GLSMBuffers.glBufferData(GL_ARRAY_BUFFER, checkerVertices(), GL_STATIC_DRAW);

        // The exact call sequence VertexFormat.setupBufferState issues for
        // POSITION_TEXTURE_COLOR (elements in format order: position, texture,
        // colour), each pointer followed by its client-state enable.
        GLSMVertexInput.glVertexPointer(3, GL_FLOAT, STRIDE, 0L);
        GLSMVertexInput.glEnableClientState(GL_VERTEX_ARRAY);
        GLSMVertexInput.glTexCoordPointer(2, GL_FLOAT, STRIDE, 12L);
        GLSMVertexInput.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, STRIDE, 20L);
        GLSMVertexInput.glEnableClientState(GL_COLOR_ARRAY);

        bindQuadIndices();
        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0L);

        assertEquals(0, executor.droppedDraws(), "the checker draw must not drop");
        assertEquals(1, sink.draws.size(), "exactly one draw reaches the sink");
        VertexBindingSpan span = sink.draws.get(0).vertices();
        Map<Integer, DirectGlVulkanSink.AttribDesc> byLocation = byLocation(span);
        assertEquals(3, byLocation.size(), "the span layout carries position, colour and texcoord");
        DirectGlVulkanSink.AttribDesc texcoord = byLocation.get(2);
        assertNotNull(texcoord, "location 2 (texcoord) is live in the span layout");
        assertEquals(VK10.VK_FORMAT_R32G32_SFLOAT, texcoord.vkFormat(),
                "location 2 carries the UV as f32x2");

        // The span is the repacked canonical stream (pos 12B, colour 4B, uv 8B per
        // vertex): the UV floats at each vertex's slot are the submitted ones,
        // not the (0,0) constant the white quad implies.
        ByteBuffer stream = sink.bufferBytes.get(span.bufferHandle());
        assertNotNull(stream, "the sink holds the streamed vertex bytes");
        float[][] expectedUv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        for (int v = 0; v < 4; v++) {
            int uvOffset = (int) span.offsetBytes() + v * STRIDE + 16;
            assertEquals(expectedUv[v][0], stream.getFloat(uvOffset), 0.0f,
                    "vertex " + v + " U at location 2's slot");
            assertEquals(expectedUv[v][1], stream.getFloat(uvOffset + 4), 0.0f,
                    "vertex " + v + " V at location 2's slot");
        }
    }

    @Test
    void formatWithoutTextureSuppliesNoLocation2() {
        int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        int buffer = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, buffer);
        // POSITION_COLOR: pos f32x3 @0, colour u8x4 @12, stride 16.
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * 16).order(ByteOrder.nativeOrder());
        for (int v = 0; v < 4; v++) {
            vertices.putFloat(v * 16, -0.5f + (v & 1));
            vertices.putFloat(v * 16 + 4, -0.5f + (v >> 1));
            vertices.putFloat(v * 16 + 8, 0f);
            vertices.putInt(v * 16 + 12, 0xFFFFFFFF);
        }
        GLSMBuffers.glBufferData(GL_ARRAY_BUFFER, vertices, GL_STATIC_DRAW);

        GLSMVertexInput.glVertexPointer(3, GL_FLOAT, 16, 0L);
        GLSMVertexInput.glEnableClientState(GL_VERTEX_ARRAY);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, 16, 12L);
        GLSMVertexInput.glEnableClientState(GL_COLOR_ARRAY);

        bindQuadIndices();
        executor.drawElements(GL_TRIANGLES, 6, GL_UNSIGNED_SHORT, 0L);

        assertEquals(0, executor.droppedDraws(), "the untextured draw must not drop");
        assertEquals(1, sink.draws.size(), "exactly one draw reaches the sink");
        Map<Integer, DirectGlVulkanSink.AttribDesc> byLocation =
                byLocation(sink.draws.get(0).vertices());
        assertEquals(2, byLocation.size(), "only position and colour are supplied");
        assertTrue(byLocation.containsKey(0) && byLocation.containsKey(1),
                "locations 0 and 1 are live");
        assertTrue(!byLocation.containsKey(2),
                "no location-2 attribute is fabricated: the constant path (u_CurrentTexCoord) "
                        + "is the only UV source for a format without TEXTURE_BIT");
    }

    // -- helpers ----------------------------------------------------------------

    private void linkProgram() {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec3 position;
                void main() { gl_Position = vec4(position, 1.0); }
                """);
        executor.attachShader(program, vs);
        int fs = executor.createShader(GL_FRAGMENT_SHADER);
        executor.shaderSource(fs, """
                #version 120
                uniform sampler2D tex;
                void main() { gl_FragColor = texture2D(tex, vec2(0.5)); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);
    }

    private void bindQuadIndices() {
        int elements = GLSMBuffers.glGenBuffers();
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, elements);
        ByteBuffer indices = ByteBuffer.allocateDirect(6 * 2).order(ByteOrder.nativeOrder());
        indices.asShortBuffer().put(new short[] {0, 1, 2, 2, 3, 0});
        GLSMBuffers.glBufferData(GL_ELEMENT_ARRAY_BUFFER, indices, GL_STATIC_DRAW);
    }

    /** Four POSITION_TEXTURE_COLOR vertices carrying the checker's corner UVs. */
    private static ByteBuffer checkerVertices() {
        ByteBuffer vertices = ByteBuffer.allocateDirect(4 * STRIDE).order(ByteOrder.nativeOrder());
        float[][] pos = {{-0.5f, -0.5f}, {0.5f, -0.5f}, {0.5f, 0.5f}, {-0.5f, 0.5f}};
        float[][] uv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        for (int v = 0; v < 4; v++) {
            int base = v * STRIDE;
            vertices.putFloat(base, pos[v][0]);
            vertices.putFloat(base + 4, pos[v][1]);
            vertices.putFloat(base + 8, 0f);
            vertices.putFloat(base + 12, uv[v][0]);
            vertices.putFloat(base + 16, uv[v][1]);
            vertices.putInt(base + 20, 0xFFFFFFFF);
        }
        return vertices;
    }

    private static Map<Integer, DirectGlVulkanSink.AttribDesc> byLocation(VertexBindingSpan span) {
        Map<Integer, DirectGlVulkanSink.AttribDesc> out = new HashMap<>();
        assertNotNull(span.attribs(), "the span carries its layout");
        for (DirectGlVulkanSink.AttribDesc desc : span.attribs()) {
            out.put(desc.location(), desc);
        }
        return out;
    }
}
