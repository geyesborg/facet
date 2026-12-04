package com.rustvulkan;

import com.rustvulkan.gl.GlStream;

import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL12;
import org.lwjgl.opengl.GL30;

/**
 * Destination for {@link GlTransform}-rewritten {@code GL11} static calls. Each
 * method forwards to the real GL unchanged (the context is live until the
 * final flip) and mirrors immediate-mode calls into {@link GuiCapture}'s
 * existing {@code im*} accumulator, so raw-GL draws produce the same records
 * as hooked Tessellator paths.
 */
public final class GlProxy {

    private GlProxy() { }

    /** Names this proxy intercepts (all in {@code org/lwjgl/opengl/GL11}).
     * Unlisted calls pass through the transformer untouched. */
    static boolean handles(String owner, String name, String desc) {
        if (owner == null) {
            return false;
        }
        if (!owner.startsWith("org/lwjgl/opengl/GL")) {
            return false;
        }
        switch (name) {
            case "glBegin": return "(I)V".equals(desc);
            case "glEnd": return "()V".equals(desc);
            case "glVertex2f": return "(FF)V".equals(desc);
            case "glVertex2d": return "(DD)V".equals(desc);
            case "glVertex2i": return "(II)V".equals(desc);
            case "glVertex3f": return "(FFF)V".equals(desc);
            case "glVertex4f": return "(FFFF)V".equals(desc);
            case "glTexCoord2f": return "(FF)V".equals(desc);
            case "glTexCoord2d": return "(DD)V".equals(desc);
            case "glTexCoord2i": return "(II)V".equals(desc);
            case "glColor3f": return "(FFF)V".equals(desc);
            case "glColor4f": return "(FFFF)V".equals(desc);
            case "glColor4b": return "(BBBB)V".equals(desc);
            case "glColor4d": return "(DDDD)V".equals(desc);
            case "glNormal3f": return "(FFF)V".equals(desc);
            case "glRectf": return "(FFFF)V".equals(desc);
            case "glRectd": return "(DDDD)V".equals(desc);
            case "glRecti": return "(IIII)V".equals(desc);
            case "glNewList": return "(II)V".equals(desc);
            case "glEndList": return "()V".equals(desc);
            case "glCallList": return "(I)V".equals(desc);
            case "glDeleteLists": return "(II)V".equals(desc);
            case "glGenLists": return "(I)I".equals(desc);
            case "glIsList": return "(I)Z".equals(desc);
            case "glEnableClientState": case "glDisableClientState": return "(I)V".equals(desc);
            case "glVertexPointer": case "glTexCoordPointer": case "glColorPointer":
                return "(IILjava/nio/FloatBuffer;)V".equals(desc)
                        || "(IILjava/nio/IntBuffer;)V".equals(desc)
                        || "(IIIJ)V".equals(desc);
            case "glNormalPointer": return "(ILjava/nio/FloatBuffer;)V".equals(desc)
                    || "(ILjava/nio/IntBuffer;)V".equals(desc)
                    || "(IIJ)V".equals(desc);
            case "glDrawArrays": return "(III)V".equals(desc);
            case "glDrawElements": return "(ILjava/nio/IntBuffer;)V".equals(desc)
                    || "(ILjava/nio/ShortBuffer;)V".equals(desc)
                    || "(ILjava/nio/ByteBuffer;)V".equals(desc)
                    || "(IIIJ)V".equals(desc);
            case "glDrawRangeElements": return "(IIIIIJ)V".equals(desc)
                    || "(IIILjava/nio/IntBuffer;)V".equals(desc)
                    || "(IIILjava/nio/ShortBuffer;)V".equals(desc)
                    || "(IIILjava/nio/ByteBuffer;)V".equals(desc);
            case "glBindVertexArray": return "(I)V".equals(desc);
            case "glGenVertexArrays": return "()I".equals(desc)
                    || "(Ljava/nio/IntBuffer;)V".equals(desc);
            case "glDeleteVertexArrays": return "(I)V".equals(desc)
                    || "(Ljava/nio/IntBuffer;)V".equals(desc);
            case "glIsVertexArray": return "(I)Z".equals(desc);
            case "glVertex3d": return "(DDD)V".equals(desc);
            case "glVertex3i": return "(III)V".equals(desc);
            case "glColor3b": return "(BBB)V".equals(desc);
            case "glColor3d": return "(DDD)V".equals(desc);
            case "glTexCoord3f": return "(FFF)V".equals(desc);
            case "glTexCoord1f": return "(F)V".equals(desc);
            case "glNormal3d": return "(DDD)V".equals(desc);
            case "glNormal3b": return "(BBB)V".equals(desc);
            case "glCopyTexImage2D": case "glCopyTexSubImage2D":
                return "(IIIIIIII)V".equals(desc);
            case "glTranslatef": return "(FFF)V".equals(desc);
            case "glRotated": case "glRotatef": return "(FFFF)V".equals(desc)
                    || "(DDDD)V".equals(desc);
            case "glScalef": return "(FFF)V".equals(desc);
            case "glLoadIdentity": case "glPushMatrix": case "glPopMatrix":
                return "()V".equals(desc);
            case "glLineWidth": return "(F)V".equals(desc);
            case "glPointSize": return "(F)V".equals(desc);
            case "glTexImage3D":
                return "(IIIIIIIIILjava/nio/IntBuffer;)V".equals(desc)
                        || "(IIIIIIIIILjava/nio/ByteBuffer;)V".equals(desc);
            case "glTexSubImage3D":
                return "(IIIIIIIIIILjava/nio/IntBuffer;)V".equals(desc)
                        || "(IIIIIIIIIILjava/nio/ByteBuffer;)V".equals(desc);
            case "glCallLists": return "(Ljava/nio/IntBuffer;)V".equals(desc)
                    || "(Ljava/nio/ShortBuffer;)V".equals(desc)
                    || "(Ljava/nio/ByteBuffer;)V".equals(desc);
            case "glVertex4i": return "(IIII)V".equals(desc);
            case "glColor3i": return "(III)V".equals(desc);
            case "glColor4i": return "(IIII)V".equals(desc);
            case "glTexCoord4f": return "(FFFF)V".equals(desc);
            case "glNormal3i": return "(III)V".equals(desc);
            case "glRectb": return "(BBBB)V".equals(desc);
            case "glRects": return "(SSSS)V".equals(desc);
            case "glRasterPos2f": return "(FF)V".equals(desc);
            case "glRasterPos3f": return "(FFF)V".equals(desc);
            case "glRasterPos4f": return "(FFFF)V".equals(desc);
            case "glRasterPos2i": return "(II)V".equals(desc);
            case "glRasterPos3i": return "(III)V".equals(desc);
            case "glRasterPos2d": return "(DD)V".equals(desc);
            case "glRasterPos3d": return "(DDD)V".equals(desc);
            case "glPixelZoom": return "(FF)V".equals(desc);
            case "glWindowPos2i": return "(II)V".equals(desc);
            case "glWindowPos3i": return "(III)V".equals(desc);
            case "glDrawPixels": return "(IIIILjava/nio/ByteBuffer;)V".equals(desc)
                    || "(IIIILjava/nio/ShortBuffer;)V".equals(desc)
                    || "(IIIILjava/nio/IntBuffer;)V".equals(desc);
            case "glBitmap": return "(IIFFFFLjava/nio/ByteBuffer;)V".equals(desc);
            case "glVertex2s": return "(SS)V".equals(desc);
            case "glVertex3s": return "(SSS)V".equals(desc);
            case "glVertex4s": return "(SSSS)V".equals(desc);
            case "glVertex4d": return "(DDDD)V".equals(desc);
            case "glTexCoord1d": return "(D)V".equals(desc);
            case "glTexCoord1i": return "(I)V".equals(desc);
            case "glTexCoord2s": return "(SS)V".equals(desc);
            case "glTexCoord3d": return "(DDD)V".equals(desc);
            case "glTexCoord3i": return "(III)V".equals(desc);
            case "glTexCoord4d": return "(DDDD)V".equals(desc);
            case "glTexCoord4i": return "(IIII)V".equals(desc);
            case "glNormal3s": return "(SSS)V".equals(desc);
            case "glColor3s": case "glColor3us": return "(SSS)V".equals(desc);
            case "glColor4s": case "glColor4us": return "(SSSS)V".equals(desc);
            case "glClear": return "(I)V".equals(desc);
            case "glTexImage2D": case "glTexSubImage2D":
                return "(IIIIIIIILjava/nio/IntBuffer;)V".equals(desc)
                        || "(IIIIIIIILjava/nio/ByteBuffer;)V".equals(desc)
                        || "(IIIIIIIILjava/nio/ShortBuffer;)V".equals(desc)
                        || "(IIIIIIIILjava/nio/FloatBuffer;)V".equals(desc)
                        || "(IIIIIIIILjava/nio/DoubleBuffer;)V".equals(desc);
            case "glColor3ub": return "(BBB)V".equals(desc);
            case "glColor4ub": return "(BBBB)V".equals(desc);
            case "glTexParameteri": return "(III)V".equals(desc);
            case "glDeleteTextures": return "(I)V".equals(desc);
            case "glGenTextures": return "()I".equals(desc);
            default: return false;
        }
    }

