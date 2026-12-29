package org.soutalab.facet.glcompat;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;
import java.nio.LongBuffer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;

/**
 * A DSA vertex-array getter with an undefined pname, or an index
 * outside the tracked locations on the indexed spellings, records
 * its GL error and writes nothing. The getters used to answer 0
 * with {@code GL_NO_ERROR} and overwrite the caller's buffer, so a
 * refused query was indistinguishable from a real zero answer.
 * Defined-but-untracked pnames stay accepted with their historical
 * 0 answer, the tracked boundary index stays valid, and validation
 * order matches the sibling seats: index first
 * ({@code GL_INVALID_VALUE}), then vaobj 0
 * ({@code GL_INVALID_OPERATION}), then pname
 * ({@code GL_INVALID_ENUM}). Getters are immediate queries, so a
 * refusal inside {@code GL_COMPILE} errors at once and replay
 * records nothing.
 */
final class VertexArrayQueryRefusalErrorContractTest {

    private static final int GL_COMPILE = 0x1300;
    private static final int GL_ELEMENT_ARRAY_BUFFER_BINDING = 0x8895;
    private static final int GL_VERTEX_ATTRIB_ARRAY_ENABLED = 0x8622;
    private static final int GL_VERTEX_ATTRIB_ARRAY_SIZE = 0x8623;
    private static final int GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING = 0x889F;
    private static final int GL_VERTEX_ATTRIB_BINDING = 0x82D4;
    private static final int GL_VERTEX_ATTRIB_RELATIVE_OFFSET = 0x82D5;
    private static final int GL_VERTEX_BINDING_BUFFER = 0x8F4F;
    private static final int GL_VERTEX_BINDING_OFFSET = 0x82D8;
    private static final int UNDEFINED_PNAME = 0x7FFF;
    private static final int SENTINEL = 780263;
    // Id no other test in this module compiles, so the shared static
    // cache cannot collide.
    private static final int LIST_ID = 780263;

    private final boolean savedBypassCache = GLStateManager.BYPASS_CACHE;

    @BeforeEach
    void ensureVaoManagerInitialized() {
        final GLContextState ctx = GLStateManager.ctx();
        if (ctx.defaultVAO == 0) {
            ctx.defaultVAO = DirectGlExecutor.EXECUTOR.genVertexArrays();
        }
        if (!ctx.vaos.isInitialized()) {
            ctx.boundVAO = ctx.defaultVAO;
            ctx.vaos.init(ctx.defaultVAO);
        }
    }

    @AfterEach
    void cleanup() {
        DisplayListManager.glDeleteLists(LIST_ID, 1);
        DisplayListManager.abortIfLeaked();
        GLStateManager.BYPASS_CACHE = savedBypassCache;
        DirectGlExecutor.EXECUTOR.getError();
    }

    // Direct native-order buffers: a heap buffer has no native
    // address, so a valid getter writing through it would segfault
    // the JVM instead of answering.
    private static IntBuffer directInt() {
        return ByteBuffer.allocateDirect(Integer.BYTES)
                .order(ByteOrder.nativeOrder()).asIntBuffer();
    }

    private static LongBuffer directLong() {
        return ByteBuffer.allocateDirect(Long.BYTES)
                .order(ByteOrder.nativeOrder()).asLongBuffer();
    }

    private static void assertError(int expected, String spelling) {
        assertEquals(expected, DirectGlExecutor.EXECUTOR.getError(), spelling);
    }

