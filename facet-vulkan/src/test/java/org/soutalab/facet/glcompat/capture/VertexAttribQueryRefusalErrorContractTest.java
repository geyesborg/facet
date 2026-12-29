package org.soutalab.facet.glcompat.capture;

import org.junit.jupiter.api.Test;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.soutalab.facet.vulkan.GlsmClientArrayState;

import java.nio.ByteBuffer;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Contract: a capture {@code glGetVertexAttrib*} query naming no tracked
 * attribute location records {@code GL_INVALID_VALUE}, and one naming an
 * undefined pname records {@code GL_INVALID_ENUM}; either refusal writes
 * nothing to the caller's buffer. Valid queries, the boundary locations and
 * the defined-but-untracked pnames answer exactly as before with no error.
 * The refusal assertions fail on the original code, which answered 0 with
 * {@code GL_NO_ERROR} and overwrote the buffer.
 */
final class VertexAttribQueryRefusalErrorContractTest {

    private static final int GL_NO_ERROR = 0;
    private static final int GL_INVALID_ENUM = 0x0500;
    private static final int GL_INVALID_VALUE = 0x0501;
    private static final int GL_VERTEX_ATTRIB_ARRAY_SIZE = 0x8623;
    private static final int GL_CURRENT_VERTEX_ATTRIB = 0x8626;
    private static final int GL_VERTEX_ATTRIB_ARRAY_POINTER = 0x8645;
    private static final int GL_VERTEX_ATTRIB_ARRAY_LONG = 0x874E;
    private static final int GL_VERTEX_ATTRIB_BINDING = 0x82D4;
    private static final int GL_VERTEX_ATTRIB_RELATIVE_OFFSET = 0x82D5;
    private static final int UNDEFINED_PNAME = 0x9999;

    @Test
    void refusedQueriesRecordTheirErrorAndWriteNothing() {
        GlsmClientArrayState.VaoAttrib attrib = GlsmClientArrayState.current().boundAttribs()[2];
        int previousSize = attrib.size;
        long previousOffset = attrib.offset;
        ByteBuffer out = MemoryUtil.memAlloc(8);
        try {
            long addr = MemoryUtil.memAddress(out);
            attrib.size = 3;
            attrib.offset = 0x1234L;
            DirectGlExecutor.EXECUTOR.getError();

            // Valid and boundary queries answer as before, no error.
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(2, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr);
            assertEquals(3, MemoryUtil.memGetInt(addr));
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            DirectGlCaptureVertexAttribQuery.getVertexAttribPointer(
                    2, GL_VERTEX_ATTRIB_ARRAY_POINTER, addr);
            assertEquals(0x1234L, MemoryUtil.memGetLong(addr));
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            int last = GlsmClientArrayState.MAX_VERTEX_ATTRIBS - 1;
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(last, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            // GL_VERTEX_ATTRIB_BINDING / GL_VERTEX_ATTRIB_RELATIVE_OFFSET
            // answer the tracked binding-model state on every spelling;
            // both were refused as undefined before.
            int previousBinding = attrib.bindingIndex;
            int previousRelativeOffset = attrib.relativeOffset;
            GlsmClientArrayState.VaoAttrib fresh =
                    GlsmClientArrayState.current().boundAttribs()[3];
            int previousFreshBinding = fresh.bindingIndex;
            int previousFreshRelativeOffset = fresh.relativeOffset;
            try {
                attrib.bindingIndex = 5;
                attrib.relativeOffset = 24;
                DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                        2, GL_VERTEX_ATTRIB_BINDING, addr);
                assertEquals(5, MemoryUtil.memGetInt(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                        2, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, addr);
                assertEquals(24, MemoryUtil.memGetInt(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                DirectGlCaptureVertexAttribQuery.getVertexAttribFloats(
                        2, GL_VERTEX_ATTRIB_BINDING, addr, false);
                assertEquals(5.0f, MemoryUtil.memGetFloat(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                DirectGlCaptureVertexAttribQuery.getVertexAttribFloats(
                        2, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, addr, true);
                assertEquals(24.0, MemoryUtil.memGetDouble(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                // GL's initial binding is the attribute's own index and
                // its initial relative offset is 0.
                fresh.bindingIndex = -1;
                fresh.relativeOffset = 0;
                DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                        3, GL_VERTEX_ATTRIB_BINDING, addr);
                assertEquals(3, MemoryUtil.memGetInt(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
                DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                        3, GL_VERTEX_ATTRIB_RELATIVE_OFFSET, addr);
                assertEquals(0, MemoryUtil.memGetInt(addr));
                assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            } finally {
                attrib.bindingIndex = previousBinding;
                attrib.relativeOffset = previousRelativeOffset;
                fresh.bindingIndex = previousFreshBinding;
                fresh.relativeOffset = previousFreshRelativeOffset;
            }

            // Defined-but-untracked pnames stay accepted without error.
            MemoryUtil.memPutInt(addr, 77);
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(2, GL_CURRENT_VERTEX_ATTRIB, addr);
            assertEquals(0, MemoryUtil.memGetInt(addr));
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(2, GL_VERTEX_ATTRIB_ARRAY_LONG, addr);
            assertEquals(GL_NO_ERROR, DirectGlExecutor.EXECUTOR.getError());

            // Index outside the tracked locations: GL_INVALID_VALUE, buffer untouched,
            // on every spelling (iv, fv, dv, pointerv).
            int pastLast = GlsmClientArrayState.MAX_VERTEX_ATTRIBS;
            for (int badIndex : new int[] {-1, pastLast}) {
                MemoryUtil.memPutLong(addr, 0x5A5A5A5AL);
                DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                        badIndex, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

                DirectGlCaptureVertexAttribQuery.getVertexAttribFloats(
                        badIndex, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr, false);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

                DirectGlCaptureVertexAttribQuery.getVertexAttribFloats(
                        badIndex, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr, true);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

                DirectGlCaptureVertexAttribQuery.getVertexAttribPointer(
                        badIndex, GL_VERTEX_ATTRIB_ARRAY_POINTER, addr);
                assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
                assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));
            }

            // Undefined pname: GL_INVALID_ENUM, buffer untouched, every spelling.
            // A defined non-pointer pname is undefined for Pointerv, and the
            // pointer pname is undefined for the value spellings.
            MemoryUtil.memPutLong(addr, 0x5A5A5A5AL);
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(2, UNDEFINED_PNAME, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

            DirectGlCaptureVertexAttribQuery.getVertexAttribFloats(2, UNDEFINED_PNAME, addr, false);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(
                    2, GL_VERTEX_ATTRIB_ARRAY_POINTER, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

            DirectGlCaptureVertexAttribQuery.getVertexAttribPointer(
                    2, GL_VERTEX_ATTRIB_ARRAY_SIZE, addr);
            assertEquals(GL_INVALID_ENUM, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

            // Both wrong: the index refusal wins (checked first).
            DirectGlCaptureVertexAttribQuery.getVertexAttribiv(-1, UNDEFINED_PNAME, addr);
            assertEquals(GL_INVALID_VALUE, DirectGlExecutor.EXECUTOR.getError());
            assertEquals(0x5A5A5A5AL, MemoryUtil.memGetLong(addr));

            // The recorded attribute state never moved.
            assertEquals(3, attrib.size);
            assertEquals(0x1234L, attrib.offset);
        } finally {
            attrib.size = previousSize;
            attrib.offset = previousOffset;
            DirectGlExecutor.EXECUTOR.getError();
            MemoryUtil.memFree(out);
        }
    }
}
