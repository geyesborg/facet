/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan.gl;

/**
 * Which GL call sites {@code GlTransform} redirects to {@link GlStream}. The table is keyed
 * by function name and descriptor, so every spelling of a call is covered whatever LWJGL
 * class the bytecode names (LWJGL2-era code references {@code GL12.glEnable}, which the
 * JVM resolves to {@code GL11}); extend it together with the matching {@code GlStream}
 * wrapper and {@code GlMirror.applyOp}.
 *
 * <p>Two owner families are covered: {@code org.lwjgl.opengl.GLxx}/extension classes for
 * every intercepted call, plus {@code org.lwjgl.util.glu.Project.gluPerspective} — the one
 * GLU call vanilla makes, whose internal {@code glMultMatrix} the transformer cannot see.
 */
public final class GlStreamTable {

    private static final String GL = "org/lwjgl/opengl/";

    private GlStreamTable() {
    }

    /** {@code EXT}/{@code ARB} suffix on entry-point names, when present. */
    private static String stripSuffix(String name) {
        return name.endsWith("EXT") || name.endsWith("ARB") ? name.substring(0, name.length() - 3) : name;
    }

    /** FBO calls routed to {@code GlStream} (core names — the suffix is stripped first). */
    private static final java.util.Set<String> FBO_WRAPPERS = java.util.Set.of(
            "glBindFramebuffer(II)V",
            "glGenFramebuffers()I", "glGenFramebuffers(Ljava/nio/IntBuffer;)V",
            "glDeleteFramebuffers(I)V", "glDeleteFramebuffers(Ljava/nio/IntBuffer;)V",
            "glCheckFramebufferStatus(I)I",
            "glFramebufferTexture1D(IIIII)V", "glFramebufferTexture2D(IIIII)V",
            "glFramebufferTexture3D(IIIIII)V",
            "glFramebufferRenderbuffer(IIII)V",
            "glBindRenderbuffer(II)V",
            "glGenRenderbuffers()I", "glGenRenderbuffers(Ljava/nio/IntBuffer;)V",
            "glDeleteRenderbuffers(I)V", "glDeleteRenderbuffers(Ljava/nio/IntBuffer;)V",
            "glRenderbufferStorage(IIII)V", "glRenderbufferStorageMultisample(IIIII)V",
            "glGenerateMipmap(I)V", "glBlitFramebuffer(IIIIIIIIII)V",
            "glIsFramebuffer(I)Z", "glIsRenderbuffer(I)Z");

    /** VBO calls routed to {@code GlStream}. */
    private static final java.util.Set<String> VBO_WRAPPERS = java.util.Set.of(
            "glGenBuffers()I", "glGenBuffers(Ljava/nio/IntBuffer;)V",
            "glBindBuffer(II)V",
            "glDeleteBuffers(I)V", "glDeleteBuffers(Ljava/nio/IntBuffer;)V",
            "glIsBuffer(I)Z",
            "glBufferData(IJI)V",
            "glBufferData(ILjava/nio/ByteBuffer;I)V", "glBufferData(ILjava/nio/FloatBuffer;I)V",
            "glBufferData(ILjava/nio/IntBuffer;I)V", "glBufferData(ILjava/nio/ShortBuffer;I)V",
            "glBufferData(ILjava/nio/DoubleBuffer;I)V",
            "glBufferSubData(IJLjava/nio/ByteBuffer;)V", "glBufferSubData(IJLjava/nio/FloatBuffer;)V",
            "glBufferSubData(IJLjava/nio/IntBuffer;)V", "glBufferSubData(IJLjava/nio/ShortBuffer;)V",
            "glBufferSubData(IJLjava/nio/DoubleBuffer;)V",
            "glMapBuffer(II)Ljava/nio/ByteBuffer;",
            "glMapBuffer(IILjava/nio/ByteBuffer;)Ljava/nio/ByteBuffer;", "glUnmapBuffer(I)Z");

    /** GL30 buffer calls that share the GL15 wrappers' mirror semantics. */
    private static final java.util.Set<String> VBO30_WRAPPERS = java.util.Set.of(
            "glMapBufferRange(IJJI)Ljava/nio/ByteBuffer;",
            "glFlushMappedBufferRange(IJJ)V");

