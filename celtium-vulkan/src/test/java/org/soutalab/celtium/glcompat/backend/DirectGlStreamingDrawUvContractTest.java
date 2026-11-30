package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.vulkan.VK10;
import org.soutalab.celtium.core.glcompat.DirectGlVulkanSink;
import org.soutalab.celtium.core.glcompat.VertexBindingSpan;
import org.soutalab.celtium.glcompat.GLSMBuffers;
import org.soutalab.celtium.glcompat.GLSMVertexInput;
import org.soutalab.celtium.glcompat.QuadConverter;
import org.soutalab.celtium.glcompat.gtnh.client.renderer.DirectTessellator;
import org.soutalab.celtium.glcompat.recording.ImmediateModeRecorder;
import org.soutalab.celtium.glcompat.streaming.OrphanStreamingBuffer;

/**
 * Checker byte-order regression, acceptance leg 2026-11-30 (jar 43973f250, UHD
 * slot2): all 73 CELTIUM_GLPROBE_DRAW_UV lines for the checker draw reported the
 * UV range collapsed to {@code u=[0.0, 4.6006E-41] v=[0.0, 4.6006E-41]}.
 * 4.6006E-41 is the float whose bits are 0x0000803F - 1.0f (0x3F800000)
 * byte-reversed. The static trace of the real-run supply path (recorder
 * packing, streaming orphan upload, buffer shadows, assembler repack, sink
 * span) found no order-sensitive float conversion anywhere on it: every
 * transfer is a byte copy or a native-order memory write. The byte reversal
 * lived in the readout itself: {@code DirectGlDrawAssembler.describeDrawUv}
 * read the shadow through {@code ByteBuffer.duplicate()} without restoring
 * the byte order - duplicate() resets it to BIG_ENDIAN on current JDKs, the
 * quirk {@code readIndices} in the same class and
 * {@code DirectGlResourceStore.mapBuffer} already guard against - so correct
 * native-order UVs were reported byte-swapped, and only UVs "broke" because
 * the readout reads no other attribute's floats. Reproduced bit-for-bit on
 * JDK 25: a native-order buffer holding 1.0f read through an unrestored
 * duplicate yields exactly 4.6006E-41.
 *
 * <p>This test drives the real-run path end to end - the probe's own
 * submission form (glBegin(GL_QUADS) with per-corner glTexCoord2d, through
 * {@link ImmediateModeRecorder} and the {@link DirectTessellator} packing),
 * the streaming drawer's {@link OrphanStreamingBuffer} upload, the
 * assembler's VAO span to a fake sink, and the production quad draw call -
 * and pins both halves of the contract: the submitted corner UVs
 * (0,0)/(1,0)/(1,1)/(0,1) reach the sink span intact at location 2's slot,
 * and the armed DRAW_UV readout reports {@code u=[0.0,1.0] v=[0.0,1.0]} for
 * the draw, with the byte-swapped fingerprint 4.6006E-41 never appearing.
 *
 * <p>The one substituted link is {@code VertexFormat.setupBufferState}: its
 * production form issues raw LWJGL GL11 calls, which abort a
 * transformer-less test JVM (see Lane3WiringDrawTest's scope note), so the
 * identical pointer/enable sequence is issued through the GLSM statics, as
 * in {@link DirectGlTexcoordStreamingContractTest}.
 */
final class DirectGlStreamingDrawUvContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_QUADS = 0x0007;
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
    private long droppedBefore;
    private OrphanStreamingBuffer orphan;

    @BeforeEach
    void connectSink() throws Exception {
        sink = new DirectGlExecutorTest.FakeSink();
        executor = DirectGlExecutor.EXECUTOR;
        executor.setSink(sink);
        resetStreamSinkIds();
        linkProgram();
        droppedBefore = executor.droppedDraws();
    }

    @AfterEach
    void disconnectSink() throws Exception {
        setDrawUvEnabled(false);
        resetStreamSinkIds();
        if (orphan != null) {
            orphan.destroy();
            orphan = null;
        }
        // Same hand-back as DirectGlTexcoordStreamingContractTest: the GLSM
        // context is process-wide in this JVM.
        GLSMVertexInput.glDisableClientState(GL_COLOR_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glDisableClientState(GL_VERTEX_ARRAY);
        GLSMBuffers.glBindBuffer(GL_ELEMENT_ARRAY_BUFFER, 0);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, 0);
        GLSMVertexInput.glBindVertexArray(0);
        executor.setSink(null);
    }

    @Test
    void streamedCheckerUvArrivesIntactAndTheDrawUvReadoutReportsIt() throws Exception {
        // The probe's submission, through the real immediate-mode machinery:
        // glBegin(GL_QUADS), white colour, per-corner glTexCoord2d + glVertex3f.
        float[][] pos = {{-0.5f, -0.5f}, {0.5f, -0.5f}, {0.5f, 0.5f}, {-0.5f, 0.5f}};
        float[][] uv = {{0f, 0f}, {1f, 0f}, {1f, 1f}, {0f, 1f}};
        ImmediateModeRecorder.begin(GL_QUADS);
        ImmediateModeRecorder.setColor(1f, 1f, 1f, 1f);
        for (int v = 0; v < 4; v++) {
            ImmediateModeRecorder.setTexCoord(uv[v][0], uv[v][1]);
            ImmediateModeRecorder.vertex(pos[v][0], pos[v][1], 0f);
        }
        DirectTessellator tessellator = ImmediateModeRecorder.end();
        assertNotNull(tessellator, "the submission produces a tessellator draw");
        assertEquals(STRIDE, tessellator.getVertexFormat().getVertexSize(),
                "the recorder packs POSITION_TEXTURE_COLOR for a textured coloured quad");
        ByteBuffer packed = tessellator.getWriteBuffer().duplicate();
        assertEquals(4 * STRIDE, packed.remaining(), "four packed vertices");

        // The streaming drawer's upload: a fresh orphan buffer per draw.
        orphan = new OrphanStreamingBuffer();
        orphan.upload(packed);

        int vao = GLSMVertexInput.glGenVertexArrays();
        GLSMVertexInput.glBindVertexArray(vao);
        GLSMBuffers.glBindBuffer(GL_ARRAY_BUFFER, orphan.getBufferId());
        // The exact call sequence VertexFormat.setupBufferState issues for
        // POSITION_TEXTURE_COLOR, through the GLSM statics (see class note).
        GLSMVertexInput.glVertexPointer(3, GL_FLOAT, STRIDE, 0L);
        GLSMVertexInput.glEnableClientState(GL_VERTEX_ARRAY);
        GLSMVertexInput.glTexCoordPointer(2, GL_FLOAT, STRIDE, 12L);
        GLSMVertexInput.glEnableClientState(GL_TEXTURE_COORD_ARRAY);
        GLSMVertexInput.glColorPointer(4, GL_UNSIGNED_BYTE, STRIDE, 20L);
        GLSMVertexInput.glEnableClientState(GL_COLOR_ARRAY);

        // The production quad draw, with the DRAW_UV readout armed.
        int drawsBefore = sink.draws.size();
        PrintStream originalOut = System.out;
        ByteArrayOutputStream captured = new ByteArrayOutputStream();
        setDrawUvEnabled(true);
        try {
            System.setOut(new PrintStream(captured, true, StandardCharsets.UTF_8));
            QuadConverter.drawQuadsAsTriangles(0, 4);
        } finally {
            System.setOut(originalOut);
            setDrawUvEnabled(false);
        }

        assertEquals(droppedBefore, executor.droppedDraws(), "the checker draw must not drop");
        assertEquals(drawsBefore + 1, sink.draws.size(), "exactly one draw reaches the sink");
        VertexBindingSpan span = sink.draws.get(sink.draws.size() - 1).vertices();
        Map<Integer, DirectGlVulkanSink.AttribDesc> byLocation = byLocation(span);
        DirectGlVulkanSink.AttribDesc texcoord = byLocation.get(2);
        assertNotNull(texcoord, "location 2 (texcoord) is live in the span layout");
        assertEquals(VK10.VK_FORMAT_R32G32_SFLOAT, texcoord.vkFormat(),
                "location 2 carries the UV as f32x2");

        // The span is the repacked canonical stream (pos 12B, colour 4B, uv 8B
        // per vertex): the UV floats at location 2's slot are the submitted
        // corner values, intact through the streaming upload.
        ByteBuffer stream = sink.bufferBytes.get(span.bufferHandle());
        assertNotNull(stream, "the sink holds the streamed vertex bytes");
        for (int v = 0; v < 4; v++) {
            int uvOffset = v * STRIDE + 16;
            assertEquals(uv[v][0], stream.getFloat(uvOffset), 0.0f,
                    "vertex " + v + " U at location 2's slot");
            assertEquals(uv[v][1], stream.getFloat(uvOffset + 4), 0.0f,
                    "vertex " + v + " V at location 2's slot");
        }

        // The readout half of the contract: the armed line for this draw
        // reports the true range. Before the fix it reported the byte-swapped
        // fingerprint u=[0.0, 4.6006E-41] v=[0.0, 4.6006E-41] for these bytes.
        String out = captured.toString(StandardCharsets.UTF_8);
        assertTrue(out.contains("CELTIUM_GLPROBE_DRAW_UV"),
                "the armed readout emits a line for the draw");
        assertTrue(out.contains("u=[0.0,1.0]"), "the readout reports the true U range");
        assertTrue(out.contains("v=[0.0,1.0]"), "the readout reports the true V range");
        assertFalse(out.contains("4.6006E-41"),
                "the byte-swapped 1.0 (bits 0x0000803F) must never appear in the readout");
    }

    // -- helpers ----------------------------------------------------------------

    /**
     * The assembler's streaming sink handles are issued by whichever sink was
     * connected when the previous streamed draw ran, and they outlive that
     * sink: the next streamed draw destroys the remembered handle in the NEW
     * sink, whose counter may have reissued the same number to the fresh
     * stream buffer itself - silently eating the write (this is what turned
     * DirectGlTexcoordStreamingContractTest red when this class first ran
     * before it). Production connects one sink for the process lifetime, so
     * the stale handles only ever bite across test-class sink swaps; this
     * class hands them back at zero, the state a fresh executor starts in.
     */
    private void resetStreamSinkIds() throws Exception {
        Field runtimeField = DirectGlExecutor.class.getDeclaredField("runtime");
        runtimeField.setAccessible(true);
        DirectGlRuntime runtime = (DirectGlRuntime) runtimeField.get(executor);
        Field vertex = DirectGlDrawAssembler.class.getDeclaredField("streamVertexSinkId");
        vertex.setAccessible(true);
        vertex.setLong(runtime.drawAssembler, 0L);
        Field index = DirectGlDrawAssembler.class.getDeclaredField("streamIndexSinkId");
        index.setAccessible(true);
        index.setLong(runtime.drawAssembler, 0L);
    }

    private static void setDrawUvEnabled(boolean value) throws Exception {
        Field enabled = GlProbeDrawUvLog.class.getDeclaredField("enabled");
        enabled.setAccessible(true);
        enabled.setBoolean(null, value);
    }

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

    private static Map<Integer, DirectGlVulkanSink.AttribDesc> byLocation(VertexBindingSpan span) {
        Map<Integer, DirectGlVulkanSink.AttribDesc> out = new HashMap<>();
        assertNotNull(span.attribs(), "the span carries its layout");
        for (DirectGlVulkanSink.AttribDesc desc : span.attribs()) {
            out.put(desc.location(), desc);
        }
        return out;
    }
}