    /** Depth of immediate blocks whose real calls are dropped: inside a
     * masked scope the framebuffer write is off anyway, so the begin,
     * per-vertex calls and end are skipped while the capture calls still
     * run. Attribute spellings (color/texcoord/normal) keep forwarding —
     * legal outside a block and they preserve the current-attribute state
     * unsuppressed draws rely on. */
    private static int imDropped;

    public static void glBegin(int mode) {
        if (GuiCapture.dropping()) {
            imDropped++;
        } else {
            GL11.glBegin(mode);
        }
        GuiCapture.imBegin(mode);
    }

    public static void glEnd() {
        if (imDropped > 0) {
            imDropped--;
        } else {
            GL11.glEnd();
        }
        GuiCapture.imEnd();
    }

    // --- Intra-list matrix ops: during glNewList compile the accumulated
    // transform bakes into stored vertices, so the call-time modelview
    // composes exactly like a GL replay.

    private static final float[] MATRIX = new float[16];
    private static final float[][] MSTACK = new float[16][16];
    private static int mdepth;

    private static void identity(float[] m) {
        java.util.Arrays.fill(m, 0.0f);
        m[0] = m[5] = m[10] = m[15] = 1.0f;
    }

    private static void compileMatrixReset() {
        identity(MATRIX);
        mdepth = 0;
    }

    private static void mul(float[] m, float[] r) {
        float[] o = new float[16];
        for (int c = 0; c < 4; c++) {
            for (int rr = 0; rr < 4; rr++) {
                o[c * 4 + rr] = m[rr] * r[c * 4] + m[4 + rr] * r[c * 4 + 1]
                        + m[8 + rr] * r[c * 4 + 2] + m[12 + rr] * r[c * 4 + 3];
            }
        }
        System.arraycopy(o, 0, m, 0, 16);
    }

    /** Vertex write for every proxied call: baked by the intra-list matrix
     * while compiling, verbatim otherwise. */
    private static void vx(float x, float y, float z) {
        if (GuiCapture.compiling()) {
            float w = MATRIX[3] * x + MATRIX[7] * y + MATRIX[11] * z + MATRIX[15];
            float nx = MATRIX[0] * x + MATRIX[4] * y + MATRIX[8] * z + MATRIX[12];
            float ny = MATRIX[1] * x + MATRIX[5] * y + MATRIX[9] * z + MATRIX[13];
            float nz = MATRIX[2] * x + MATRIX[6] * y + MATRIX[10] * z + MATRIX[14];
            if (w != 0.0f && w != 1.0f) {
                nx /= w;
                ny /= w;
                nz /= w;
            }
            x = nx;
            y = ny;
            z = nz;
        }
        GuiCapture.imVertex(x, y, z);
    }

    public static void glTranslatef(float x, float y, float z) {
        GlStream.glTranslatef(x, y, z);
        if (GuiCapture.compiling()) {
            MATRIX[12] += MATRIX[0] * x + MATRIX[4] * y + MATRIX[8] * z;
            MATRIX[13] += MATRIX[1] * x + MATRIX[5] * y + MATRIX[9] * z;
            MATRIX[14] += MATRIX[2] * x + MATRIX[6] * y + MATRIX[10] * z;
            MATRIX[15] += MATRIX[3] * x + MATRIX[7] * y + MATRIX[11] * z;
        }
    }

    public static void glScalef(float x, float y, float z) {
        GlStream.glScalef(x, y, z);
        if (GuiCapture.compiling()) {
            for (int i = 0; i < 4; i++) {
                MATRIX[i] *= x;
                MATRIX[4 + i] *= y;
                MATRIX[8 + i] *= z;
            }
        }
    }

    private static void rotate(double angle, double x, double y, double z) {
        double r = Math.toRadians(angle), c = Math.cos(r), s = Math.sin(r), t = 1.0 - c;
        float[] m = { (float) (t * x * x + c), (float) (t * x * y + s * z),
                (float) (t * x * z - s * y), 0, (float) (t * x * y - s * z),
                (float) (t * y * y + c), (float) (t * y * z + s * x), 0,
                (float) (t * x * z + s * y), (float) (t * y * z - s * x),
                (float) (t * z * z + c), 0, 0, 0, 0, 1 };
        mul(MATRIX, m);
    }

    public static void glRotatef(float a, float x, float y, float z) {
        GlStream.glRotatef(a, x, y, z);
        if (GuiCapture.compiling()) {
            rotate(a, x, y, z);
        }
    }

    public static void glRotated(double a, double x, double y, double z) {
        GlStream.glRotated(a, x, y, z);
        if (GuiCapture.compiling()) {
            rotate(a, x, y, z);
        }
    }

    public static void glLoadIdentity() {
        GlStream.glLoadIdentity();
        if (GuiCapture.compiling()) {
            identity(MATRIX);
        }
    }

    public static void glPushMatrix() {
        GlStream.glPushMatrix();
        if (GuiCapture.compiling() && mdepth < MSTACK.length - 1) {
            System.arraycopy(MATRIX, 0, MSTACK[++mdepth], 0, 16);
        }
    }

    public static void glPopMatrix() {
        GlStream.glPopMatrix();
        if (GuiCapture.compiling() && mdepth > 0) {
            System.arraycopy(MSTACK[mdepth--], 0, MATRIX, 0, 16);
        }
    }

    public static void glVertex2f(float x, float y) {
        if (imDropped == 0) {
            GL11.glVertex2f(x, y);
        }
        vx(x, y, 0.0f);
    }

    public static void glVertex3f(float x, float y, float z) {
        if (imDropped == 0) {
            GL11.glVertex3f(x, y, z);
        }
        vx(x, y, z);
    }

    public static void glTexCoord2f(float s, float t) {
        // GlStream's wrapper forwards and updates imTexCoord itself.
        GlStream.glTexCoord2f(s, t);
    }

    public static void glColor4f(float r, float g, float b, float a) {
        GL11.glColor4f(r, g, b, a);
        GuiCapture.imColor(r, g, b, a);
    }

    public static void glColor4b(byte r, byte g, byte b, byte a) {
        GL11.glColor4b(r, g, b, a);
        GuiCapture.imColor(r / 127.0f, g / 127.0f, b / 127.0f, a / 127.0f);
    }

    public static void glNormal3f(float x, float y, float z) {
        // GlStream's wrapper forwards and updates imNormal and the mirror itself.
        GlStream.glNormal3f(x, y, z);
    }

    public static void glVertex2d(double x, double y) {
        if (imDropped == 0) {
            GL11.glVertex2d(x, y);
        }
        vx((float) x, (float) y, 0.0f);
    }

    public static void glVertex2i(int x, int y) {
        if (imDropped == 0) {
            GL11.glVertex2i(x, y);
        }
        vx(x, y, 0.0f);
    }

    public static void glVertex4f(float x, float y, float z, float w) {
        if (imDropped == 0) {
            GL11.glVertex4f(x, y, z, w);
        }
        vx(x, y, z);
    }

