package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */

import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormatElement.Usage;
import org.soutalab.facet.glcompat.gtnh.bytebuf.MemoryUtilities;
import org.soutalab.facet.glcompat.ffp.ShaderManager;
import org.soutalab.facet.glcompat.ffp.VAOManager;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ShortBuffer;
import org.lwjgl.opengl.GL11;

import static org.soutalab.facet.glcompat.GLStateManager.clientStateToVertexFlag;
import static org.soutalab.facet.glcompat.GLStateManager.ctx;
import static org.soutalab.facet.glcompat.GLStateManager.rejectExitCapture;
import static org.soutalab.facet.glcompat.GLStateManager.ffpClientArrayPointer;
import static org.soutalab.facet.glcompat.GLStateManager.isLegalVertexAttrib;
import static org.soutalab.facet.glcompat.GLStateManager.texCoordConventional;
import static org.soutalab.facet.glcompat.GLStateManager.warnOnce;
import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

public final class GLSMVertexInput {
    private GLSMVertexInput() {}

    // ---- cleanroom helpers (q-1336): name-array plumbing, own expression ----

    private static void fillNames(IntBuffer names, java.util.function.IntSupplier next) {
        for (int i = names.position(); i < names.limit(); i++) names.put(i, next.getAsInt());
    }

    private static void fillNames(int[] names, java.util.function.IntSupplier next) {
        for (int i = 0; i < names.length; i++) names[i] = next.getAsInt();
    }

    private static void forEachName(IntBuffer names, java.util.function.IntConsumer action) {
        for (int i = names.position(); i < names.limit(); i++) action.accept(names.get(i));
    }

    private static void forEachName(int[] names, java.util.function.IntConsumer action) {
        for (int name : names) action.accept(name);
    }

    // ---- cleanroom helpers (q-1347): substantive-core plumbing, own expression ----

    /** Shared enable/disable body for a conventional client array. */
    private static void setClientState(int cap, boolean enabled, String verb) {
        rejectExitCapture();
        final int conv = VAOManager.pnameToConventional(cap, ctx().clientActiveTextureUnit);
        if (conv < 0) {
            warnOnce("client-state-" + cap, verb + "(0x{}) is not a client array GLSM tracks; ignoring",
                Integer.toHexString(cap));
            return;
        }
        ctx().vaos.applyConventionalEnabled(conv, enabled);
        final int flag = clientStateToVertexFlag(cap);
        if (flag != 0) {
            if (enabled) ShaderManager.getInstance().enableClientVertexFlag(flag);
            else ShaderManager.getInstance().disableClientVertexFlag(flag);
        }
    }

    /**
     * One interleaved-array block (texture / color / normal): present blocks
     * enable their client array and set its pointer, absent ones disable it.
     * {@code kind} selects the array: 0 texture, 1 color, 2 normal.
     */
    private static void emitInterleavedBlock(int kind, boolean present, int comps, int type,
                                             int stride, long pointer) {
        final int cap = switch (kind) {
            case 0 -> GL11.GL_TEXTURE_COORD_ARRAY;
            case 1 -> GL11.GL_COLOR_ARRAY;
            default -> GL11.GL_NORMAL_ARRAY;
        };
        if (!present) {
            glDisableClientState(cap);
            return;
        }
        glEnableClientState(cap);
        switch (kind) {
            case 0 -> glTexCoordPointer(comps, GL11.GL_FLOAT, stride, pointer);
            case 1 -> glColorPointer(comps, type, stride, pointer);
            default -> glNormalPointer(GL11.GL_FLOAT, stride, pointer);
        }
    }

    /** DSA int getter seat: the value is read inside the named-VAO seat, then written out. */
    private static void readVertexArrayInt(int vaobj, long params, java.util.function.IntSupplier seatValue) {
        if (params == 0L) return;
        final int[] value = {0};
        withVertexArray(vaobj, () -> value[0] = seatValue.getAsInt());
        org.lwjgl.system.MemoryUtil.memPutInt(params, value[0]);
    }

