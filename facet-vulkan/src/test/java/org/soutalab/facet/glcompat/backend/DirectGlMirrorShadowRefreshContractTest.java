package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.core.glcompat.VertexBindingSpan;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;
import org.soutalab.facet.vulkan.BufferStorageRecord;
import org.soutalab.facet.vulkan.GlsmBufferState;

/**
 * The mirror adoption's freshness contract, behind fp2 rerun #12 (2026-12-01):
 * 3,496,276 {@code repack_failed} drops, every preserved context the same seat -
 * a shadow capacity of 16,384 against draw ranges starting at vertex 44k+. fp2's
 * bake storage lives entirely on the capture-mirror route (its buffer-data and
 * sub-data calls mirror the bytes and never forward them to the resource store),
 * so the store's shadow is the point-of-need adoption of the mirror's bytes. The
 * adoption was a one-time copy: the mirror kept receiving the storage's growth
 * (first allocation 16,384 bytes = 1,024 vertices, real extent ~808 KB within
 * seconds) and its in-place rewrites, while the copy stayed frozen at the
 * adoption moment, and every draw past vertex 1,024 failed the repack bounds
 * check against a capacity the real buffer no longer had.
 * <p>
 * The pins: a mirror buffer grown after adoption serves draws at its new extent
 * with the new bytes; an in-place mirror rewrite at the same size is visible to
 * the next draw; and an extent past even the grown mirror still drops - the
 * refresh adopts what the mirror actually holds, it does not loosen the check.
 */
final class DirectGlMirrorShadowRefreshContractTest {

    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;

    /** Ids far outside every counter in play: never gen'd through the store. */
    private static final int GROWN_VBO = 1_700_201;
    private static final int REWRITTEN_VBO = 1_700_202;

    private static DirectGlExecutor executorWith(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static int linkProgram(DirectGlExecutor executor) {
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
        Assumptions.assumeTrue(executor.getProgrami(program, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
        return program;
    }

    /** {@code vertices} vec3 vertices in the repack test's pattern: vertex v reads (10v+1, 10v+2, 10v+3). */
    private static ByteBuffer positionBytes(int vertices) {
        ByteBuffer data = ByteBuffer.allocateDirect(vertices * 12).order(ByteOrder.nativeOrder());
        for (int v = 0; v < vertices; v++) {
            data.putFloat(v * 12, v * 10f + 1f);
            data.putFloat(v * 12 + 4, v * 10f + 2f);
            data.putFloat(v * 12 + 8, v * 10f + 3f);
        }
        data.position(0);
        return data;
    }

    /** Writes bytes exactly where the raw-LWJGL route writes them: the capture mirror. */
    private static void mirrorUpload(int name, ByteBuffer bytes) {
        BufferStorageRecord.current().bufferDataFor(name, bytes.remaining(), MemoryUtil.memAddress(bytes));
    }

    /**
     * The split-buffer geometry of the baseVertex pins, with attrib 0's buffer
     * mirror-only: two buffers force the repack path, and only attrib 0 can fail
     * its bounds check - attrib 1's store-owned buffer is sized for the full
     * {@code texcoordVertices} from the start.
     */
    private static void bindSplitGeometry(DirectGlExecutor executor, int mirrorName, int texcoordVertices) {
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        executor.bindBuffer(GL_ARRAY_BUFFER, mirrorName);
        executor.vertexAttribPointer(0, 3, GL_FLOAT, false, 12, 0);
        executor.enableVertexAttribArray(0);
        int texcoords = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, texcoords);
        ByteBuffer texcoordData = ByteBuffer.allocateDirect(texcoordVertices * 8).order(ByteOrder.nativeOrder());
        for (int v = 0; v < texcoordVertices; v++) {
            texcoordData.putFloat(v * 8, v + 0.5f);
            texcoordData.putFloat(v * 8 + 4, v + 0.25f);
        }
        executor.bufferData(GL_ARRAY_BUFFER, texcoordData, GL_STATIC_DRAW);
        executor.vertexAttribPointer(1, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(1);
        int element = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, element);
        ByteBuffer indexData = ByteBuffer.allocateDirect(3 * 4).order(ByteOrder.nativeOrder());
        indexData.putInt(0, 0);
        indexData.putInt(4, 1);
        indexData.putInt(8, 2);
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, indexData, GL_STATIC_DRAW);
    }

    @Test
    void mirrorGrowthAfterAdoptionServesTheNewExtent() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor, GROWN_VBO, 64);
        // The adoption moment: the mirror holds the storage's first 8 vertices.
        mirrorUpload(GROWN_VBO, positionBytes(8));

        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 5);
        assertEquals(0, executor.droppedDraws(), "the in-extent draw submits");
        assertEquals(1, sink.draws.size());

        // fp2's growth, mirror-side only: a respec to 64 vertices with the full
        // contents. The store is never told - the next draw must re-adopt.
        mirrorUpload(GROWN_VBO, positionBytes(64));

        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 61);
        assertEquals(0, executor.droppedDraws(),
                "a draw at the grown extent must not fail against the adoption-moment capacity");
        assertEquals(2, sink.draws.size());
        VertexBindingSpan span = sink.draws.get(1).vertices();
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        int streamBase = (int) span.offsetBytes();
        for (int v = 0; v < 3; v++) {
            int src = 61 + v;
            assertEquals(src * 10f + 1f, written.getFloat(streamBase + v * 20),
                    "span vertex " + v + " is source vertex " + src + " of the grown mirror");
        }

        // No loosening: vertex 64 is past even the grown mirror, so this drops.
        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 62);
        assertEquals(1, executor.droppedDraws(),
                "an extent past the mirror's real size still refuses");
        assertEquals(2, sink.draws.size());
    }

    @Test
    void mirrorRewriteAtTheSameSizeReachesTheNextDraw() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        executor.useProgram(linkProgram(executor));
        bindSplitGeometry(executor, REWRITTEN_VBO, 8);
        mirrorUpload(REWRITTEN_VBO, positionBytes(8));

        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 5);
        assertEquals(0, executor.droppedDraws());
        assertEquals(1, sink.draws.size());
        VertexBindingSpan firstSpan = sink.draws.get(0).vertices();
        ByteBuffer firstBytes = sink.bufferBytes.get(firstSpan.bufferHandle());
        assertEquals(51f, firstBytes.getFloat((int) firstSpan.offsetBytes()),
                "span vertex 0 starts as source vertex 5");

        // An in-place rewrite of the mirror's storage - the pair of operations the
        // capture route's sub-data handler performs (write into the storage, then
        // record the write on the mirror's generation).
        ByteBuffer storage = GlsmBufferState.current().storage(REWRITTEN_VBO);
        storage.putFloat(5 * 12, 999f);
        storage.putFloat(5 * 12 + 4, 998f);
        storage.putFloat(5 * 12 + 8, 997f);
        GlsmBufferState.current().noteStorageWrite(REWRITTEN_VBO);

        executor.drawElementsBaseVertex(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0L, 5);
        assertEquals(0, executor.droppedDraws());
        assertEquals(2, sink.draws.size());
        VertexBindingSpan span = sink.draws.get(1).vertices();
        ByteBuffer written = sink.bufferBytes.get(span.bufferHandle());
        int streamBase = (int) span.offsetBytes();
        assertEquals(999f, written.getFloat(streamBase),
                "the rewritten mirror bytes, not the adoption-moment copy, are repacked");
        assertEquals(998f, written.getFloat(streamBase + 4));
        assertEquals(997f, written.getFloat(streamBase + 8));
    }
}