    public static void glTexCoord2d(double s, double t) {
        if (!GlStream.deferred()) GL11.glTexCoord2d(s, t);
        GuiCapture.imTexCoord((float) s, (float) t);
        GlStream.emitTexCoord((float) s, (float) t, 0, 1);
    }

    public static void glTexCoord2i(int s, int t) {
        if (!GlStream.deferred()) GL11.glTexCoord2i(s, t);
        GuiCapture.imTexCoord(s, t);
        GlStream.emitTexCoord(s, t, 0, 1);
    }

    public static void glColor3f(float r, float g, float b) {
        GL11.glColor3f(r, g, b);
        GuiCapture.imColor(r, g, b, 1.0f);
    }

    public static void glColor4d(double r, double g, double b, double a) {
        GL11.glColor4d(r, g, b, a);
        GuiCapture.imColor((float) r, (float) g, (float) b, (float) a);
    }

    public static void glVertex3d(double x, double y, double z) {
        if (imDropped == 0) {
            GL11.glVertex3d(x, y, z);
        }
        vx((float) x, (float) y, (float) z);
    }

    public static void glVertex3i(int x, int y, int z) {
        if (imDropped == 0) {
            GL11.glVertex3i(x, y, z);
        }
        vx(x, y, z);
    }

    public static void glColor3b(byte r, byte g, byte b) {
        GL11.glColor3b(r, g, b);
        GuiCapture.imColor(r / 127.0f, g / 127.0f, b / 127.0f, 1.0f);
    }

    public static void glColor3d(double r, double g, double b) {
        GL11.glColor3d(r, g, b);
        GuiCapture.imColor((float) r, (float) g, (float) b, 1.0f);
    }

    public static void glColor3ub(byte r, byte g, byte b) {
        GL11.glColor3ub(r, g, b);
        GuiCapture.imColor((r & 0xff) / 255.0f, (g & 0xff) / 255.0f, (b & 0xff) / 255.0f, 1.0f);
    }

    public static void glColor4ub(byte r, byte g, byte b, byte a) {
        GL11.glColor4ub(r, g, b, a);
        GuiCapture.imColor((r & 0xff) / 255.0f, (g & 0xff) / 255.0f, (b & 0xff) / 255.0f,
                (a & 0xff) / 255.0f);
    }

    public static void glTexCoord3f(float s, float t, float r) {
        if (!GlStream.deferred()) GL11.glTexCoord3f(s, t, r);
        GuiCapture.imTexCoord(s, t);
        GlStream.emitTexCoord(s, t, r, 1);
    }

    public static void glTexCoord1f(float s) {
        if (!GlStream.deferred()) GL11.glTexCoord1f(s);
        GuiCapture.imTexCoord(s, 0.0f);
        GlStream.emitTexCoord(s, 0, 0, 1);
    }

    public static void glNormal3d(double x, double y, double z) {
        GL11.glNormal3d(x, y, z);
        GuiCapture.imNormal((float) x, (float) y, (float) z);
    }

    public static void glNormal3b(byte x, byte y, byte z) {
        GL11.glNormal3b(x, y, z);
        GuiCapture.imNormal(x / 127.0f, y / 127.0f, z / 127.0f);
    }

    // glRect* is a complete textured quad in one call — mirror it as an
    // immediate-mode quad so the capture path sees the same geometry.
    public static void glRectf(float x1, float y1, float x2, float y2) {
        if (!GuiCapture.dropping()) {
            GL11.glRectf(x1, y1, x2, y2);
        }
        GuiCapture.imBegin(GL11.GL_QUADS);
        vx(x1, y1, 0.0f);
        vx(x2, y1, 0.0f);
        vx(x2, y2, 0.0f);
        vx(x1, y2, 0.0f);
        GuiCapture.imEnd();
    }

    public static void glRectd(double x1, double y1, double x2, double y2) {
        if (!GuiCapture.dropping()) {
            GL11.glRectd(x1, y1, x2, y2);
        }
        GuiCapture.imBegin(GL11.GL_QUADS);
        vx((float) x1, (float) y1, 0.0f);
        vx((float) x2, (float) y1, 0.0f);
        vx((float) x2, (float) y2, 0.0f);
        vx((float) x1, (float) y2, 0.0f);
        GuiCapture.imEnd();
    }

    public static void glRecti(int x1, int y1, int x2, int y2) {
        if (!GuiCapture.dropping()) {
            GL11.glRecti(x1, y1, x2, y2);
        }
        GuiCapture.imBegin(GL11.GL_QUADS);
        vx(x1, y1, 0.0f);
        vx(x2, y1, 0.0f);
        vx(x2, y2, 0.0f);
        vx(x1, y2, 0.0f);
        GuiCapture.imEnd();
    }

    public static void glClear(int mask) {
        GL11.glClear(mask);
        GuiCapture.onClear(mask);
    }

    /** {@code glLineWidth}: captured so {@code imEnd} can expand thick lines
     * into quads — wgpu line primitives are always 1px. */
    public static void glLineWidth(float width) {
        GL11.glLineWidth(width);
        GuiCapture.lineWidth(width);
    }

    /** {@code glPointSize}: same clip-space expansion, centred squares. */
    public static void glPointSize(float size) {
        GL11.glPointSize(size);
        GuiCapture.pointSize(size);
    }

    public static void glVertex4i(int x, int y, int z, int w) {
        if (imDropped == 0) {
            GL11.glVertex4i(x, y, z, w);
        }
        vx(x, y, z);
    }

    private static final float INT_NORM = 1.0f / 2147483647.0f;

    public static void glColor3i(int r, int g, int b) {
        GL11.glColor3i(r, g, b);
        GuiCapture.imColor(r * INT_NORM, g * INT_NORM, b * INT_NORM, 1.0f);
    }

    public static void glColor4i(int r, int g, int b, int a) {
        GL11.glColor4i(r, g, b, a);
        GuiCapture.imColor(r * INT_NORM, g * INT_NORM, b * INT_NORM, a * INT_NORM);
    }

    public static void glTexCoord4f(float s, float t, float r, float q) {
        if (!GlStream.deferred()) GL11.glTexCoord4f(s, t, r, q);
        GuiCapture.imTexCoord(s, t);
        GlStream.emitTexCoord(s, t, r, q);
    }

    public static void glNormal3i(int x, int y, int z) {
        GL11.glNormal3i(x, y, z);
        GuiCapture.imNormal(x * INT_NORM, y * INT_NORM, z * INT_NORM);
    }

    private static final java.lang.invoke.MethodHandle RECTB = bind("glRectb",
            byte.class, byte.class, byte.class, byte.class);
    private static final java.lang.invoke.MethodHandle RECTS = bind("glRects",
            short.class, short.class, short.class, short.class);

    public static void glRectb(byte x1, byte y1, byte x2, byte y2) {
        if (!GuiCapture.dropping()) {
            forward(RECTB, x1, y1, x2, y2);
        }
        GuiCapture.imBegin(GL11.GL_QUADS);
        GuiCapture.imVertex(x1, y1, 0);
        GuiCapture.imVertex(x2, y1, 0);
        GuiCapture.imVertex(x2, y2, 0);
        GuiCapture.imVertex(x1, y2, 0);
        GuiCapture.imEnd();
    }

    public static void glRects(short x1, short y1, short x2, short y2) {
        if (!GuiCapture.dropping()) {
            forward(RECTS, x1, y1, x2, y2);
        }
        GuiCapture.imBegin(GL11.GL_QUADS);
        GuiCapture.imVertex(x1, y1, 0);
        GuiCapture.imVertex(x2, y1, 0);
        GuiCapture.imVertex(x2, y2, 0);
        GuiCapture.imVertex(x1, y2, 0);
        GuiCapture.imEnd();
    }

    // --- Raw texture uploads: invalidate so the next bind re-captures via the
    // normal glGet path (the splash thread owns the GL context, so readback works).

    public static int glGenTextures() {
        return GL11.glGenTextures();
    }

    public static void glDeleteTextures(int id) {
        GL11.glDeleteTextures(id);
        EntityTextures.deleted(id);
    }

    public static void glTexParameteri(int target, int pname, int value) {
        GL11.glTexParameteri(target, pname, value);
        EntityTextures.parameterChanged(target, pname, value);
    }