    public static void glSecondaryColorPointer(int size, boolean unsigned, int stride, ByteBuffer data) {
        final int type = unsigned ? GL11.GL_UNSIGNED_BYTE : GL11.GL_BYTE;
        ffpClientArrayPointer(VAOManager.CONV_SECONDARY_COLOR, size, type, true, stride, data);
    }

    public static ByteBuffer glGetPointer(int pname, long result_size) {
        rejectExitCapture();
        final int key = VAOManager.clientArrayField(pname, ctx().clientActiveTextureUnit);
        if ((key & ~0xFF) != VAOManager.FIELD_POINTER) return null;
        final VAOManager.Attrib a = ctx().vaos.conventional(key & 0xFF);
        if (a == null) return null;
        final long address = a.clientPointer != null ? MemoryUtilities.memAddress(a.clientPointer) : a.offset;
        return address == 0 ? null : MemoryUtilities.memByteBuffer(address, (int) result_size);
    }

    public static void glEnableClientState(int cap) {
        setClientState(cap, true, "glEnableClientState");
    }

    public static void glDisableClientState(int cap) {
        setClientState(cap, false, "glDisableClientState");
    }

    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, long offset) {
        rejectExitCapture();
        if (!isLegalVertexAttrib(index, size, type, stride, false)) return;
        if (ctx().vaos.setAttribute(index, size, type, normalized, stride, offset, ctx().boundVBO)) {
            EXECUTOR.vertexAttribPointer(index, size, type, normalized, stride, offset);
        }
    }

    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ByteBuffer pointer) {
        rejectExitCapture();
        if (!isLegalVertexAttrib(index, size, type, stride, false)) return;
        ctx().vaos.setAttribute(index, size, type, normalized, stride, pointer, 0);
    }

    public static void glEnableVertexAttribArray(int index) {
        rejectExitCapture();
        if (ctx().vaos.enableAttribute(index)) ctx().vaos.repointAttrib(index);
        EXECUTOR.enableVertexAttribArray(index);
    }

    public static void glDisableVertexAttribArray(int index) {
        rejectExitCapture();
        if (ctx().vaos.disableAttribute(index)) ctx().vaos.repointAttrib(index);
        if (!ctx().vaos.isAttribEnabled(index)) EXECUTOR.disableVertexAttribArray(index);
    }

    public static void glBindVertexArray(int array) {
        rejectExitCapture();
        if (DisplayListManager.isRecording()) {
            DisplayListManager.recordBindVAO(array);
            // Since the vao needs to be bound to do stuff like state setup & data upload, it'll still execute the bind call.
            // This is technically wrong, but I'm not sure if there's a better solution here.
        }
        final GLContextState glCtx = ctx();
        if (array == 0) {
            array = glCtx.defaultVAO;
        }
        EXECUTOR.bindVertexArray(array);
        if (glCtx.boundVAO != array) {
            glCtx.boundVAO = array;
            glCtx.vaos.onBindVertexArrayPre(array);
        }
    }

    public static void glDeleteVertexArrays(int array) {
        rejectExitCapture();
        final GLContextState glCtx = ctx();
        glCtx.vaos.onDeleteVertexArray(array);
        if (array == glCtx.boundVAO) {
            glCtx.boundVAO = glCtx.defaultVAO;
            glCtx.vaos.onBindVertexArrayPre(glCtx.defaultVAO);
            EXECUTOR.bindVertexArray(glCtx.defaultVAO);
        }
        EXECUTOR.deleteVertexArrays(array);
    }

    public static int glGenVertexArrays() {
        final int array = EXECUTOR.genVertexArrays();
        ctx().vaos.onDeleteVertexArray(array);
        return array;
    }

    public static void glColorPointer(int size, boolean unsigned, int stride, ByteBuffer pointer) {
            final int type = unsigned ? GL11.GL_UNSIGNED_BYTE : GL11.GL_BYTE;
            ffpClientArrayPointer(VAOManager.CONV_COLOR, size, type, Usage.COLOR.isNormalized(), stride, pointer);
        }

    public static void glVertexAttribIPointer(int index, int size, int type, int stride, long offset) {
        rejectExitCapture();
            if (!isLegalVertexAttrib(index, size, type, stride, true)) return;
            if (ctx().vaos.setIntegerAttribute(index, size, type, stride, offset, ctx().boundVBO)) {
                EXECUTOR.vertexAttribIPointer(index, size, type, stride, offset);
            }
        }

    public static void glVertexAttribIPointer(int index, int size, int type, int stride, ByteBuffer pointer) {
        rejectExitCapture();
            if (!isLegalVertexAttrib(index, size, type, stride, true)) return;
            ctx().vaos.setIntegerAttribute(index, size, type, stride, pointer, 0);
        }

    public static void glVertexAttribDivisor(int index, int divisor) {
        rejectExitCapture();
            if (ctx().vaos.setDivisor(index, divisor)) EXECUTOR.vertexAttribDivisor(index, divisor);
        }

    public static void glInterleavedArrays(int format, int stride, long pointer) {
            if (!ShaderManager.getInstance().isActive()) {
                return;
            }

            // Mesa _mesa_get_interleaved_layout decomposition
            final int f = 4; // sizeof(float)
            final int c = f * ((4 + (f - 1)) / f); // 4 ubytes padded to float alignment = 4

            boolean tflag = false, cflag = false, nflag = false;
            int tcomps = 0, ccomps = 0, vcomps = 0;
            int ctype = 0;
            final int toffset = 0;
            int coffset = 0;
            int noffset = 0;
            int voffset = 0;
            final int defstride;

            switch (format) {
                case GL11.GL_V2F:
                    vcomps = 2; defstride = 2 * f; break;
                case GL11.GL_V3F:
                    vcomps = 3; defstride = 3 * f; break;
                case GL11.GL_C4UB_V2F:
                    cflag = true; ccomps = 4; vcomps = 2;
                    ctype = GL11.GL_UNSIGNED_BYTE; voffset = c; defstride = c + 2 * f; break;
                case GL11.GL_C4UB_V3F:
                    cflag = true; ccomps = 4; vcomps = 3;
                    ctype = GL11.GL_UNSIGNED_BYTE; voffset = c; defstride = c + 3 * f; break;
                case GL11.GL_C3F_V3F:
                    cflag = true; ccomps = 3; vcomps = 3;
                    ctype = GL11.GL_FLOAT; voffset = 3 * f; defstride = 6 * f; break;
                case GL11.GL_N3F_V3F:
                    nflag = true; vcomps = 3;
                    voffset = 3 * f; defstride = 6 * f; break;
                case GL11.GL_C4F_N3F_V3F:
                    cflag = true; nflag = true; ccomps = 4; vcomps = 3;
                    ctype = GL11.GL_FLOAT; noffset = 4 * f; voffset = 7 * f; defstride = 10 * f; break;
                case GL11.GL_T2F_V3F:
                    tflag = true; tcomps = 2; vcomps = 3;
                    voffset = 2 * f; defstride = 5 * f; break;
                case GL11.GL_T4F_V4F:
                    tflag = true; tcomps = 4; vcomps = 4;
                    voffset = 4 * f; defstride = 8 * f; break;
                case GL11.GL_T2F_C4UB_V3F:
                    tflag = true; cflag = true; tcomps = 2; ccomps = 4; vcomps = 3;
                    ctype = GL11.GL_UNSIGNED_BYTE; coffset = 2 * f; voffset = c + 2 * f; defstride = c + 5 * f; break;
                case GL11.GL_T2F_C3F_V3F:
                    tflag = true; cflag = true; tcomps = 2; ccomps = 3; vcomps = 3;
                    ctype = GL11.GL_FLOAT; coffset = 2 * f; voffset = 5 * f; defstride = 8 * f; break;
                case GL11.GL_T2F_N3F_V3F:
                    tflag = true; nflag = true; tcomps = 2; vcomps = 3;
                    noffset = 2 * f; voffset = 5 * f; defstride = 8 * f; break;
                case GL11.GL_T2F_C4F_N3F_V3F:
                    tflag = true; cflag = true; nflag = true; tcomps = 2; ccomps = 4; vcomps = 3;
                    ctype = GL11.GL_FLOAT; coffset = 2 * f; noffset = 6 * f; voffset = 9 * f; defstride = 12 * f; break;
                case GL11.GL_T4F_C4F_N3F_V4F:
                    tflag = true; cflag = true; nflag = true; tcomps = 4; ccomps = 4; vcomps = 4;
                    ctype = GL11.GL_FLOAT; coffset = 4 * f; noffset = 8 * f; voffset = 11 * f; defstride = 15 * f; break;
                default:
                    return; // Invalid format
            }

            if (stride == 0) stride = defstride;

            emitInterleavedBlock(0, tflag, tcomps, GL11.GL_FLOAT, stride, pointer + toffset);
            emitInterleavedBlock(1, cflag, ccomps, ctype, stride, pointer + coffset);
            emitInterleavedBlock(2, nflag, 0, GL11.GL_FLOAT, stride, pointer + noffset);

            glEnableClientState(GL11.GL_VERTEX_ARRAY);
            glVertexPointer(vcomps, GL11.GL_FLOAT, stride, pointer + voffset);
        }

    public static boolean glIsVertexArray(int array) {
        rejectExitCapture();
            return EXECUTOR.isVertexArray(array);
        }

    // DSA vertex-array family (GL45 / ARB_direct_state_access, e204): the named-object
    // spellings of the bound-VAO seats above. The executor seats operate on the bound
    // VAO, so a named target is bound for the duration of the call and the previous
    // binding restored -- configuring an unbound VAO and binding it later is the
    // whole point of DSA, and a refusal there would lose the setup silently.
    private static void withVertexArray(int vaobj, Runnable seat) {
        rejectExitCapture();
        if (vaobj == 0) {
            warnOnce("dsa-vao-zero", "DSA vertex-array call on vaobj 0 is invalid in GL; ignoring");
            return;
        }
        final int previous = ctx().boundVAO;
        if (vaobj == previous) {
            seat.run();
            return;
        }
        if (DisplayListManager.isRecording()) {
            warnOnce("dsa-vao-recording",
                    "DSA vertex-array call on unbound vaobj {} while recording a display list; ignoring", vaobj);
            return;
        }
        glBindVertexArray(vaobj);
        try {
            seat.run();
        } finally {
            glBindVertexArray(previous);
        }
    }

    public static void glVertexArrayElementBuffer(int vaobj, int buffer) {
        withVertexArray(vaobj, () -> GLSMBuffers.glBindBuffer(0x8893, buffer)); // GL_ELEMENT_ARRAY_BUFFER
    }

    public static void glVertexArrayAttribFormat(int vaobj, int attribindex, int size, int type, boolean normalized,
            int relativeoffset) {
        withVertexArray(vaobj, () -> glVertexAttribFormat(attribindex, size, type, normalized, relativeoffset));
    }

    /** No double-attrib seat exists; refusing loudly beats filing it as an integer format. */
    public static void glVertexArrayAttribLFormat(int vaobj, int attribindex, int size, int type, int relativeoffset) {
        rejectExitCapture();
        warnOnce("dsa-vao-lformat",
                "glVertexArrayAttribLFormat(vaobj {}, attrib {}) has no double-attrib seat; refusing", vaobj, attribindex);
    }

    /** The divisor seat is per-attrib; a per-binding divisor has no faithful mapping yet. */
    public static void glVertexArrayBindingDivisor(int vaobj, int bindingindex, int divisor) {
        rejectExitCapture();
        warnOnce("dsa-vao-binding-divisor",
                "glVertexArrayBindingDivisor(vaobj {}, binding {}, divisor {}) has no per-binding divisor seat; refusing",
                vaobj, bindingindex, divisor);
    }

    /** GL_ELEMENT_ARRAY_BUFFER_BINDING reads the named VAO's EBO; other pnames answer 0. */
    public static void glGetVertexArrayiv(int vaobj, int pname, long params) {
        // GL_ELEMENT_ARRAY_BUFFER_BINDING
        readVertexArrayInt(vaobj, params, () -> pname == 0x8895 ? ctx().vaos.boundEBO : 0);
    }

    /** GL_VERTEX_ATTRIB_ARRAY_ENABLED reads the named VAO's attrib state; other pnames answer 0. */
    public static void glGetVertexArrayIndexediv(int vaobj, int index, int pname, long params) {
        // GL_VERTEX_ATTRIB_ARRAY_ENABLED
        readVertexArrayInt(vaobj, params, () -> pname == 0x8622 && ctx().vaos.isAttribEnabled(index) ? 1 : 0);
    }

    public static void glGetVertexArrayIndexed64iv(int vaobj, int index, int pname, long params) {
        rejectExitCapture();
        if (params != 0L) org.lwjgl.system.MemoryUtil.memPutLong(params, 0L);
    }

    // ---- generated-from-spec delegation surface (cleanroom q-1336) ----
    // One-line delegations re-emitted sorted by name from the GL API
    // surface spec; bodies are single calls into facet's own executor
    // or the substantive cores above.
    public static int getBoundEBO() { return ctx().vaos.boundEBO; }
    public static int getBoundVAO() { return ctx().boundVAO; }
    public static void glBindVertexArrayAPPLE(int array) { glBindVertexArray(array); }
    public static void glBindVertexBuffer(int bindingindex, int buffer, long offset, int stride) { rejectExitCapture(); EXECUTOR.bindVertexBuffer(bindingindex, buffer, offset, stride); }
    public static void glColorPointer(int size, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size, GL11.GL_DOUBLE, Usage.COLOR.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glColorPointer(int size, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size, GL11.GL_FLOAT, Usage.COLOR.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glColorPointer(int size, int type, int stride, ByteBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size, type, Usage.COLOR.isNormalized(), stride, pointer); }
    public static void glColorPointer(int size, int type, int stride, int pointer) { glColorPointer(size, type, stride, (long) pointer); }
    public static void glColorPointer(int size, int type, int stride, long pointer_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_COLOR, size, type, Usage.COLOR.isNormalized(), stride, pointer_buffer_offset); }
    public static void glDeleteVertexArrays(IntBuffer arrays) { forEachName(arrays, GLSMVertexInput::glDeleteVertexArrays); }
    public static void glDeleteVertexArrays(int[] arrays) { forEachName(arrays, GLSMVertexInput::glDeleteVertexArrays); }
    public static void glDisableVertexArrayAttrib(int vaobj, int index) { withVertexArray(vaobj, () -> glDisableVertexAttribArray(index)); }
    public static void glEdgeFlagPointer(int stride, ByteBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_EDGE_FLAG, 1, GL11.GL_UNSIGNED_BYTE, false, stride, pointer); }
    public static void glEdgeFlagPointer(int stride, long pointer_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_EDGE_FLAG, 1, GL11.GL_UNSIGNED_BYTE, false, stride, pointer_buffer_offset); }
    public static void glEnableVertexArrayAttrib(int vaobj, int index) { withVertexArray(vaobj, () -> glEnableVertexAttribArray(index)); }
    public static void glFogCoordPointer(int type, DoubleBuffer data) { ffpClientArrayPointer(VAOManager.CONV_FOG_COORD, 1, GL11.GL_DOUBLE, false, 0, MemoryUtilities.memByteBuffer(data)); }
    public static void glFogCoordPointer(int type, FloatBuffer data) { ffpClientArrayPointer(VAOManager.CONV_FOG_COORD, 1, GL11.GL_FLOAT, false, 0, MemoryUtilities.memByteBuffer(data)); }
    public static void glFogCoordPointer(int type, int stride, long data_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_FOG_COORD, 1, type, false, stride, data_buffer_offset); }
    public static void glGenVertexArrays(IntBuffer arrays) { fillNames(arrays, GLSMVertexInput::glGenVertexArrays); }
    public static void glGenVertexArrays(int[] arrays) { fillNames(arrays, GLSMVertexInput::glGenVertexArrays); }
    public static void glInterleavedArrays(int format, int stride, ByteBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtilities.memAddress0(pointer)); }
    public static void glInterleavedArrays(int format, int stride, DoubleBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtilities.memAddress0(MemoryUtilities.memByteBuffer(pointer))); }
    public static void glInterleavedArrays(int format, int stride, FloatBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtilities.memAddress0(MemoryUtilities.memByteBuffer(pointer))); }
    public static void glInterleavedArrays(int format, int stride, IntBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtilities.memAddress0(MemoryUtilities.memByteBuffer(pointer))); }
    public static void glInterleavedArrays(int format, int stride, ShortBuffer pointer) { glInterleavedArrays(format, stride, MemoryUtilities.memAddress0(MemoryUtilities.memByteBuffer(pointer))); }
    public static void glNormalPointer(int stride, ByteBuffer pointer) { glNormalPointer(GL11.GL_BYTE, stride, pointer); }
    public static void glNormalPointer(int stride, DoubleBuffer pointer) { glNormalPointer(GL11.GL_DOUBLE, stride, pointer); }
    public static void glNormalPointer(int stride, FloatBuffer pointer) { glNormalPointer(GL11.GL_FLOAT, stride, pointer); }
    public static void glNormalPointer(int stride, IntBuffer pointer) { glNormalPointer(GL11.GL_INT, stride, pointer); }
    public static void glNormalPointer(int type, int stride, ByteBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, type, Usage.NORMAL.isNormalized(), stride, pointer); }
    public static void glNormalPointer(int type, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, GL11.GL_DOUBLE, Usage.NORMAL.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glNormalPointer(int type, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, GL11.GL_FLOAT, Usage.NORMAL.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glNormalPointer(int type, int stride, IntBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, GL11.GL_INT, Usage.NORMAL.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glNormalPointer(int type, int stride, ShortBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, GL11.GL_SHORT, Usage.NORMAL.isNormalized(), stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glNormalPointer(int type, int stride, long pointer_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_NORMAL, 3, type, Usage.NORMAL.isNormalized(), stride, pointer_buffer_offset); }
    public static void glSecondaryColorPointer(int size, int stride, DoubleBuffer data) { ffpClientArrayPointer(VAOManager.CONV_SECONDARY_COLOR, size, GL11.GL_DOUBLE, true, stride, MemoryUtilities.memByteBuffer(data)); }
    public static void glSecondaryColorPointer(int size, int stride, FloatBuffer data) { ffpClientArrayPointer(VAOManager.CONV_SECONDARY_COLOR, size, GL11.GL_FLOAT, true, stride, MemoryUtilities.memByteBuffer(data)); }
    public static void glSecondaryColorPointer(int size, int type, int stride, long data_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_SECONDARY_COLOR, size, type, true, stride, data_buffer_offset); }
    public static void glTexCoordPointer(int size, int stride, DoubleBuffer pointer) { GLSMVertexInput.glTexCoordPointer(size, GL11.GL_DOUBLE, stride, pointer); }
    public static void glTexCoordPointer(int size, int stride, FloatBuffer pointer) { GLSMVertexInput.glTexCoordPointer(size, GL11.GL_FLOAT, stride, pointer); }
    public static void glTexCoordPointer(int size, int stride, IntBuffer pointer) { GLSMVertexInput.glTexCoordPointer(size, GL11.GL_INT, stride, pointer); }
    public static void glTexCoordPointer(int size, int stride, ShortBuffer pointer) { GLSMVertexInput.glTexCoordPointer(size, GL11.GL_SHORT, stride, pointer); }
    public static void glTexCoordPointer(int size, int type, int stride, ByteBuffer pointer) { ffpClientArrayPointer(texCoordConventional(), size, type, false, stride, pointer); }
    public static void glTexCoordPointer(int size, int type, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(texCoordConventional(), size, GL11.GL_DOUBLE, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glTexCoordPointer(int size, int type, int stride, FloatBuffer pointer) { ffpClientArrayPointer(texCoordConventional(), size, GL11.GL_FLOAT, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glTexCoordPointer(int size, int type, int stride, IntBuffer pointer) { ffpClientArrayPointer(texCoordConventional(), size, GL11.GL_INT, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glTexCoordPointer(int size, int type, int stride, ShortBuffer pointer) { ffpClientArrayPointer(texCoordConventional(), size, GL11.GL_SHORT, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glTexCoordPointer(int size, int type, int stride, int pointer) { GLSMVertexInput.glTexCoordPointer(size, type, stride, (long) pointer); }
    public static void glTexCoordPointer(int size, int type, int stride, long pointer_buffer_offset) { ffpClientArrayPointer(texCoordConventional(), size, type, false, stride, pointer_buffer_offset); }
    public static void glVertexArrayAttribBinding(int vaobj, int attribindex, int bindingindex) { withVertexArray(vaobj, () -> glVertexAttribBinding(attribindex, bindingindex)); }
    public static void glVertexArrayAttribIFormat(int vaobj, int attribindex, int size, int type, int relativeoffset) { withVertexArray(vaobj, () -> glVertexAttribIFormat(attribindex, size, type, relativeoffset)); }
    public static void glVertexArrayVertexBuffer(int vaobj, int bindingindex, int buffer, long offset, int stride) { withVertexArray(vaobj, () -> glBindVertexBuffer(bindingindex, buffer, offset, stride)); }
    public static void glVertexAttribBinding(int attribindex, int bindingindex) { rejectExitCapture(); EXECUTOR.vertexAttribBinding(attribindex, bindingindex); }
    public static void glVertexAttribDivisorARB(int index, int divisor) { glVertexAttribDivisor(index, divisor); }
    public static void glVertexAttribFormat(int attribindex, int size, int type, boolean normalized, int relativeoffset) { rejectExitCapture(); EXECUTOR.vertexAttribFormat(attribindex, size, type, normalized, relativeoffset); }
    public static void glVertexAttribIFormat(int attribindex, int size, int type, int relativeoffset) { rejectExitCapture(); EXECUTOR.vertexAttribIFormat(attribindex, size, type, relativeoffset); }
    public static void glVertexAttribIPointer(int index, int size, int type, int stride, IntBuffer pointer) { glVertexAttribIPointer(index, size, type, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexAttribIPointer(int index, int size, int type, int stride, ShortBuffer pointer) { glVertexAttribIPointer(index, size, type, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexAttribPointer(int index, int size, boolean normalized, int stride, FloatBuffer pointer) { GLSMVertexInput.glVertexAttribPointer(index, size, GL11.GL_FLOAT, normalized, stride, pointer); }
    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, DoubleBuffer pointer) { GLSMVertexInput.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, FloatBuffer pointer) { GLSMVertexInput.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, IntBuffer pointer) { GLSMVertexInput.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexAttribPointer(int index, int size, int type, boolean normalized, int stride, ShortBuffer pointer) { GLSMVertexInput.glVertexAttribPointer(index, size, type, normalized, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexPointer(int size, int stride, DoubleBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_POSITION, size, GL11.GL_DOUBLE, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexPointer(int size, int stride, FloatBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_POSITION, size, GL11.GL_FLOAT, false, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexPointer(int size, int stride, IntBuffer pointer) { GLSMVertexInput.glVertexPointer(size, GL11.GL_INT, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexPointer(int size, int stride, ShortBuffer pointer) { GLSMVertexInput.glVertexPointer(size, GL11.GL_SHORT, stride, MemoryUtilities.memByteBuffer(pointer)); }
    public static void glVertexPointer(int size, int type, int stride, ByteBuffer pointer) { ffpClientArrayPointer(VAOManager.CONV_POSITION, size, type, false, stride, pointer); }
    public static void glVertexPointer(int size, int type, int stride, int pointer) { GLSMVertexInput.glVertexPointer(size, type, stride, (long) pointer); }
    public static void glVertexPointer(int size, int type, int stride, long pointer_buffer_offset) { ffpClientArrayPointer(VAOManager.CONV_POSITION, size, type, false, stride, pointer_buffer_offset); }
}
