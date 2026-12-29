package org.soutalab.facet.glcompat.capture;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

import org.lwjgl.opengl.GL11;
import org.lwjgl.system.MemoryUtil;
import org.soutalab.facet.vulkan.GlsmClientArrayState;
import org.soutalab.facet.vulkan.GlsmEnableState;

/**
 * The {@code glGetVertexAttrib*} query answers split out of
 * {@link DirectGlCaptureEntry} (issue #449).
 *
 * <p>Pure structural split, no behaviour change: every answer still comes
 * from the bound VAO's per-attribute record, and the owning entry keeps
 * thin delegating wrappers with the original public signatures.
 */
final class DirectGlCaptureVertexAttribQuery {

    /** One recorded attribute answer, from the bound VAO's per-attribute record. */
    static int vertexAttribAnswer(int index, int pname) {
        if (index < 0 || index >= GlsmClientArrayState.MAX_VERTEX_ATTRIBS) {
            return 0;
        }
        GlsmClientArrayState.VaoAttrib attrib = GlsmClientArrayState.current().boundAttribs()[index];
        switch (pname) {
            case 0x8622: // GL_VERTEX_ATTRIB_ARRAY_ENABLED
                return attrib.enabled || (index == 0 && (GlsmEnableState.current().enabled(0x8074)
                        || GlsmEnableState.current().enabled(0x8622))) ? 1 : 0;
            case 0x8623: // GL_VERTEX_ATTRIB_ARRAY_SIZE
                return attrib.size;
            case 0x8624: // GL_VERTEX_ATTRIB_ARRAY_STRIDE
                return attrib.stride;
            case 0x8625: // GL_VERTEX_ATTRIB_ARRAY_TYPE
                return attrib.type;
            case 0x889F: // GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING
                return attrib.buffer;
            case 0x886A: // GL_VERTEX_ATTRIB_ARRAY_NORMALIZED
                return attrib.normalized ? 1 : 0;
            case 0x88FD: // GL_VERTEX_ATTRIB_ARRAY_INTEGER
                return attrib.integer ? 1 : 0;
            case 0x88FE: // GL_VERTEX_ATTRIB_ARRAY_DIVISOR
                return attrib.divisor;
            case 0x82D4: // GL_VERTEX_ATTRIB_BINDING (initially the attribute's own index)
                return attrib.bindingIndex >= 0 ? attrib.bindingIndex : index;
            case 0x82D5: // GL_VERTEX_ATTRIB_RELATIVE_OFFSET
                return attrib.relativeOffset;
            default:
                return 0;
        }
    }

    /**
     * Whether {@code index}/{@code pname} name a vertex-attrib query this seat
     * can answer, recording the GL error when they do not. An index outside
     * the tracked attribute locations is {@code GL_INVALID_VALUE} and an
     * undefined pname is {@code GL_INVALID_ENUM} (index checked first when
     * both are wrong); unguarded, both answered 0 with {@code GL_NO_ERROR}
     * and overwrote the caller's buffer, so a refused query was
     * indistinguishable from a real zero answer. The defined-but-untracked
     * {@code GL_CURRENT_VERTEX_ATTRIB} and {@code GL_VERTEX_ATTRIB_ARRAY_LONG}
     * stay accepted without error and keep their historical 0 answer. A
     * getter is an immediate query, so the refusal records at once in every
     * record mode and writes nothing.
     */
    private static boolean refuseVertexAttribQuery(int index, int pname, boolean pointer) {
        if (index < 0 || index >= GlsmClientArrayState.MAX_VERTEX_ATTRIBS) {
            EXECUTOR.recordError(GL11.GL_INVALID_VALUE);
            return true;
        }
        boolean defined = pointer ? pname == 0x8645 // GL_VERTEX_ATTRIB_ARRAY_POINTER
                : switch (pname) {
                    case 0x8622, // GL_VERTEX_ATTRIB_ARRAY_ENABLED
                         0x8623, // GL_VERTEX_ATTRIB_ARRAY_SIZE
                         0x8624, // GL_VERTEX_ATTRIB_ARRAY_STRIDE
                         0x8625, // GL_VERTEX_ATTRIB_ARRAY_TYPE
                         0x8626, // GL_CURRENT_VERTEX_ATTRIB (defined, untracked)
                         0x889F, // GL_VERTEX_ATTRIB_ARRAY_BUFFER_BINDING
                         0x886A, // GL_VERTEX_ATTRIB_ARRAY_NORMALIZED
                         0x88FD, // GL_VERTEX_ATTRIB_ARRAY_INTEGER
                         0x88FE, // GL_VERTEX_ATTRIB_ARRAY_DIVISOR
                         0x82D4, // GL_VERTEX_ATTRIB_BINDING
                         0x82D5, // GL_VERTEX_ATTRIB_RELATIVE_OFFSET
                         0x874E -> true; // GL_VERTEX_ATTRIB_ARRAY_LONG (defined, untracked)
                    default -> false;
                };
        if (!defined) {
            EXECUTOR.recordError(GL11.GL_INVALID_ENUM);
            return true;
        }
        return false;
    }

    /** {@code glGetVertexAttribfv/dv} from the transformer's route. */
    static void getVertexAttribFloats(int index, int pname, long out, boolean asDouble) {
        if (refuseVertexAttribQuery(index, pname, false) || out == 0L) {
            return;
        }
        int value = vertexAttribAnswer(index, pname);
        if (asDouble) {
            MemoryUtil.memPutDouble(out, value);
        } else {
            MemoryUtil.memPutFloat(out, value);
        }
    }

    /** {@code glGetVertexAttribPointerv} from the transformer's route. */
    static void getVertexAttribPointer(int index, int pname, long out) {
        if (refuseVertexAttribQuery(index, pname, true) || out == 0L) {
            return;
        }
        MemoryUtil.memPutLong(out, GlsmClientArrayState.current().boundAttribs()[index].offset);
    }

    /** {@code glGetVertexAttribiv} from the transformer's route. */
    static void getVertexAttribiv(int index, int pname, long out) {
        if (refuseVertexAttribQuery(index, pname, false) || out == 0L) {
            return;
        }
        MemoryUtil.memPutInt(out, vertexAttribAnswer(index, pname));
    }

}