    @Test
    void undefinedPnameAndOutOfRangeIndexRefuseInBothCacheModes() {
        final int bound = GLStateManager.ctx().boundVAO;
        assertTrue(bound != 0, "the bound VAO is a generated name");
        for (boolean bypass : new boolean[] {false, true}) {
            GLStateManager.BYPASS_CACHE = bypass;
            DirectGlExecutor.EXECUTOR.getError();
            final int generation = GLStateManager.ctx().batchStateGeneration;
            final int boundEbo = GLStateManager.ctx().vaos.boundEBO;
            final String mode = " (BYPASS_CACHE=" + bypass + ")";
            final IntBuffer params = directInt();
            final LongBuffer params64 = directLong();

            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayiv(bound, UNDEFINED_PNAME,
                    MemoryUtil.memAddress(params));
            assertError(GL11.GL_INVALID_ENUM,
                    "glGetVertexArrayiv undefined pname" + mode);
            assertEquals(SENTINEL, params.get(0),
                    "a refused glGetVertexArrayiv writes nothing" + mode);

            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15, UNDEFINED_PNAME,
                    MemoryUtil.memAddress(params));
            assertError(GL11.GL_INVALID_ENUM,
                    "glGetVertexArrayIndexediv undefined pname" + mode);
            assertEquals(SENTINEL, params.get(0),
                    "a refused glGetVertexArrayIndexediv writes nothing" + mode);

            params64.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexed64iv(bound, 15,
                    GL_VERTEX_ATTRIB_ARRAY_ENABLED, MemoryUtil.memAddress(params64));
            assertError(GL11.GL_INVALID_ENUM,
                    "glGetVertexArrayIndexed64iv attrib pname is undefined there" + mode);
            assertEquals(SENTINEL, params64.get(0),
                    "a refused glGetVertexArrayIndexed64iv writes nothing" + mode);

            for (int index : new int[] {-1, 16}) {
                params.put(0, SENTINEL);
                GLSMVertexInput.glGetVertexArrayIndexediv(bound, index,
                        GL_VERTEX_ATTRIB_ARRAY_ENABLED, MemoryUtil.memAddress(params));
                assertError(GL11.GL_INVALID_VALUE,
                        "glGetVertexArrayIndexediv index " + index + mode);
                assertEquals(SENTINEL, params.get(0),
                        "an out-of-range index writes nothing" + mode);
                params64.put(0, SENTINEL);
                GLSMVertexInput.glGetVertexArrayIndexed64iv(bound, index,
                        GL_VERTEX_BINDING_OFFSET, MemoryUtil.memAddress(params64));
                assertError(GL11.GL_INVALID_VALUE,
                        "glGetVertexArrayIndexed64iv index " + index + mode);
                assertEquals(SENTINEL, params64.get(0),
                        "an out-of-range index writes nothing" + mode);
            }

            // Precedence, both doubly-invalid orders: the index guard
            // answers before the pname, and vaobj 0 before the pname.
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 16, UNDEFINED_PNAME,
                    MemoryUtil.memAddress(params));
            assertError(GL11.GL_INVALID_VALUE,
                    "index and pname both invalid records GL_INVALID_VALUE" + mode);
            GLSMVertexInput.glGetVertexArrayiv(0, UNDEFINED_PNAME,
                    MemoryUtil.memAddress(params));
            assertError(GL11.GL_INVALID_OPERATION,
                    "vaobj 0 and pname both invalid records GL_INVALID_OPERATION" + mode);
            GLSMVertexInput.glGetVertexArrayIndexediv(0, 16,
                    GL_VERTEX_ATTRIB_ARRAY_ENABLED, MemoryUtil.memAddress(params));
            assertError(GL11.GL_INVALID_VALUE,
                    "vaobj 0 and index both invalid records GL_INVALID_VALUE" + mode);

            // A refused getter records its error even with no buffer.
            GLSMVertexInput.glGetVertexArrayiv(bound, UNDEFINED_PNAME, 0L);
            assertError(GL11.GL_INVALID_ENUM,
                    "glGetVertexArrayiv undefined pname with no buffer" + mode);