    /** The {@link GlStream} wrapper replacing this call, or {@code null} to leave it alone. */
    public static String wrapper(String owner, String name, String desc) {
        if (owner.equals("org/lwjgl/util/glu/Project")) {
            return "gluPerspective".equals(name) && "(FFFF)V".equals(desc) ? name : null;
        }
        if (!owner.startsWith(GL)) {
            return null;
        }
        String shortOwner = owner.substring(GL.length());
        // ARB spellings carry their own entry points.
        if (shortOwner.equals("EXTBlendFuncSeparate")) {
            return "glBlendFuncSeparateEXT".equals(name) && "(IIII)V".equals(desc) ? name : null;
        }
        if (shortOwner.equals("ARBMultitexture")) {
            return switch (name + desc) {
                case "glActiveTextureARB(I)V", "glMultiTexCoord2fARB(IFF)V" -> name;
                default -> null;
            };
        }
        if (shortOwner.equals("ARBShaderObjects")) {
            return "glUseProgramObjectARB".equals(name) && "(I)V".equals(desc) ? name : null;
        }
        // Framebuffer objects: EXT/ARB spellings minus their suffix and the GL30
        // core names share the same GlStream wrappers (all forward to GL30).
        if (shortOwner.equals("EXTFramebufferObject") || shortOwner.equals("ARBFramebufferObject")
                || shortOwner.equals("GL30")) {
            String base = stripSuffix(name);
            if (FBO_WRAPPERS.contains(base + desc)) {
                return base;
            }
            // GL30 carries the streaming buffer calls alongside the FBO core.
            return VBO30_WRAPPERS.contains(base + desc) ? base : null;
        }
        // Vertex-buffer objects: GL15 core names and ARB-suffixed spellings.
        // LWJGL2 declares the ARB entry points on ARBBufferObject (the class
        // vanilla's OpenGlHelper names); ARBVertexBufferObject is its alias.
        if (shortOwner.equals("GL15") || shortOwner.equals("ARBVertexBufferObject")
                || shortOwner.equals("ARBBufferObject")) {
            String base = stripSuffix(name);
            return VBO_WRAPPERS.contains(base + desc) ? base : null;
        }
        if (!shortOwner.matches("GL\\d+")) {
            return null;
        }
        return switch (name + desc) {
            case "glEnable(I)V", "glDisable(I)V", "glBlendFunc(II)V", "glBlendFuncSeparate(IIII)V",
                    "glBlendEquation(I)V", "glBlendEquationSeparate(II)V", "glBlendColor(FFFF)V",
                    "glDepthFunc(I)V", "glDepthMask(Z)V", "glAlphaFunc(IF)V", "glCullFace(I)V",
                    "glLogicOp(I)V",
                    "glFrontFace(I)V", "glColorMask(ZZZZ)V", "glPolygonOffset(FF)V",
                    // matrices
                    "glMatrixMode(I)V", "glLoadIdentity()V", "glPushMatrix()V", "glPopMatrix()V",
                    "glLoadMatrix(Ljava/nio/FloatBuffer;)V", "glLoadMatrixf(Ljava/nio/FloatBuffer;)V",
                    "glMultMatrix(Ljava/nio/FloatBuffer;)V", "glMultMatrixf(Ljava/nio/FloatBuffer;)V",
                    "glTranslatef(FFF)V", "glTranslated(DDD)V",
                    "glRotatef(FFFF)V", "glRotated(DDDD)V",
                    "glScalef(FFF)V", "glScaled(DDD)V",
                    "glOrtho(DDDDDD)V", "glFrustum(DDDDDD)V",
                    // texture units + coordinates
                    "glActiveTexture(I)V", "glBindTexture(II)V", "glTexCoord2f(FF)V",
                    "glMultiTexCoord2f(IFF)V", "glNormal3f(FFF)V",
                    // scissor / viewport / depth range / shade / stencil
                    "glScissor(IIII)V", "glViewport(IIII)V", "glDepthRange(DD)V", "glDepthRangef(FF)V",
                    "glShadeModel(I)V",
                    "glStencilFunc(III)V", "glStencilOp(III)V", "glStencilMask(I)V",
                    "glStencilFuncSeparate(IIII)V", "glStencilOpSeparate(IIII)V",
                    "glStencilMaskSeparate(II)V",
                    // tex env + lights + material
                    "glTexEnvi(III)V", "glTexEnvf(IIF)V",
                    "glTexEnv(IILjava/nio/FloatBuffer;)V", "glTexEnvfv(IILjava/nio/FloatBuffer;)V",
                    "glLight(IILjava/nio/FloatBuffer;)V", "glLightfv(IILjava/nio/FloatBuffer;)V",
                    "glLightModel(ILjava/nio/FloatBuffer;)V", "glLightModelfv(ILjava/nio/FloatBuffer;)V",
                    "glMaterial(IILjava/nio/FloatBuffer;)V", "glMaterialfv(IILjava/nio/FloatBuffer;)V",
                    // programs, attrib stacks, display lists
                    "glUseProgram(I)V", "glPushAttrib(I)V", "glPopAttrib()V",
                    "glNewList(II)V", "glEndList()V", "glCallList(I)V",
                    "glCallLists(Ljava/nio/IntBuffer;)V", "glDeleteLists(II)V",
                    // queries the mirror answers; untracked pnames fall through inside
                    // the wrapper (LWJGL2 + LWJGL3 spellings both covered)
                    "glGetInteger(I)I", "glGetInteger(ILjava/nio/IntBuffer;)V",
                    "glGetIntegerv(ILjava/nio/IntBuffer;)V",
                    "glGetFloat(I)F", "glGetFloat(ILjava/nio/FloatBuffer;)V",
                    "glGetFloatv(ILjava/nio/FloatBuffer;)V",
                    "glGetDouble(I)D", "glGetDouble(ILjava/nio/DoubleBuffer;)V",
                    "glGetDoublev(ILjava/nio/DoubleBuffer;)V",
                    "glGetBoolean(I)Z", "glGetBoolean(ILjava/nio/ByteBuffer;)V",
                    "glGetBooleanv(ILjava/nio/ByteBuffer;)V",
                    "glIsEnabled(I)Z",
                    "glGetTexEnvi(II)I", "glGetTexEnvf(II)F",
                    "glGetTexEnvfv(IILjava/nio/FloatBuffer;)V",
                    "glGetTexEnv(IILjava/nio/FloatBuffer;)V",
                    "glGetTexEnviv(IILjava/nio/IntBuffer;)V",
                    "glGetTexEnv(IILjava/nio/IntBuffer;)V",
                    "glGetLightfv(IILjava/nio/FloatBuffer;)V",
                    "glGetLight(IILjava/nio/FloatBuffer;)V",
                    "glGetMaterialfv(IILjava/nio/FloatBuffer;)V",
                    "glGetMaterial(IILjava/nio/FloatBuffer;)V",
                    // draw submissions — gated so suppressed onscreen scopes skip
                    // real rasterization (compile/offscreen paths still run)
                    "glClear(I)V", "glDrawArrays(III)V",
                    "glDrawElements(ILjava/nio/ByteBuffer;)V",
                    "glDrawElements(ILjava/nio/IntBuffer;)V",
                    "glDrawElements(ILjava/nio/ShortBuffer;)V",
                    "glDrawElements(IIIJ)V", "glDrawElements(IIII)V",
                    "glDrawRangeElements(IIIIIJ)V",
                    "glDrawRangeElements(IIILjava/nio/ByteBuffer;)V",
                    "glDrawRangeElements(IIILjava/nio/IntBuffer;)V",
                    "glDrawRangeElements(IIILjava/nio/ShortBuffer;)V",
                    "glMultiDrawArrays(ILjava/nio/IntBuffer;Ljava/nio/IntBuffer;)V",
                    "glDrawPixels(IILjava/nio/ByteBuffer;)V",
                    "glDrawPixels(IILjava/nio/IntBuffer;)V",
                    "glDrawPixels(IILjava/nio/ShortBuffer;)V",
                    "glDrawPixels(IIIILjava/nio/ByteBuffer;)V",
                    "glDrawPixels(IIIILjava/nio/IntBuffer;)V",
                    "glDrawPixels(IIIILjava/nio/ShortBuffer;)V",
                    "glDrawPixels(IIIILjava/nio/FloatBuffer;)V",
                    "glBitmap(IIFFFFLjava/nio/ByteBuffer;)V",
                    "glRectf(FFFF)V", "glRectd(DDDD)V", "glRecti(IIII)V",
                    "glAccum(IF)V",
                    // immediate mode: begin/end pair-tracked, per-vertex state elided
                    "glBegin(I)V", "glEnd()V",
                    "glVertex2f(FF)V", "glVertex2d(DD)V", "glVertex2i(II)V",
                    "glVertex3f(FFF)V", "glVertex3d(DDD)V", "glVertex3i(III)V",
                    "glVertex4f(FFFF)V", "glVertex4d(DDDD)V", "glVertex4i(IIII)V",
                    "glColor3f(FFF)V", "glColor4f(FFFF)V",
                    "glColor3d(DDD)V", "glColor4d(DDDD)V",
                    "glColor3b(BBB)V", "glColor4b(BBBB)V",
                    "glColor3ub(BBB)V", "glColor4ub(BBBB)V",
                    "glColor3i(III)V", "glColor4i(IIII)V",
                    "glColor3s(SSS)V", "glColor4s(SSSS)V",
                    "glTexCoord1f(F)V", "glTexCoord3f(FFF)V", "glTexCoord4f(FFFF)V",
                    "glTexCoord1d(D)V", "glTexCoord2d(DD)V", "glTexCoord3d(DDD)V",
                    "glTexCoord4d(DDDD)V",
                    "glTexCoord1i(I)V", "glTexCoord2i(II)V", "glTexCoord3i(III)V",
                    "glTexCoord4i(IIII)V",
                    "glNormal3d(DDD)V", "glNormal3b(BBB)V", "glNormal3i(III)V",
                    "glMultiTexCoord1f(IF)V", "glMultiTexCoord3f(IFFF)V",
                    "glMultiTexCoord4f(IFFFF)V",
                    "glMultiTexCoord1d(ID)V", "glMultiTexCoord2d(IDD)V",
                    "glMultiTexCoord3d(IDDD)V", "glMultiTexCoord4d(IDDDD)V",
                    "glMultiTexCoord1i(II)V", "glMultiTexCoord2i(III)V",
                    "glMultiTexCoord3i(IIII)V", "glMultiTexCoord4i(IIIII)V",
                    "glSecondaryColor3f(FFF)V", "glSecondaryColor3d(DDD)V",
                    "glSecondaryColor3b(BBB)V", "glSecondaryColor3ub(BBB)V",
                    "glIndexf(F)V", "glIndexd(D)V", "glIndexi(I)V",
                    "glIndexub(B)V", "glIndexs(S)V", "glIndexMask(I)V",
                    "glEdgeFlag(Z)V", "glArrayElement(I)V",
                    "glEvalCoord1f(F)V", "glEvalCoord2f(FF)V",
                    "glEvalCoord1d(D)V", "glEvalCoord2d(DD)V",
                    "glEvalPoint1(I)V", "glEvalPoint2(II)V",
                    "glEvalMesh1(III)V", "glEvalMesh2(IIIII)V",
                    "glFogCoordf(F)V", "glFogCoordd(D)V",
                    "glFogCoordfv(Ljava/nio/FloatBuffer;)V",
                    "glFogCoorddv(Ljava/nio/DoubleBuffer;)V",
                    // client-array state + untracked draw-only state
                    "glEnableClientState(I)V", "glDisableClientState(I)V",
                    "glClientActiveTexture(I)V",
                    "glVertexPointer(IIIJ)V", "glVertexPointer(IIILjava/nio/ByteBuffer;)V",
                    "glVertexPointer(IIILjava/nio/FloatBuffer;)V",
                    "glVertexPointer(IIILjava/nio/DoubleBuffer;)V",
                    "glVertexPointer(IILjava/nio/FloatBuffer;)V",
                    "glVertexPointer(IILjava/nio/IntBuffer;)V",
                    "glVertexPointer(IILjava/nio/ByteBuffer;)V",
                    "glVertexPointer(IILjava/nio/ShortBuffer;)V",
                    "glVertexPointer(IILjava/nio/DoubleBuffer;)V",
                    "glTexCoordPointer(IIIJ)V",
                    "glTexCoordPointer(IIILjava/nio/ByteBuffer;)V",
                    "glTexCoordPointer(IIILjava/nio/FloatBuffer;)V",
                    "glTexCoordPointer(IIILjava/nio/DoubleBuffer;)V",
                    "glTexCoordPointer(IIILjava/nio/ShortBuffer;)V",
                    "glTexCoordPointer(IIILjava/nio/IntBuffer;)V",
                    "glTexCoordPointer(IILjava/nio/FloatBuffer;)V",
                    "glTexCoordPointer(IILjava/nio/IntBuffer;)V",
                    "glTexCoordPointer(IILjava/nio/ByteBuffer;)V",
                    "glTexCoordPointer(IILjava/nio/ShortBuffer;)V",
                    "glTexCoordPointer(IILjava/nio/DoubleBuffer;)V",
                    "glColorPointer(IIIJ)V",
                    "glColorPointer(IIILjava/nio/ByteBuffer;)V",
                    "glColorPointer(IIILjava/nio/FloatBuffer;)V",
                    "glColorPointer(IIILjava/nio/DoubleBuffer;)V",
                    "glColorPointer(IIILjava/nio/ShortBuffer;)V",
                    "glColorPointer(IIILjava/nio/IntBuffer;)V",
                    "glColorPointer(IILjava/nio/FloatBuffer;)V",
                    "glColorPointer(IILjava/nio/IntBuffer;)V",
                    "glColorPointer(IILjava/nio/ByteBuffer;)V",
                    "glColorPointer(IILjava/nio/ShortBuffer;)V",
                    "glColorPointer(IILjava/nio/DoubleBuffer;)V",
                    "glNormalPointer(IIJ)V",
                    "glNormalPointer(ILjava/nio/FloatBuffer;)V",
                    "glNormalPointer(ILjava/nio/IntBuffer;)V",
                    "glNormalPointer(IILjava/nio/FloatBuffer;)V",
                    "glNormalPointer(IILjava/nio/IntBuffer;)V",
                    "glNormalPointer(IILjava/nio/ByteBuffer;)V",
                    "glNormalPointer(IILjava/nio/ShortBuffer;)V",
                    "glNormalPointer(IILjava/nio/DoubleBuffer;)V",
                    "glIndexPointer(IIJ)V",
                    "glIndexPointer(IILjava/nio/ByteBuffer;)V",
                    "glIndexPointer(IILjava/nio/IntBuffer;)V",
                    "glIndexPointer(IILjava/nio/ShortBuffer;)V",
                    "glEdgeFlagPointer(ILjava/nio/ByteBuffer;)V",
                    "glEdgeFlagPointer(IJ)V",
                    "glFogCoordPointer(IIJ)V",
                    "glFogCoordPointer(IILjava/nio/FloatBuffer;)V",
                    "glFogCoordPointer(IILjava/nio/DoubleBuffer;)V",
                    "glSecondaryColorPointer(IIIJ)V",
                    "glSecondaryColorPointer(IIILjava/nio/FloatBuffer;)V",
                    "glSecondaryColorPointer(IIILjava/nio/ByteBuffer;)V",
                    "glSecondaryColorPointer(IIILjava/nio/ShortBuffer;)V",
                    "glSecondaryColorPointer(IIILjava/nio/IntBuffer;)V",
                    "glInterleavedArrays(IILjava/nio/ByteBuffer;)V",
                    "glInterleavedArrays(IILjava/nio/FloatBuffer;)V",
                    "glInterleavedArrays(IILjava/nio/IntBuffer;)V",
                    "glInterleavedArrays(IILjava/nio/ShortBuffer;)V",
                    "glInterleavedArrays(IILjava/nio/DoubleBuffer;)V",
                    "glColorMaterial(II)V", "glLineWidth(F)V", "glLineStipple(IS)V",
                    "glPointSize(F)V", "glPolygonMode(II)V",
                    "glPointParameterf(IF)V", "glPointParameteri(II)V",
                    "glPointParameterfv(ILjava/nio/FloatBuffer;)V",
                    "glPointParameteriv(ILjava/nio/IntBuffer;)V",
                    "glHint(II)V",
                    "glFogf(IF)V", "glFogi(II)V",
                    "glFog(ILjava/nio/FloatBuffer;)V", "glFog(ILjava/nio/IntBuffer;)V",
                    "glFogfv(ILjava/nio/FloatBuffer;)V", "glFogiv(ILjava/nio/IntBuffer;)V",
                    "glTexGeni(III)V", "glTexGenf(IIF)V", "glTexGend(IID)V",
                    "glTexGeniv(IILjava/nio/IntBuffer;)V",
                    "glTexGenfv(IILjava/nio/FloatBuffer;)V",
                    "glTexGendv(IILjava/nio/DoubleBuffer;)V",
                    "glTexGen(IILjava/nio/IntBuffer;)V",
                    "glTexGen(IILjava/nio/FloatBuffer;)V",
                    "glTexGen(IILjava/nio/DoubleBuffer;)V",
                    "glMateriali(III)V", "glMaterialf(IIF)V",
                    "glMaterialiv(IILjava/nio/IntBuffer;)V",
                    "glClipPlane(ILjava/nio/DoubleBuffer;)V",
                    "glRasterPos2f(FF)V", "glRasterPos3f(FFF)V", "glRasterPos4f(FFFF)V",
                    "glRasterPos2d(DD)V", "glRasterPos3d(DDD)V", "glRasterPos4d(DDDD)V",
                    "glRasterPos2i(II)V", "glRasterPos3i(III)V", "glRasterPos4i(IIII)V",
                    "glWindowPos2f(FF)V", "glWindowPos3f(FFF)V",
                    "glWindowPos2d(DD)V", "glWindowPos3d(DDD)V",
                    "glWindowPos2i(II)V", "glWindowPos3i(III)V",
                    "glClearColor(FFFF)V", "glClearDepth(D)V", "glClearStencil(I)V",
                    "glClearAccum(FFFF)V", "glClearIndex(F)V",
                    "glSampleCoverage(FZ)V" -> name;
            default -> null;
        };
    }
}
