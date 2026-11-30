package org.soutalab.facet.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.soutalab.facet.glcompat.backend.DirectGlExecutorTest.FakeSink;

/**
 * The bug-hunt-4 object-lifetime contracts (BUG-HUNT-4-2026-12-01, all P2):
 * GL's deferred-deletion and re-specification semantics across the converter's
 * record stores.
 *
 * <p>BH4-1: re-specifying a texture (glTexImage / glTexStorage with a new size)
 * updated only the record, so the sink texture kept its creation dimensions -
 * later writes sized for the new shape were refused by the sink, and a
 * framebuffer realizing against the enlarged record could never be created.
 *
 * <p>BH4-2: glDeleteTextures never detached the texture from framebuffers, so a
 * realized sink framebuffer kept the destroyed texture's image and view.
 *
 * <p>BH4-3: glDeleteBuffers removed the record even while a vertex array still
 * referenced the buffer, so every later draw through the array failed its
 * readiness gate. GL flags such a buffer and keeps it alive until the last
 * array releases it.
 *
 * <p>BH4-4: glDeleteShader removed an attached shader's record immediately, so
 * the program's next link silently skipped the missing stage and failed. GL
 * flags an attached shader until it is detached from every program.
 *
 * <p>BH4-5: a sink swap forgot only the draw assembler's stream buffers; every
 * other record kept the outgoing sink's ids, and the incoming sink restarts
 * its numbering, so guest writes and destroys under a remembered id hit the
 * new sink's own unrelated objects.
 */
class DirectGlObjectLifetimeContractTest {

    private static final int GL_TRIANGLES = 0x0004;
    private static final int GL_ARRAY_BUFFER = 0x8892;
    private static final int GL_ELEMENT_ARRAY_BUFFER = 0x8893;
    private static final int GL_FLOAT = 0x1406;
    private static final int GL_UNSIGNED_BYTE = 0x1401;
    private static final int GL_UNSIGNED_INT = 0x1405;
    private static final int GL_STATIC_DRAW = 0x88E4;
    private static final int GL_TEXTURE_2D = 0x0DE1;
    private static final int GL_RGBA = 0x1908;
    private static final int GL_FRAMEBUFFER = 0x8D40;
    private static final int GL_COLOR_ATTACHMENT0 = 0x8CE0;
    private static final int GL_COLOR_BUFFER_BIT = 0x4000;
    private static final int GL_FRAMEBUFFER_COMPLETE = 0x8CD5;
    private static final int GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT = 0x8CD7;
    private static final int GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME = 0x8CD1;
    private static final int GL_VERTEX_SHADER = 0x8B31;
    private static final int GL_FRAGMENT_SHADER = 0x8B30;
    private static final int GL_LINK_STATUS = 0x8B82;
    private static final int GL_DELETE_STATUS = 0x8B80;

    private static DirectGlExecutor executorWith(FakeSink sink) {
        DirectGlExecutor executor = new DirectGlExecutor();
        executor.setSink(sink);
        return executor;
    }