    public static void glTexImage2D(int target, int level, int internal, int width, int height,
            int border, int format, int type, java.nio.IntBuffer pixels) {
        GL11.glTexImage2D(target, level, internal, width, height, border, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    public static void glTexImage2D(int target, int level, int internal, int width, int height,
            int border, int format, int type, java.nio.ByteBuffer pixels) {
        GL11.glTexImage2D(target, level, internal, width, height, border, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height,
            int format, int type, java.nio.IntBuffer pixels) {
        GL11.glTexSubImage2D(target, level, x, y, width, height, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    public static void glTexSubImage2D(int target, int level, int x, int y, int width, int height,
            int format, int type, java.nio.ByteBuffer pixels) {
        GL11.glTexSubImage2D(target, level, x, y, width, height, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    // Less common buffer types forward through MethodHandles (compile
    // classpath may lack some overloads); invalidation is the same.

    private static final java.lang.invoke.MethodHandle TEXIMG_S = bind("glTexImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle TEXIMG_F = bind("glTexImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle TEXIMG_D = bind("glTexImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.DoubleBuffer.class);
    private static final java.lang.invoke.MethodHandle TEXSUB_S = bind("glTexSubImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle TEXSUB_F = bind("glTexSubImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle TEXSUB_D = bind("glTexSubImage2D",
            int.class, int.class, int.class, int.class, int.class, int.class, int.class, int.class,
            java.nio.DoubleBuffer.class);

    public static void glTexImage2D(int t, int l, int i, int w, int h, int b, int f, int y,
            java.nio.ShortBuffer p) { forward(TEXIMG_S, t, l, i, w, h, b, f, y, p); EntityTextures.changed(t, l); }

    public static void glTexImage2D(int t, int l, int i, int w, int h, int b, int f, int y,
            java.nio.FloatBuffer p) { forward(TEXIMG_F, t, l, i, w, h, b, f, y, p); EntityTextures.changed(t, l); }

    public static void glTexImage2D(int t, int l, int i, int w, int h, int b, int f, int y,
            java.nio.DoubleBuffer p) { forward(TEXIMG_D, t, l, i, w, h, b, f, y, p); EntityTextures.changed(t, l); }

    public static void glTexSubImage2D(int t, int l, int x, int y, int w, int h, int f, int y2,
            java.nio.ShortBuffer p) { forward(TEXSUB_S, t, l, x, y, w, h, f, y2, p); EntityTextures.changed(t, l); }

    public static void glTexSubImage2D(int t, int l, int x, int y, int w, int h, int f, int y2,
            java.nio.FloatBuffer p) { forward(TEXSUB_F, t, l, x, y, w, h, f, y2, p); EntityTextures.changed(t, l); }

    public static void glTexSubImage2D(int t, int l, int x, int y, int w, int h, int f, int y2,
            java.nio.DoubleBuffer p) { forward(TEXSUB_D, t, l, x, y, w, h, f, y2, p); EntityTextures.changed(t, l); }

    // --- Raw display lists: geometry is retained per list and replayed through
    // the normal emit path, so call-time state applies (GL replay semantics).

    public static void glNewList(int list, int mode) {
        GlStream.glNewList(list, mode);
        compileMatrixReset();
        GuiCapture.listNew(list, mode);
    }

    public static void glEndList() {
        GlStream.glEndList();
        GuiCapture.listEndList();
    }

    public static void glCallList(int list) {
        GlStream.glCallList(list);
        GuiCapture.listCall(list);
    }

    public static void glCallLists(java.nio.IntBuffer lists) {
        // Per list so each list's state ops replay before its draw record.
        for (int i = 0; i < lists.remaining(); i++) {
            int id = lists.get(lists.position() + i);
            GlStream.glCallList(id);
            GuiCapture.listCall(id);
        }
    }

    public static void glCallLists(java.nio.ShortBuffer lists) {
        if (!GuiCapture.dropping()) {
            GL11.glCallLists(lists);
        }
        for (int i = 0; i < lists.remaining(); i++) {
            GuiCapture.listCall(lists.get(lists.position() + i) & 0xffff);
        }
    }

    public static void glCallLists(java.nio.ByteBuffer lists) {
        if (!GuiCapture.dropping()) {
            GL11.glCallLists(lists);
        }
        for (int i = 0; i < lists.remaining(); i++) {
            GuiCapture.listCall(lists.get(lists.position() + i) & 0xff);
        }
    }

    public static void glDeleteLists(int base, int range) {
        GlStream.glDeleteLists(base, range);
        GuiCapture.listDelete(base, range);
    }

    public static int glGenLists(int range) {
        return GL11.glGenLists(range);
    }

    public static boolean glIsList(int list) {
        return GL11.glIsList(list);
    }

    // --- Client vertex arrays. The compile classpath's GL11 lacks the
    // FloatBuffer pointer overloads, so the forwards go through MethodHandles
    // bound against the runtime jar, which has them.

    private static java.lang.invoke.MethodHandle bind(String name, Class<?>... params) {
        return bind("org.lwjgl.opengl.GL11", name, params);
    }

    private static java.lang.invoke.MethodHandle bind(String cls, String name, Class<?>... params) {
        try {
            return java.lang.invoke.MethodHandles.publicLookup().findStatic(
                    Class.forName(cls), name, java.lang.invoke.MethodType.methodType(void.class, params));
        } catch (Throwable t) {
            return null;
        }
    }

    private static final java.lang.invoke.MethodHandle TEX3D =
            bind("org.lwjgl.opengl.GL12", "glTexImage3D", int.class, int.class, int.class, int.class,
                    int.class, int.class, int.class, int.class, int.class, java.nio.Buffer.class);
    private static final java.lang.invoke.MethodHandle TEXSUB3D =
            bind("org.lwjgl.opengl.GL12", "glTexSubImage3D", int.class, int.class, int.class, int.class,
                    int.class, int.class, int.class, int.class, int.class, int.class,
                    java.nio.Buffer.class);

    public static void glTexImage3D(int target, int level, int internal, int width, int height,
            int depth, int border, int format, int type, java.nio.Buffer pixels) {
        forward(TEX3D, target, level, internal, width, height, depth, border, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    public static void glTexSubImage3D(int target, int level, int x, int y, int z, int width,
            int height, int depth, int format, int type, java.nio.Buffer pixels) {
        forward(TEXSUB3D, target, level, x, y, z, width, height, depth, format, type, pixels);
        EntityTextures.changed(target, level);
    }

    private static final java.lang.invoke.MethodHandle VP = bind("glVertexPointer",
            int.class, int.class, java.nio.FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle TP = bind("glTexCoordPointer",
            int.class, int.class, java.nio.FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle CP = bind("glColorPointer",
            int.class, int.class, java.nio.FloatBuffer.class);
    private static final java.lang.invoke.MethodHandle NP = bind("glNormalPointer",
            int.class, java.nio.FloatBuffer.class);

    private static java.nio.FloatBuffer vertexPointer, texPointer, colorPointer, normalPointer;
    private static int vertexSize = 4, texSize = 2, colorSize = 4;
    private static int vertexStride = 4, texStride = 2, colorStride = 4, normalStride = 3;
    private static boolean vertexOn, texOn, colorOn, normalOn;

    private static final java.util.Set<String> FORWARD_MISSED =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    private static void forward(java.lang.invoke.MethodHandle handle, Object... args) {
        try {
            if (handle != null) {
                handle.invokeWithArguments(args);
            }
        } catch (Throwable t) {
            // A missing runtime overload just drops the real call — log once.
            String name = handle != null ? handle.toString() : "null";
            if (FORWARD_MISSED.add(name + ":" + t.getClass().getName())) {
                RustVulkanMod.LOGGER.warn("[rustvulkan] forward {} failed once: {}", name, t);
            }
        }
    }

    public static void glEnableClientState(int cap) {
        GL11.glEnableClientState(cap);
        setArray(cap, true);
    }

    public static void glDisableClientState(int cap) {
        GL11.glDisableClientState(cap);
        setArray(cap, false);
    }

    private static void setArray(int cap, boolean on) {
        switch (cap) {
            case GL11.GL_VERTEX_ARRAY: vertexOn = on; break;
            case GL11.GL_TEXTURE_COORD_ARRAY: texOn = on; break;
            case GL11.GL_COLOR_ARRAY: colorOn = on; break;
            case GL11.GL_NORMAL_ARRAY: normalOn = on; break;
            default: break;
        }
    }

    public static void glVertexPointer(int size, int stride, java.nio.FloatBuffer pointer) {
        forward(VP, size, stride, pointer);
        vertexSize = size;
        vertexStride = stride > 0 ? stride / 4 : size;
        vertexPointer = pointer;
    }

    public static void glTexCoordPointer(int size, int stride, java.nio.FloatBuffer pointer) {
        forward(TP, size, stride, pointer);
        texSize = size;
        texStride = stride > 0 ? stride / 4 : size;
        texPointer = pointer;
    }

    public static void glColorPointer(int size, int stride, java.nio.FloatBuffer pointer) {
        forward(CP, size, stride, pointer);
        colorSize = size;
        colorStride = stride > 0 ? stride / 4 : size;
        colorPointer = pointer;
    }

    public static void glNormalPointer(int stride, java.nio.FloatBuffer pointer) {
        forward(NP, stride, pointer);
        normalStride = stride > 0 ? stride / 4 : 3;
        normalPointer = pointer;
    }

    // IntBuffer pointer variants track element buffers alongside the float
    // ones; drawRange reads whichever is set (the latest pointer wins).

    private static java.nio.IntBuffer vertexPointerI, texPointerI, colorPointerI, normalPointerI;

    public static void glVertexPointer(int size, int stride, java.nio.IntBuffer pointer) {
        forward(VPI, size, stride, pointer);
        vertexSize = size;
        vertexStride = stride > 0 ? stride / 4 : size;
        vertexPointer = null;
        vertexPointerI = pointer;
    }

    public static void glTexCoordPointer(int size, int stride, java.nio.IntBuffer pointer) {
        forward(TPI, size, stride, pointer);
        texSize = size;
        texStride = stride > 0 ? stride / 4 : size;
        texPointer = null;
        texPointerI = pointer;
    }

    public static void glColorPointer(int size, int stride, java.nio.IntBuffer pointer) {
        forward(CPI, size, stride, pointer);
        colorSize = size;
        colorStride = stride > 0 ? stride / 4 : size;
        colorPointer = null;
        colorPointerI = pointer;
    }

    public static void glNormalPointer(int stride, java.nio.IntBuffer pointer) {
        forward(NPI, stride, pointer);
        normalStride = stride > 0 ? stride / 4 : 3;
        normalPointer = null;
        normalPointerI = pointer;
    }

    private static final java.lang.invoke.MethodHandle VPI = bind("glVertexPointer",
            int.class, int.class, java.nio.IntBuffer.class);
    private static final java.lang.invoke.MethodHandle TPI = bind("glTexCoordPointer",
            int.class, int.class, java.nio.IntBuffer.class);
    private static final java.lang.invoke.MethodHandle CPI = bind("glColorPointer",
            int.class, int.class, java.nio.IntBuffer.class);
    private static final java.lang.invoke.MethodHandle NPI = bind("glNormalPointer",
            int.class, java.nio.IntBuffer.class);

    // ---- VBO pointers: the GL11 long-offset forms bind the ARRAY_BUFFER that is
    // current at pointer-set time; contents come from GlObjects.buffers so VBO
    // draws expand through the same immediate lane as client arrays. Byte
    // strides ride alongside the element strides the client path uses.
    private static int vertexVbo = -1, texVbo = -1, colorVbo = -1, normalVbo = -1;
    private static long vertexOff, texOff, colorOff, normalOff;
    private static int vertexType = GL11.GL_FLOAT, texType = GL11.GL_FLOAT,
            colorType = GL11.GL_UNSIGNED_BYTE, normalType = GL11.GL_FLOAT;
    private static int vertexStrideB, texStrideB, colorStrideB, normalStrideB;

    public static void glVertexPointer(int size, int type, int stride, long offset) {
        forward(VPV, size, type, stride, offset);
        vertexSize = size;
        vertexType = type;
        vertexStrideB = stride;
        vertexStride = stride > 0 ? stride / 4 : size;
        vertexPointer = null;
        vertexPointerI = null;
        vertexVbo = com.rustvulkan.gl.GlState.boundArrayBuffer();
        vertexOff = offset;
    }

    public static void glTexCoordPointer(int size, int type, int stride, long offset) {
        forward(TPV, size, type, stride, offset);
        texSize = size;
        texType = type;
        texStrideB = stride;
        texStride = stride > 0 ? stride / 4 : size;
        texPointer = null;
        texPointerI = null;
        texVbo = com.rustvulkan.gl.GlState.boundArrayBuffer();
        texOff = offset;
    }

    public static void glColorPointer(int size, int type, int stride, long offset) {
        forward(CPV, size, type, stride, offset);
        colorSize = size;
        colorType = type;
        colorStrideB = stride;
        colorStride = stride > 0 ? stride / 4 : size;
        colorPointer = null;
        colorPointerI = null;
        colorVbo = com.rustvulkan.gl.GlState.boundArrayBuffer();
        colorOff = offset;
    }

    public static void glNormalPointer(int type, int stride, long offset) {
        forward(NPV, type, stride, offset);
        normalType = type;
        normalStrideB = stride;
        normalStride = stride > 0 ? stride / 4 : 3;
        normalPointer = null;
        normalPointerI = null;
        normalVbo = com.rustvulkan.gl.GlState.boundArrayBuffer();
        normalOff = offset;
    }

    private static final java.lang.invoke.MethodHandle VPV = bind("glVertexPointer",
            int.class, int.class, int.class, long.class);
    private static final java.lang.invoke.MethodHandle TPV = bind("glTexCoordPointer",
            int.class, int.class, int.class, long.class);
    private static final java.lang.invoke.MethodHandle CPV = bind("glColorPointer",
            int.class, int.class, int.class, long.class);
    private static final java.lang.invoke.MethodHandle NPV = bind("glNormalPointer",
            int.class, int.class, long.class);

    // ---- vertex array objects -------------------------------------------------
    // A VAO bind swaps every client-array pointer plus the element binding —
    // the tracked state snapshots per VAO id, so mods that set pointers once
    // per VAO at init and only bind+draw still resolve correctly.

    private static final it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<Vao> VAOS =
            new it.unimi.dsi.fastutil.ints.Int2ObjectOpenHashMap<>();
    private static int boundVao;

    public static void glBindVertexArray(int vao) {
        GL30.glBindVertexArray(vao);
        Vao out = new Vao();
        out.capture();
        VAOS.put(boundVao, out);
        boundVao = vao;
        Vao in = VAOS.get(vao);
        (in != null ? in : new Vao()).apply();
    }

    public static int glGenVertexArrays() {
        return GL30.glGenVertexArrays();
    }

    public static void glGenVertexArrays(java.nio.IntBuffer ids) {
        GL30.glGenVertexArrays(ids);
    }

    public static void glDeleteVertexArrays(int id) {
        GL30.glDeleteVertexArrays(id);
        VAOS.remove(id);
        if (boundVao == id) {
            // Deleting the bound VAO rebinds 0 — the live pointer state becomes
            // the default VAO's, so keep it rather than clearing.
            boundVao = 0;
            VAOS.put(0, boundSnapshot());
        }
    }

    public static void glDeleteVertexArrays(java.nio.IntBuffer ids) {
        GL30.glDeleteVertexArrays(ids);
        for (int i = ids.position(); i < ids.limit(); i++) {
            int id = ids.get(i);
            VAOS.remove(id);
            if (boundVao == id) {
                boundVao = 0;
                VAOS.put(0, boundSnapshot());
            }
        }
    }

    public static boolean glIsVertexArray(int id) {
        return GL30.glIsVertexArray(id);
    }

    private static Vao boundSnapshot() {
        Vao v = new Vao();
        v.capture();
        return v;
    }

    /** Mirror of the whole client-array pointer block for one VAO. */
    private static final class Vao {
        java.nio.FloatBuffer vP, tP, cP, nP;
        java.nio.IntBuffer vPI, tPI, cPI, nPI;
        int vSize = 4, tSize = 2, cSize = 4;
        int vStride = 4, tStride = 2, cStride = 4, nStride = 3;
        boolean vOn, tOn, cOn, nOn;
        int vVbo = -1, tVbo = -1, cVbo = -1, nVbo = -1;
        long vOff, tOff, cOff, nOff;
        int vType = GL11.GL_FLOAT, tType = GL11.GL_FLOAT,
                cType = GL11.GL_UNSIGNED_BYTE, nType = GL11.GL_FLOAT;
        int vStrideB, tStrideB, cStrideB, nStrideB;
        int elem;

        void capture() {
            vP = vertexPointer; tP = texPointer; cP = colorPointer; nP = normalPointer;
            vPI = vertexPointerI; tPI = texPointerI; cPI = colorPointerI; nPI = normalPointerI;
            vSize = vertexSize; tSize = texSize; cSize = colorSize;
            vStride = vertexStride; tStride = texStride; cStride = colorStride;
            nStride = normalStride;
            vOn = vertexOn; tOn = texOn; cOn = colorOn; nOn = normalOn;
            vVbo = vertexVbo; tVbo = texVbo; cVbo = colorVbo; nVbo = normalVbo;
            vOff = vertexOff; tOff = texOff; cOff = colorOff; nOff = normalOff;
            vType = vertexType; tType = texType; cType = colorType; nType = normalType;
            vStrideB = vertexStrideB; tStrideB = texStrideB; cStrideB = colorStrideB;
            nStrideB = normalStrideB;
            elem = com.rustvulkan.gl.GlState.boundElementBuffer();
        }

        void apply() {
            vertexPointer = vP; texPointer = tP; colorPointer = cP; normalPointer = nP;
            vertexPointerI = vPI; texPointerI = tPI; colorPointerI = cPI; normalPointerI = nPI;
            vertexSize = vSize; texSize = tSize; colorSize = cSize;
            vertexStride = vStride; texStride = tStride; colorStride = cStride;
            normalStride = nStride;
            vertexOn = vOn; texOn = tOn; colorOn = cOn; normalOn = nOn;
            vertexVbo = vVbo; texVbo = tVbo; colorVbo = cVbo; normalVbo = nVbo;
            vertexOff = vOff; texOff = tOff; colorOff = cOff; normalOff = nOff;
            vertexType = vType; texType = tType; colorType = cType; normalType = nType;
            vertexStrideB = vStrideB; texStrideB = tStrideB; colorStrideB = cStrideB;
            normalStrideB = nStrideB;
            com.rustvulkan.gl.GlState.restoreElementBuffer(elem);
        }
    }

    public static void glDrawArrays(int mode, int first, int count) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawArrays(mode, first, count);
        }
        drawRange(mode, first, count, null);
    }

    public static void glDrawElements(int mode, java.nio.IntBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawElements(mode, indices);
        }
        drawRange(mode, 0, indices.remaining(), indices);
    }

    public static void glDrawElements(int mode, java.nio.ShortBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawElements(mode, indices);
        }
        int n = indices.remaining();
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = indices.get(indices.position() + i) & 0xffff;
        }
        drawRange(mode, 0, n, idx);
    }

    public static void glDrawElements(int mode, java.nio.ByteBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawElements(mode, indices);
        }
        int n = indices.remaining();
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = indices.get(indices.position() + i) & 0xff;
        }
        drawRange(mode, 0, n, idx);
    }

    /** VBO element draw: indices live in the bound ELEMENT_ARRAY_BUFFER at a
     * byte offset — read them out of the mirrored contents. */
    public static void glDrawElements(int mode, int count, int type, long offset) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawElements(mode, count, type, offset);
        }
        drawRange(mode, 0, count, vboIndices(count, type, offset));
    }

    public static void glDrawRangeElements(int mode, int start, int end, int count, int type,
            long offset) {
        if (!GuiCapture.dropping()) {
            GL12.glDrawRangeElements(mode, start, end, count, type, offset);
        }
        drawRange(mode, 0, count, vboIndices(count, type, offset));
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            java.nio.IntBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
        drawRange(mode, 0, indices.remaining(), indices);
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            java.nio.ShortBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
        int n = indices.remaining();
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = indices.get(indices.position() + i) & 0xffff;
        }
        drawRange(mode, 0, n, idx);
    }

    public static void glDrawRangeElements(int mode, int start, int end,
            java.nio.ByteBuffer indices) {
        if (!GuiCapture.dropping()) {
            GL12.glDrawRangeElements(mode, start, end, indices);
        }
        int n = indices.remaining();
        int[] idx = new int[n];
        for (int i = 0; i < n; i++) {
            idx[i] = indices.get(indices.position() + i) & 0xff;
        }
        drawRange(mode, 0, n, idx);
    }

    private static int[] idxScratch;

    private static int[] vboIndices(int count, int type, long offset) {
        byte[] data = com.rustvulkan.gl.GlObjects.buffers
                .get(com.rustvulkan.gl.GlState.boundElementBuffer());
        if (data == null) {
            return null;
        }
        int t = typeSize(type);
        if (idxScratch == null || idxScratch.length < count) {
            idxScratch = new int[Math.max(count, 1024)];
        }
        for (int i = 0; i < count; i++) {
            int at = (int) offset + i * t;
            idxScratch[i] = at >= 0 && at + t <= data.length ? (int) scalar(data, at, type, false) : 0;
        }
        return idxScratch;
    }

    private static byte[] vboData(int vbo) {
        return vbo < 0 ? null : com.rustvulkan.gl.GlObjects.buffers.get(vbo);
    }

    private static void drawRange(int mode, int first, int count, Object indices) {
        if ((vertexPointer == null && vertexPointerI == null && vertexVbo < 0) || !vertexOn) {
            return;
        }
        // Resolve every attribute's backing once — the client buffer wins when
        // set; otherwise the byte[] mirrored from the bound VBO (or null).
        byte[] vData = vboData(vertexVbo), tData = vboData(texVbo),
                cData = vboData(colorVbo), nData = vboData(normalVbo);
        GuiCapture.imBegin(mode);
        for (int i = 0; i < count; i++) {
            int idx;
            if (indices instanceof java.nio.IntBuffer ib) {
                idx = ib.get(ib.position() + first + i);
            } else if (indices instanceof int[] ints) {
                idx = ints[first + i];
            } else {
                idx = first + i;
            }
            if (texOn && (texPointer != null || texPointerI != null || texVbo >= 0)) {
                GuiCapture.imTexCoord(
                        attr(texPointer, texPointerI, tData, texOff, texStride, texStrideB, texSize,
                                texType, false, idx, 0),
                        texSize > 1 ? attr(texPointer, texPointerI, tData, texOff, texStride,
                                texStrideB, texSize, texType, false, idx, 1) : 0.0f);
            }
            if (colorOn && (colorPointer != null || colorPointerI != null || colorVbo >= 0)) {
                boolean norm = colorType != GL11.GL_FLOAT && colorType != GL11.GL_DOUBLE;
                GuiCapture.imColor(
                        attr(colorPointer, colorPointerI, cData, colorOff, colorStride,
                                colorStrideB, colorSize, colorType, norm, idx, 0),
                        colorSize > 1 ? attr(colorPointer, colorPointerI, cData, colorOff,
                                colorStride, colorStrideB, colorSize, colorType, norm, idx, 1) : 0f,
                        colorSize > 2 ? attr(colorPointer, colorPointerI, cData, colorOff,
                                colorStride, colorStrideB, colorSize, colorType, norm, idx, 2) : 0f,
                        colorSize > 3 ? attr(colorPointer, colorPointerI, cData, colorOff,
                                colorStride, colorStrideB, colorSize, colorType, norm, idx, 3) : 1f);
            }
            if (normalOn && (normalPointer != null || normalPointerI != null || normalVbo >= 0)) {
                boolean norm = normalType != GL11.GL_FLOAT && normalType != GL11.GL_DOUBLE;
                GuiCapture.imNormal(
                        attr(normalPointer, normalPointerI, nData, normalOff, normalStride,
                                normalStrideB, 3, normalType, norm, idx, 0),
                        attr(normalPointer, normalPointerI, nData, normalOff, normalStride,
                                normalStrideB, 3, normalType, norm, idx, 1),
                        attr(normalPointer, normalPointerI, nData, normalOff, normalStride,
                                normalStrideB, 3, normalType, norm, idx, 2));
            }
            vx(attr(vertexPointer, vertexPointerI, vData, vertexOff, vertexStride, vertexStrideB,
                    vertexSize, vertexType, false, idx, 0),
                    vertexSize > 1 ? attr(vertexPointer, vertexPointerI, vData, vertexOff,
                            vertexStride, vertexStrideB, vertexSize, vertexType, false, idx, 1) : 0f,
                    vertexSize > 2 ? attr(vertexPointer, vertexPointerI, vData, vertexOff,
                            vertexStride, vertexStrideB, vertexSize, vertexType, false, idx, 2) : 0f);
        }
        GuiCapture.imEnd();
    }

    /** One attribute element: client Float/IntBuffer first, VBO bytes second. */
    private static float attr(java.nio.FloatBuffer f, java.nio.IntBuffer n, byte[] vbo, long off,
            int strideE, int strideB, int size, int type, boolean normalized, int idx, int comp) {
        if (f != null) {
            return f.get(idx * strideE + comp);
        }
        if (n != null) {
            return n.get(idx * strideE + comp);
        }
        if (vbo == null) {
            return 0f;
        }
        int t = typeSize(type);
        long at = off + (long) idx * (strideB > 0 ? strideB : (long) size * t) + (long) comp * t;
        return at >= 0 && at + t <= vbo.length ? scalar(vbo, (int) at, type, normalized) : 0f;
    }

    private static int typeSize(int type) {
        return switch (type) {
            case GL11.GL_DOUBLE -> 8;
            case GL11.GL_FLOAT, GL11.GL_INT, GL11.GL_UNSIGNED_INT -> 4;
            case GL11.GL_SHORT, GL11.GL_UNSIGNED_SHORT -> 2;
            default -> 1;
        };
    }

    /** Scalar read out of a mirrored VBO — little-endian like the GL expects. */
    private static float scalar(byte[] d, int i, int type, boolean normalized) {
        switch (type) {
            case GL11.GL_FLOAT:
                return Float.intBitsToFloat((d[i] & 255) | (d[i + 1] & 255) << 8
                        | (d[i + 2] & 255) << 16 | (d[i + 3] & 255) << 24);
            case GL11.GL_DOUBLE:
                return (float) java.nio.ByteBuffer.wrap(d, i, 8)
                        .order(java.nio.ByteOrder.LITTLE_ENDIAN).getDouble();
            case GL11.GL_INT: {
                int v = (d[i] & 255) | (d[i + 1] & 255) << 8 | (d[i + 2] & 255) << 16 | d[i + 3] << 24;
                return normalized ? Math.max(v / 2147483647f, -1f) : v;
            }
            case GL11.GL_UNSIGNED_INT: {
                long v = ((d[i] & 255) | (d[i + 1] & 255) << 8 | (d[i + 2] & 255) << 16
                        | (long) (d[i + 3] & 255) << 24) & 0xffffffffL;
                return normalized ? v / 4294967295f : v;
            }
            case GL11.GL_SHORT: {
                short v = (short) ((d[i] & 255) | (d[i + 1] & 255) << 8);
                return normalized ? Math.max(v / 32767f, -1f) : v;
            }
            case GL11.GL_UNSIGNED_SHORT: {
                int v = (d[i] & 255) | (d[i + 1] & 255) << 8;
                return normalized ? v / 65535f : v;
            }
            case GL11.GL_BYTE: {
                byte v = d[i];
                return normalized ? Math.max(v / 127f, -1f) : v;
            }
            case GL11.GL_UNSIGNED_BYTE: {
                int v = d[i] & 255;
                return normalized ? v / 255f : v;
            }
            default:
                return 0f;
        }
    }

    // --- Raster ops: glDrawPixels/glBitmap upload their payload to a scratch
    // texture and emit a textured quad at the (set-time projected) raster
    // position. glRasterPos*/glWindowPos*/glPixelZoom track the needed state.

    private static float zoomX = 1.0f, zoomY = 1.0f;
    private static int scratchTex = -1;

    private static int scratchTexture() {
        if (scratchTex < 0) {
            java.nio.IntBuffer id = java.nio.ByteBuffer.allocateDirect(4)
                    .order(java.nio.ByteOrder.nativeOrder()).asIntBuffer();
            GL11.glGenTextures(id);
            scratchTex = id.get(0);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, scratchTex);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MIN_FILTER, GL11.GL_NEAREST);
            GL11.glTexParameteri(GL11.GL_TEXTURE_2D, GL11.GL_TEXTURE_MAG_FILTER, GL11.GL_NEAREST);
            GL11.glBindTexture(GL11.GL_TEXTURE_2D, 0);
        }
        return scratchTex;
    }

    /** Upload the raster payload to the scratch texture and emit the quad.
     * The original binding is restored so real GL state is untouched. */
    private static void uploadRaster(int w, int h, int format, int type, java.nio.ByteBuffer px) {
        int prev = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, scratchTexture());
        GL11.glTexImage2D(GL11.GL_TEXTURE_2D, 0, GL11.GL_RGBA, w, h, 0, format, type, px);
        EntityTextures.changed(GL11.GL_TEXTURE_2D, 0);
        GuiCapture.rasterQuad(w, h, zoomX, zoomY);
        GL11.glBindTexture(GL11.GL_TEXTURE_2D, prev);
    }

    public static void glRasterPos2f(float x, float y) {
        GL11.glRasterPos2f(x, y);
        GuiCapture.rasterPos(x, y, 0.0f);
    }

    public static void glRasterPos3f(float x, float y, float z) {
        GL11.glRasterPos3f(x, y, z);
        GuiCapture.rasterPos(x, y, z);
    }

    public static void glRasterPos4f(float x, float y, float z, float w) {
        GL11.glRasterPos4f(x, y, z, w);
        GuiCapture.rasterPos(x, y, z, w != 0 ? w : 1);
    }

    public static void glRasterPos2i(int x, int y) {
        GL11.glRasterPos2i(x, y);
        GuiCapture.rasterPos(x, y, 0.0f);
    }

    public static void glRasterPos3i(int x, int y, int z) {
        GL11.glRasterPos3i(x, y, z);
        GuiCapture.rasterPos(x, y, z);
    }

    public static void glRasterPos2d(double x, double y) {
        GL11.glRasterPos2d(x, y);
        GuiCapture.rasterPos((float) x, (float) y, 0.0f);
    }

    public static void glRasterPos3d(double x, double y, double z) {
        GL11.glRasterPos3d(x, y, z);
        GuiCapture.rasterPos((float) x, (float) y, (float) z);
    }

    public static void glPixelZoom(float x, float y) {
        GL11.glPixelZoom(x, y);
        zoomX = x;
        zoomY = y;
    }

    private static final java.lang.invoke.MethodHandle WINPOS2I =
            bind("org.lwjgl.opengl.ARBWindowPos", "glWindowPos2iARB", int.class, int.class);
    private static final java.lang.invoke.MethodHandle WINPOS3I =
            bind("org.lwjgl.opengl.ARBWindowPos", "glWindowPos3iARB", int.class, int.class, int.class);

    public static void glWindowPos2i(int x, int y) {
        forward(WINPOS2I, x, y);
        GuiCapture.windowPos(x, y);
    }

    public static void glWindowPos3i(int x, int y, int z) {
        forward(WINPOS3I, x, y, z);
        GuiCapture.windowPos(x, y);
    }

    public static void glDrawPixels(int width, int height, int format, int type,
            java.nio.ByteBuffer pixels) {
        if (!GuiCapture.dropping()) {
            GL11.glDrawPixels(width, height, format, type, pixels);
        }
        uploadRaster(width, height, format, type, pixels);
    }

    /** {@code glBitmap}: 1-bit mask → RGBA expansion (white where set), then the
     * same upload + quad path. Under a masked scope the draw is dropped but a
     * zero-size bitmap still forwards so the raster advance survives — later
     * out-of-scope raster draws keep the same position. */
    public static void glBitmap(int width, int height, float xorig, float yorig,
            float xmove, float ymove, java.nio.ByteBuffer bitmap) {
        if (GuiCapture.dropping()) {
            GL11.glBitmap(0, 0, xorig, yorig, xmove, ymove, null);
        } else {
            GL11.glBitmap(width, height, xorig, yorig, xmove, ymove, bitmap);
        }
        int stride = (width + 7) / 8;
        java.nio.ByteBuffer px = java.nio.ByteBuffer.allocateDirect(width * height * 4);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int bit = bitmap.get(bitmap.position() + y * stride + x / 8) >> (7 - (x & 7)) & 1;
                int o = (y * width + x) * 4;
                px.put(o, (byte) 255);
                px.put(o + 1, (byte) 255);
                px.put(o + 2, (byte) 255);
                px.put(o + 3, (byte) (bit * 255));
            }
        }
        uploadRaster(width, height, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, px);
        GuiCapture.rasterAdvance(xmove, ymove);
    }

    // --- Rare scalar variants, all forwarded through MethodHandles so the
    // compile classpath's coverage doesn't matter.

    private static final java.lang.invoke.MethodHandle V2S = bind("glVertex2s",
            short.class, short.class);
    private static final java.lang.invoke.MethodHandle V3S = bind("glVertex3s",
            short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle V4S = bind("glVertex4s",
            short.class, short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle V4D = bind("glVertex4d",
            double.class, double.class, double.class, double.class);
    private static final java.lang.invoke.MethodHandle T1D = bind("glTexCoord1d", double.class);
    private static final java.lang.invoke.MethodHandle T1I = bind("glTexCoord1i", int.class);
    private static final java.lang.invoke.MethodHandle T2S = bind("glTexCoord2s",
            short.class, short.class);
    private static final java.lang.invoke.MethodHandle T3D = bind("glTexCoord3d",
            double.class, double.class, double.class);
    private static final java.lang.invoke.MethodHandle T3I = bind("glTexCoord3i",
            int.class, int.class, int.class);
    private static final java.lang.invoke.MethodHandle T4D = bind("glTexCoord4d",
            double.class, double.class, double.class, double.class);
    private static final java.lang.invoke.MethodHandle T4I = bind("glTexCoord4i",
            int.class, int.class, int.class, int.class);
    private static final java.lang.invoke.MethodHandle N3S = bind("glNormal3s",
            short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle C3S = bind("glColor3s",
            short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle C4S = bind("glColor4s",
            short.class, short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle C3US = bind("glColor3us",
            short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle C4US = bind("glColor4us",
            short.class, short.class, short.class, short.class);
    private static final java.lang.invoke.MethodHandle DPS = bind("glDrawPixels",
            int.class, int.class, int.class, int.class, java.nio.ShortBuffer.class);
    private static final java.lang.invoke.MethodHandle DPI = bind("glDrawPixels",
            int.class, int.class, int.class, int.class, java.nio.IntBuffer.class);

    public static void glVertex2s(short x, short y) { if (imDropped == 0) { forward(V2S, x, y); } vx(x, y, 0); }
    public static void glVertex3s(short x, short y, short z) { if (imDropped == 0) { forward(V3S, x, y, z); } vx(x, y, z); }
    public static void glVertex4s(short x, short y, short z, short w) {
        if (imDropped == 0) {
            forward(V4S, x, y, z, w);
        }
        vx(x, y, z);
    }
    public static void glVertex4d(double x, double y, double z, double w) {
        if (imDropped == 0) {
            forward(V4D, x, y, z, w);
        }
        vx((float) x, (float) y, (float) z);
    }
    public static void glTexCoord1d(double s) { if (!GlStream.deferred()) forward(T1D, s); GuiCapture.imTexCoord((float) s, 0); GlStream.emitTexCoord((float) s, 0, 0, 1); }
    public static void glTexCoord1i(int s) { if (!GlStream.deferred()) forward(T1I, s); GuiCapture.imTexCoord(s, 0); GlStream.emitTexCoord(s, 0, 0, 1); }
    public static void glTexCoord2s(short s, short t) { if (!GlStream.deferred()) forward(T2S, s, t); GuiCapture.imTexCoord(s, t); GlStream.emitTexCoord(s, t, 0, 1); }
    public static void glTexCoord3d(double s, double t, double r) {
        if (!GlStream.deferred()) forward(T3D, s, t, r);
        GuiCapture.imTexCoord((float) s, (float) t);
        GlStream.emitTexCoord((float) s, (float) t, (float) r, 1);
    }
    public static void glTexCoord3i(int s, int t, int r) { if (!GlStream.deferred()) forward(T3I, s, t, r); GuiCapture.imTexCoord(s, t); GlStream.emitTexCoord(s, t, r, 1); }
    public static void glTexCoord4d(double s, double t, double r, double q) {
        if (!GlStream.deferred()) forward(T4D, s, t, r, q);
        GuiCapture.imTexCoord((float) s, (float) t);
        GlStream.emitTexCoord((float) s, (float) t, (float) r, (float) q);
    }
    public static void glTexCoord4i(int s, int t, int r, int q) { if (!GlStream.deferred()) forward(T4I, s, t, r, q); GuiCapture.imTexCoord(s, t); GlStream.emitTexCoord(s, t, r, q); }
    public static void glNormal3s(short x, short y, short z) {
        forward(N3S, x, y, z);
        GuiCapture.imNormal(x / 32767.0f, y / 32767.0f, z / 32767.0f);
    }
    public static void glColor3s(short r, short g, short b) {
        forward(C3S, r, g, b);
        GuiCapture.imColor(r / 32767.0f, g / 32767.0f, b / 32767.0f, 1.0f);
    }
    public static void glColor4s(short r, short g, short b, short a) {
        forward(C4S, r, g, b, a);
        GuiCapture.imColor(r / 32767.0f, g / 32767.0f, b / 32767.0f, a / 32767.0f);
    }
    public static void glColor3us(short r, short g, short b) {
        forward(C3US, r, g, b);
        GuiCapture.imColor((r & 0xffff) / 65535.0f, (g & 0xffff) / 65535.0f,
                (b & 0xffff) / 65535.0f, 1.0f);
    }
    public static void glColor4us(short r, short g, short b, short a) {
        forward(C4US, r, g, b, a);
        GuiCapture.imColor((r & 0xffff) / 65535.0f, (g & 0xffff) / 65535.0f,
                (b & 0xffff) / 65535.0f, (a & 0xffff) / 65535.0f);
    }

    /** Non-ByteBuffer drawPixels payloads convert to bytes for the scratch
     * upload; the real call forwards through a handle. */
    public static void glDrawPixels(int width, int height, int format, int type,
            java.nio.ShortBuffer pixels) {
        if (!GuiCapture.dropping()) {
            forward(DPS, width, height, format, type, pixels);
        }
        java.nio.ByteBuffer px = java.nio.ByteBuffer.allocateDirect(pixels.remaining() * 2);
        px.asShortBuffer().put(pixels);
        uploadRaster(width, height, format, type, px);
    }

    public static void glDrawPixels(int width, int height, int format, int type,
            java.nio.IntBuffer pixels) {
        if (!GuiCapture.dropping()) {
            forward(DPI, width, height, format, type, pixels);
        }
        java.nio.ByteBuffer px = java.nio.ByteBuffer.allocateDirect(pixels.remaining() * 4);
        px.asIntBuffer().put(pixels);
        uploadRaster(width, height, format, type, px);
    }

    // --- Framebuffer-to-texture copies land in the texture, so the usual
    // invalidate-and-recapture path picks up the new contents.

    public static void glCopyTexImage2D(int target, int level, int internal, int x, int y,
            int width, int height, int border) {
        GL11.glCopyTexImage2D(target, level, internal, x, y, width, height, border);
        EntityTextures.changed(target, level);
    }

    public static void glCopyTexSubImage2D(int target, int level, int xoff, int yoff, int x, int y,
            int width, int height) {
        GL11.glCopyTexSubImage2D(target, level, xoff, yoff, x, y, width, height);
        EntityTextures.changed(target, level);
    }
}
