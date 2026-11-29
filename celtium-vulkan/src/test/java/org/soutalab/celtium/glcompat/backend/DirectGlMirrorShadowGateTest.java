package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.celtium.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.celtium.vulkan.BufferStorageRecord;

/**
 * The draw gate's point-of-need shadow for buffers whose bytes never passed the
 * resource store (glprobe seat A, second form): a name minted on the transformer's
 * raw-LWJGL route comes from the shared RenderObjectIds window, not from the store's
 * genBuffers, so no record exists, and that route's buffer-data handler mirrors the
 * bytes into the capture layer's byte store only. The display-list VBOs and EBOs the
 * renderer's own VAO helpers build take exactly that route, so every playback of a
 * compiled list fell as attrib-buffer-unready (measured: buf=192, one drop per frame,
 * record absent at compile time and at playback, unaffected by the recording-pause
 * symmetrisation, which governs a different layer). The gate now adopts the mirrored
 * bytes as the shadow at the point of need.
 */
class DirectGlMirrorShadowGateTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_SHORT = 0x1403;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** An id far outside every counter in play: never gen'd through the store. */
    private static final int MIRROR_ONLY_VBO = 1_700_101;
    private static final int MIRROR_ONLY_EBO = 1_700_102;
    private static final int UNKNOWN_BUFFER = 1_700_103;

    /** Links the GTCEu-bloom-shaped program the executor tests use. */
    private static int linkBloomProgram(DirectGlExecutor executor) {
        int program = executor.createProgram();
        int vs = executor.createShader(GL_VERTEX_SHADER);
        executor.shaderSource(vs, """
                #version 120
                attribute vec2 position;
                void main() { gl_Position = vec4(position, 0.0, 1.0); }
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
        return program;
    }

    private static ByteBuffer vertices() {
        ByteBuffer vertices = ByteBuffer.allocateDirect(3 * 2 * 4).order(ByteOrder.nativeOrder());
        vertices.asFloatBuffer().put(new float[] {-1f, -1f, 1f, -1f, 0f, 1f});
        vertices.position(0);
        return vertices;
    }

    /** Writes bytes exactly where the raw-LWJGL route writes them: the capture mirror. */
    private static void mirrorOnlyUpload(int name, ByteBuffer bytes) {
        BufferStorageRecord.current().bufferDataFor(name, bytes.remaining(), MemoryUtil.memAddress(bytes));
    }

    @Test
    void mirrorOnlyAttributeBufferDrawsAtTheGate() {
        DirectGlExecutor executor = new DirectGlExecutor();
        mirrorOnlyUpload(MIRROR_ONLY_VBO, vertices());
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.bindBuffer(GL_ARRAY_BUFFER, MIRROR_ONLY_VBO);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore, executor.droppedDraws(),
                "a buffer whose bytes sit in the capture mirror must not fall as attrib-buffer-unready");
        assertEquals(1, sink.draws.size(), "the draw reaches the sink");
        assertTrue(sink.bufferBytes.values().stream().anyMatch(bytes -> bytes.capacity() == 24),
                "the gate materialised the sink buffer from the mirrored bytes");
    }

    @Test
    void mirrorOnlyElementBufferDrawsAtTheGate() {
        DirectGlExecutor executor = new DirectGlExecutor();
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, vertices(), 0x88E4);
        ByteBuffer indexBytes = ByteBuffer.allocateDirect(3 * 2).order(ByteOrder.nativeOrder());
        indexBytes.asShortBuffer().put(new short[] {0, 1, 2});
        indexBytes.position(0);
        mirrorOnlyUpload(MIRROR_ONLY_EBO, indexBytes);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, MIRROR_ONLY_EBO);

        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int droppedBefore = executor.droppedDraws();
        executor.drawElements(GL_TRIANGLES, 3, GL_UNSIGNED_SHORT, 0L);
        assertEquals(droppedBefore, executor.droppedDraws(),
                "a mirror-only element buffer must not fall as element-buffer-unready");
        assertEquals(1, sink.draws.size(), "the indexed draw reaches the sink");
    }

    @Test
    void bufferUnknownToStoreAndMirrorStillFallsAtTheGate() {
        DirectGlExecutor executor = new DirectGlExecutor();
        FakeSink sink = new FakeSink();
        executor.setSink(sink);
        int program = linkBloomProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        executor.useProgram(program);

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.bindBuffer(GL_ARRAY_BUFFER, UNKNOWN_BUFFER);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);

        int droppedBefore = executor.droppedDraws();
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(droppedBefore + 1, executor.droppedDraws(),
                "the gate still creates nothing from nothing: an unknown buffer falls");
        assertEquals(0, sink.draws.size());
    }
}