    private static ByteBuffer rgbaPixels(int width, int height) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder());
        for (int i = 0; i < bytes.capacity(); i++) {
            bytes.put(i, (byte) 0x40);
        }
        return bytes;
    }

    private static ByteBuffer floats(float... values) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder());
        bytes.asFloatBuffer().put(values);
        bytes.position(0);
        return bytes;
    }

    private static ByteBuffer ints(int... values) {
        ByteBuffer bytes = ByteBuffer.allocateDirect(values.length * 4).order(ByteOrder.nativeOrder());
        bytes.asIntBuffer().put(values);
        bytes.position(0);
        return bytes;
    }

    private static int linkPositionProgram(DirectGlExecutor executor) {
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
                void main() { gl_FragColor = vec4(1.0); }
                """);
        executor.attachShader(program, fs);
        executor.linkProgram(program);
        return program;
    }

    private static void assumeCompilerAvailable(DirectGlExecutor executor) {
        int control = linkPositionProgram(executor);
        Assumptions.assumeTrue(executor.getProgrami(control, GL_LINK_STATUS) == 1,
                "shader compiler unavailable or translator refused in this JVM");
    }

    // -- BH4-1: texture re-specification --------------------------------------

    @Test
    void textureRespecificationRecreatesTheSinkTexture() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(64, 64));
        assertEquals(1, sink.textureSizes.size());
        long firstId = sink.textureSizes.keySet().iterator().next();
        assertTrue(Arrays.equals(new int[] {64, 64}, sink.textureSizes.get(firstId)));

        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 128, 32, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(128, 32));
        assertEquals(1, sink.textureSizes.size(),
                "the re-specification retires the stale sink texture instead of leaving it beside the new one");
        long secondId = sink.textureSizes.keySet().iterator().next();
        assertTrue(secondId != firstId, "the re-specification created a fresh sink texture");
        assertTrue(Arrays.equals(new int[] {128, 32}, sink.textureSizes.get(secondId)),
                "the live sink texture carries the new shape");
        long[] lastWrite = sink.textureWrites.get(sink.textureWrites.size() - 1);
        assertEquals(secondId, lastWrite[0], "the new shape's pixels land in the new sink texture");
        assertEquals(128, lastWrite[4]);
        assertEquals(32, lastWrite[5]);
    }

    @Test
    void textureRespecificationInvalidatesAttachingFramebuffers() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(64, 64));
        int fbo = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        executor.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(1, sink.clears.size());
        long firstTarget = sink.clears.get(0).target();

        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 128, 128, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(128, 128));
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(2, sink.clears.size());
        assertTrue(sink.clears.get(1).target() != firstTarget,
                "the framebuffer is realized again against the re-created texture, not reused stale");
    }

    // -- BH4-2: texture deletion detaches from framebuffers --------------------

    @Test
    void deletedTextureDetachesFromFramebuffers() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 64, 64, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(64, 64));
        int fbo = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        executor.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        assertEquals(GL_FRAMEBUFFER_COMPLETE, executor.checkFramebufferStatus(GL_FRAMEBUFFER));
        assertEquals(texture, executor.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER,
                GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME));
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(1, sink.clears.size(), "the framebuffer realizes while the texture lives");

        executor.deleteTextures(texture);
        assertEquals(0, executor.getFramebufferAttachmentParameteri(GL_FRAMEBUFFER,
                GL_COLOR_ATTACHMENT0, GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME),
                "deletion detaches the texture from the framebuffer");
        assertEquals(GL_FRAMEBUFFER_INCOMPLETE_MISSING_ATTACHMENT,
                executor.checkFramebufferStatus(GL_FRAMEBUFFER),
                "a framebuffer whose only attachment was deleted reports incomplete");
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(1, sink.clears.size(),
                "no clear reaches the sink framebuffer that held the destroyed texture");
    }

    // -- BH4-3: VAO-referenced buffer deletion is deferred ---------------------

    @Test
    void vertexArrayReferencedBuffersSurviveDeletionUntilTheArrayReleasesThem() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        assumeCompilerAvailable(executor);
        int program = linkPositionProgram(executor);
        executor.useProgram(program);

        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int vertices = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, vertices);
        executor.bufferData(GL_ARRAY_BUFFER,
                floats(-1f, -1f, 1f, -1f, 0f, 1f), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        int indices = executor.genBuffers();
        executor.bindBuffer(GL_ELEMENT_ARRAY_BUFFER, indices);
        executor.bufferData(GL_ELEMENT_ARRAY_BUFFER, ints(0, 1, 2), GL_STATIC_DRAW);
        long vertexSinkId = sink.bufferBytes.keySet().stream()
                .filter(id -> sink.bufferBytes.get(id).capacity() == 24).findFirst().orElseThrow();
        long indexSinkId = sink.bufferBytes.keySet().stream()
                .filter(id -> sink.bufferBytes.get(id).capacity() == 12).findFirst().orElseThrow();

        executor.deleteBuffers(vertices);
        executor.deleteBuffers(indices);
        assertTrue(executor.isBuffer(vertices),
                "a buffer the array references is flagged, not deleted");
        assertTrue(executor.isBuffer(indices));

        executor.drawElements(GL_TRIANGLES, 3, GL_UNSIGNED_INT, 0);
        assertEquals(1, sink.draws.size(),
                "draws through the array still present after the guest deleted its buffers");

        executor.deleteVertexArrays(vao);
        assertFalse(executor.isBuffer(vertices),
                "the array's death releases the flagged vertex buffer");
        assertFalse(executor.isBuffer(indices),
                "the array's death releases the flagged element buffer");
        assertFalse(sink.bufferBytes.containsKey(vertexSinkId),
                "release destroys the vertex buffer's sink copy");
        assertFalse(sink.bufferBytes.containsKey(indexSinkId),
                "release destroys the element buffer's sink copy");
    }

    // -- BH4-4: attached shader deletion is deferred ---------------------------

    @Test
    void attachedShaderSurvivesDeletionUntilDetached() {
        FakeSink sink = new FakeSink();
        DirectGlExecutor executor = executorWith(sink);
        assumeCompilerAvailable(executor);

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
                void main() { gl_FragColor = vec4(1.0); }
                """);
        executor.attachShader(program, fs);

        executor.deleteShader(vs);
        executor.deleteShader(fs);
        assertEquals(1, executor.getShaderi(vs, GL_DELETE_STATUS),
                "an attached shader is flagged for deletion, not deleted");
        assertTrue(executor.isShader(vs), "the flagged shader still exists");

        executor.linkProgram(program);
        assertEquals(1, executor.getProgrami(program, GL_LINK_STATUS),
                "the flagged shaders still link");

        executor.detachShader(program, vs);
        assertFalse(executor.isShader(vs),
                "detaching the last reference retires the flagged shader");
        assertTrue(executor.isShader(fs), "the still-attached flagged shader lives on");
        executor.deleteProgram(program);
        assertFalse(executor.isShader(fs),
                "program deletion detaches and retires the flagged shader");
    }

    // -- BH4-5: sink swap forgets every record's sink identity -----------------

    @Test
    void sinkSwapKeepsDeletesFromHittingTheNewSinksOwnObjects() {
        FakeSink sinkA = new FakeSink();
        FakeSink sinkB = new FakeSink();
        DirectGlExecutor executor = executorWith(sinkA);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 16, 16, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(16, 16));
        int buffer = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, buffer);
        executor.bufferData(GL_ARRAY_BUFFER, floats(1f, 2f, 3f, 4f), GL_STATIC_DRAW);
        int texture2 = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture2);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 32, 32, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(32, 32));
        assertEquals(2, sinkA.textureSizes.size());
        assertEquals(1, sinkA.bufferBytes.size());

        executor.setSink(sinkB);
        // The incoming sink numbers its own first objects exactly where the
        // outgoing sink numbered the records above.
        int textureB = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, textureB);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 8, 8, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(8, 8));
        int bufferB = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, bufferB);
        executor.bufferData(GL_ARRAY_BUFFER, floats(5f, 6f), GL_STATIC_DRAW);
        long textureBId = sinkB.textureSizes.keySet().iterator().next();
        long bufferBId = sinkB.bufferBytes.keySet().iterator().next();

        // A surviving old texture re-creates into the new sink at its point of need.
        executor.bindTexture(GL_TEXTURE_2D, texture2);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 32, 32, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(32, 32));
        assertTrue(sinkB.textureSizes.values().stream()
                        .anyMatch(size -> Arrays.equals(size, new int[] {32, 32})),
                "the swapped texture re-specifies into the new sink");

        executor.deleteTextures(texture);
        assertTrue(sinkB.textureSizes.containsKey(textureBId),
                "deleting the old sink's texture must not destroy the new sink's own texture");
        executor.deleteBuffers(buffer);
        assertTrue(sinkB.bufferBytes.containsKey(bufferBId),
                "deleting the old sink's buffer must not destroy the new sink's own buffer");
    }

    @Test
    void sinkSwapRealizesFramebufferAttachmentsInTheNewSink() {
        FakeSink sinkA = new FakeSink();
        FakeSink sinkB = new FakeSink();
        DirectGlExecutor executor = executorWith(sinkA);
        int texture = executor.genTextures();
        executor.bindTexture(GL_TEXTURE_2D, texture);
        executor.texImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 24, 24, 0, GL_RGBA, GL_UNSIGNED_BYTE,
                rgbaPixels(24, 24));
        int renderbuffer = executor.genRenderbuffers();
        executor.bindRenderbuffer(0x8D41, renderbuffer); // GL_RENDERBUFFER
        executor.renderbufferStorage(0x8D41, 0x1902, 24, 24); // GL_DEPTH_COMPONENT
        int fbo = executor.genFramebuffers();
        executor.bindFramebuffer(GL_FRAMEBUFFER, fbo);
        executor.framebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
        executor.framebufferRenderbuffer(GL_FRAMEBUFFER, 0x8D00, 0x8D41, renderbuffer); // GL_DEPTH_ATTACHMENT
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(1, sinkA.clears.size());

        executor.setSink(sinkB);
        executor.clear(GL_COLOR_BUFFER_BIT);
        assertEquals(1, sinkB.clears.size(),
                "the framebuffer realizes in the new sink after the swap");
        assertEquals(2, sinkB.textureSizes.size(),
                "both the texture and the renderbuffer re-create in the new sink");
    }

    @Test
    void sinkSwapRecreatesProgramsInTheNewSinkAtTheDrawGate() {
        FakeSink sinkA = new FakeSink();
        FakeSink sinkB = new FakeSink();
        DirectGlExecutor executor = executorWith(sinkA);
        assumeCompilerAvailable(executor);
        int program = linkPositionProgram(executor);
        executor.useProgram(program);
        int vao = executor.genVertexArrays();
        executor.bindVertexArray(vao);
        int vertices = executor.genBuffers();
        executor.bindBuffer(GL_ARRAY_BUFFER, vertices);
        executor.bufferData(GL_ARRAY_BUFFER,
                floats(-1f, -1f, 1f, -1f, 0f, 1f), GL_STATIC_DRAW);
        executor.vertexAttribPointer(0, 2, GL_FLOAT, false, 8, 0);
        executor.enableVertexAttribArray(0);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(1, sinkA.draws.size(), "the program draws in the first sink");

        executor.setSink(sinkB);
        executor.drawArrays(GL_TRIANGLES, 0, 3);
        assertEquals(1, sinkB.draws.size(),
                "the draw gate re-creates the program in the new sink from its retained bundle");
        long handleInB = sinkB.draws.get(0).state().programHandle();
        assertTrue(sinkB.programAttribs.containsKey(handleInB),
                "the handle the draw used was created and registered in the new sink, "
                        + "not the old sink's handle carried over");
        assertEquals(401L, sinkB.nextProgram,
                "the new sink issued exactly one program: the re-creation");
    }
}