            assertEquals(bound, GLStateManager.ctx().boundVAO,
                    "a refused getter must not move the VAO binding" + mode);
            assertEquals(boundEbo, GLStateManager.ctx().vaos.boundEBO,
                    "a refused getter must not move the element buffer" + mode);
            assertEquals(generation, GLStateManager.ctx().batchStateGeneration,
                    "a refused getter must not bump the batch generation" + mode);
            assertError(GL11.GL_NO_ERROR, "the recorded error is read-and-clear" + mode);
        }
    }

    @Test
    void definedPnamesAndBoundaryIndexStayAccepted() {
        final int bound = GLStateManager.ctx().boundVAO;
        DirectGlExecutor.EXECUTOR.getError();
        final IntBuffer params = directInt();
        final LongBuffer params64 = directLong();

        params.put(0, SENTINEL);
        GLSMVertexInput.glGetVertexArrayiv(bound, GL_ELEMENT_ARRAY_BUFFER_BINDING,
                MemoryUtil.memAddress(params));
        assertError(GL11.GL_NO_ERROR, "glGetVertexArrayiv defined pname");
        assertEquals(GLStateManager.ctx().vaos.boundEBO, params.get(0),
                "the defined pname answers the named VAO's element buffer");

        // Boundary index 15 and defined-but-untracked pnames keep
        // their historical answers with no error.
        params.put(0, SENTINEL);
        GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15,
                GL_VERTEX_ATTRIB_ARRAY_ENABLED, MemoryUtil.memAddress(params));
        assertError(GL11.GL_NO_ERROR, "glGetVertexArrayIndexediv boundary index");
        assertEquals(GLStateManager.ctx().vaos.isAttribEnabled(15) ? 1 : 0, params.get(0),
                "the boundary index answers the tracked enable");
        for (int pname : new int[] {GL_VERTEX_ATTRIB_ARRAY_SIZE, GL_VERTEX_BINDING_BUFFER}) {
            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15, pname,
                    MemoryUtil.memAddress(params));
            assertError(GL11.GL_NO_ERROR,
                    "defined-but-untracked pname 0x" + Integer.toHexString(pname));
            assertEquals(0, params.get(0),
                    "a defined-but-untracked pname keeps its historical 0");
        }

        params64.put(0, SENTINEL);
        GLSMVertexInput.glGetVertexArrayIndexed64iv(bound, 15, GL_VERTEX_BINDING_OFFSET,
                MemoryUtil.memAddress(params64));
        assertError(GL11.GL_NO_ERROR, "glGetVertexArrayIndexed64iv defined pname");
        assertEquals(0L, params64.get(0),
                "the defined 64-bit pname keeps its historical 0");
    }

    @Test
    void bufferBindingBindingAndRelativeOffsetAnswerFromTrackedState() {
        final int bound = GLStateManager.ctx().boundVAO;
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        DirectGlExecutor.EXECUTOR.getError();
        final IntBuffer params = directInt();
        final int buffer = GLSMBuffers.glGenBuffers();
        final int savedGeneric = GLStateManager.ctx().boundVBO;
        final var attrib = GLStateManager.ctx().vaos.attrib(15);
        final int savedVboId = attrib == null ? 0 : attrib.vboId;
        final int savedSize = attrib == null ? 0 : attrib.size;
        final int savedType = attrib == null ? 0 : attrib.type;
        final int savedStride = attrib == null ? 0 : attrib.stride;
        final long savedOffset = attrib == null ? 0L : attrib.offset;
        try {
            // The pointer is set against the bound array buffer; the DSA
            // getter answers that buffer for the named VAO's attribute.
            GLSMBuffers.glBindBuffer(0x8892, buffer); // GL_ARRAY_BUFFER
            GLSMVertexInput.glVertexAttribPointer(15, 3, 0x1406, false, 12, 0L);
            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15,
                    GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING, MemoryUtil.memAddress(params));
            assertError(GL11.GL_NO_ERROR, "glGetVertexArrayIndexediv buffer binding");
            assertEquals(buffer, params.get(0),
                    "GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING answers the pointer's buffer");

            // The binding-model setters feed the same getter.
            GLSMVertexInput.glVertexAttribBinding(15, 3);
            GLSMVertexInput.glVertexAttribFormat(15, 3, 0x1406, false, 12);
            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15,
                    GL_VERTEX_ATTRIB_BINDING, MemoryUtil.memAddress(params));
            assertError(GL11.GL_NO_ERROR, "glGetVertexArrayIndexediv attrib binding");
            assertEquals(3, params.get(0), "GL_VERTEX_ATTRIB_BINDING answers the set binding");
            params.put(0, SENTINEL);
            GLSMVertexInput.glGetVertexArrayIndexediv(bound, 15,
                    GL_VERTEX_ATTRIB_RELATIVE_OFFSET, MemoryUtil.memAddress(params));
            assertError(GL11.GL_NO_ERROR, "glGetVertexArrayIndexediv relative offset");
            assertEquals(12, params.get(0),
                    "GL_VERTEX_ATTRIB_RELATIVE_OFFSET answers the format's offset");
        } finally {
            GLSMVertexInput.glVertexAttribBinding(15, 15);
            GLSMVertexInput.glVertexAttribFormat(15, 4, 0x1406, false, 0);
            if (attrib != null) {
                attrib.vboId = savedVboId;
                attrib.size = savedSize;
                attrib.type = savedType;
                attrib.stride = savedStride;
                attrib.offset = savedOffset;
            }
            GLSMBuffers.glBindBuffer(0x8892, savedGeneric);
            GLSMBuffers.glDeleteBuffers(buffer);
            DirectGlExecutor.EXECUTOR.getError();
        }
    }

    @Test
    void refusalInsideDisplayListCompileErrorsAtOnce() {
        final int bound = GLStateManager.ctx().boundVAO;
        DirectGlExecutor.EXECUTOR.getError();
        final IntBuffer params = directInt();
        params.put(0, SENTINEL);

        DisplayListManager.glNewList(LIST_ID, GL_COMPILE);
        GLSMVertexInput.glGetVertexArrayiv(bound, UNDEFINED_PNAME,
                MemoryUtil.memAddress(params));
        assertError(GL11.GL_INVALID_ENUM,
                "glGetVertexArrayiv undefined pname inside GL_COMPILE");
        assertEquals(SENTINEL, params.get(0),
                "a refused getter inside GL_COMPILE writes nothing");
        DisplayListManager.glEndList();
        DisplayListManager.glCallList(LIST_ID);
        assertError(GL11.GL_NO_ERROR, "replaying the list records nothing");
    }
}
