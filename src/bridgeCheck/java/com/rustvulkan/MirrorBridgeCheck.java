package com.rustvulkan;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.nio.ByteBuffer;
import java.nio.DoubleBuffer;

import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

import com.rustvulkan.gl.GlMirror;
import com.rustvulkan.gl.GlStream;

/** Pure-Java round-trip checks for {@link GlMirror}'s attrib snapshot stack and
 * mirror-answered queries — none of these paths touch a real GL context. */
final class MirrorBridgeCheck {

    static void run() {
        // ----- selective group restore ------------------------------------------------
        GlMirror.depthFunc(GL11.GL_LEQUAL);
        GlMirror.blendFunc(GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA,
                GL11.GL_SRC_ALPHA, GL11.GL_ONE_MINUS_SRC_ALPHA);
        GlMirror.matrixMode(GL11.GL_PROJECTION);
        GlMirror.pushAttrib(GL11.GL_DEPTH_BUFFER_BIT | GL11.GL_TRANSFORM_BIT);
        GlMirror.depthFunc(GL11.GL_NEVER);
        GlMirror.matrixMode(GL11.GL_TEXTURE);
        GlMirror.blendFunc(GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE, GL11.GL_ONE);
        GlMirror.popAttrib();
        check(GlMirror.STATE[1] == GL11.GL_LEQUAL, "depth func restored by DEPTH_BUFFER_BIT");
        check(GlMirror.matrixMode == GL11.GL_PROJECTION, "matrix mode restored by TRANSFORM_BIT");
        check(GlMirror.STATE[2] == GL11.GL_ONE,
                "unmasked group is not restored — blend src stays mutated");

        // ----- all-groups round trip ---------------------------------------------------
        GlMirror.enable(GL11.GL_BLEND);
        GlMirror.enable(GL11.GL_SCISSOR_TEST);
        GlMirror.enable(GL11.GL_STENCIL_TEST);
        GlMirror.scissor(1, 2, 3, 4);
        GlMirror.viewport(5, 6, 7, 8);
        GlMirror.depthRange(0.25, 0.75);
        GlMirror.stencilFunc(GL11.GL_GEQUAL, 3, 0xFF);
        GlMirror.shadeModel(GL11.GL_FLAT);
        GlMirror.activeTexture(GL13.GL_TEXTURE1);
        GlMirror.bindTexture(GL11.GL_TEXTURE_2D, 77);
        GlMirror.texEnvi(GL11.GL_TEXTURE_ENV_MODE, GL11.GL_DECAL);
        GlMirror.texEnvColor(0.1f, 0.2f, 0.3f, 0.4f);
        GlMirror.texCoord(1, 0.5f, 0.6f, 0.7f, 0.8f);
        GlMirror.colorMask(false, true, false, true);
        GlMirror.alphaFunc(GL11.GL_GREATER, 0.5f);
        GlMirror.cullFace(GL11.GL_FRONT);
        GlMirror.frontFace(GL11.GL_CW);
        GlMirror.pushAttrib(GL11.GL_ALL_ATTRIB_BITS);

        GlMirror.disable(GL11.GL_BLEND);
        GlMirror.disable(GL11.GL_SCISSOR_TEST);
        GlMirror.disable(GL11.GL_STENCIL_TEST);
        GlMirror.scissor(9, 9, 9, 9);
        GlMirror.viewport(0, 0, 1, 1);
        GlMirror.depthRange(0, 1);
        GlMirror.stencilFunc(GL11.GL_ALWAYS, 0, 0);
        GlMirror.shadeModel(GL11.GL_SMOOTH);
        GlMirror.activeTexture(GL13.GL_TEXTURE0);
        GlMirror.bindTexture(GL11.GL_TEXTURE_2D, 0);
        GlMirror.texEnvi(GL11.GL_TEXTURE_ENV_MODE, GL11.GL_MODULATE);
        GlMirror.texEnvColor(0, 0, 0, 0);
        GlMirror.texCoord(0, 0, 0, 0, 0);
        GlMirror.colorMask(true, true, true, true);
        GlMirror.alphaFunc(GL11.GL_ALWAYS, 0f);
        GlMirror.cullFace(GL11.GL_BACK);
        GlMirror.frontFace(GL11.GL_CCW);
        GlMirror.popAttrib();

        check((GlMirror.STATE[0] & 8) != 0, "blend enable restored");
        check(GlMirror.scissorTest, "scissor test restored");
        check(GlMirror.stencilTest, "stencil test restored");
        check(GlMirror.scissorBox[0] == 1 && GlMirror.scissorBox[3] == 4, "scissor box restored");
        check(GlMirror.viewport[0] == 5 && GlMirror.viewport[3] == 8, "viewport restored");
        check(GlMirror.depthRange[0] == 0.25f && GlMirror.depthRange[1] == 0.75f,
                "depth range restored (both groups carry it)");
        check(GlMirror.stencil[0] == GL11.GL_GEQUAL && GlMirror.stencil[1] == 3,
                "stencil func restored");
        check(GlMirror.shadeModel == GL11.GL_FLAT, "shade model restored");
        check(GlMirror.activeUnit == 1, "active texture unit restored by TEXTURE_BIT");
        check(GlMirror.boundTexture[1] == 77, "texture binding restored");
        check(GlMirror.texEnvMode[1] == GL11.GL_DECAL, "texenv mode restored");
        check(Math.abs(GlMirror.texEnvColor[1][2] - 0.3f) < 1e-6, "texenv color restored");
        check(Math.abs(GlMirror.texCoord[1][1] - 0.6f) < 1e-6, "texcoord restored by CURRENT_BIT");
        check((GlMirror.STATE[0] & (1 << 9)) != 0 && (GlMirror.STATE[0] & (1 << 10)) == 0,
                "color mask restored");
        check(GlMirror.STATE[8] == GL11.GL_GREATER, "alpha func restored");
        check(GlMirror.STATE[9] == Float.floatToRawIntBits(0.5f), "alpha ref restored");
        check((GlMirror.STATE[0] & 384) == 128, "cull face restored");
        check((GlMirror.STATE[0] & 64) != 0, "front face restored");
        check(GlMirror.queryInteger(GL11.GL_ATTRIB_STACK_DEPTH) == 0, "attrib stack empty after pop");

        // ----- nesting + underflow ------------------------------------------------------
        GlMirror.matrixMode(GL11.GL_MODELVIEW);
        GlMirror.pushAttrib(GL11.GL_TRANSFORM_BIT);
        GlMirror.matrixMode(GL11.GL_TEXTURE);
        GlMirror.pushAttrib(GL11.GL_TRANSFORM_BIT);
        GlMirror.matrixMode(GL11.GL_PROJECTION);
        GlMirror.popAttrib();
        check(GlMirror.matrixMode == GL11.GL_TEXTURE, "nested pop restores inner snapshot");
        GlMirror.popAttrib();
        check(GlMirror.matrixMode == GL11.GL_MODELVIEW, "outer pop restores outer snapshot");
        GlMirror.popAttrib(); // underflow: no-op, must not throw
        check(GlMirror.matrixMode == GL11.GL_MODELVIEW, "attrib underflow is a no-op");

        // ----- recorded-op dispatch (the path list replay takes) ------------------------
        int[] args = { GlStream.MOP_PUSH_ATTRIB, 1, GL11.GL_TRANSFORM_BIT };
        GlMirror.matrixMode(GL11.GL_MODELVIEW);
        GlMirror.applyOp(args[0], args, 2);
        GlMirror.matrixMode(GL11.GL_TEXTURE);
        GlMirror.applyOp(GlStream.MOP_POP_ATTRIB, args, 0);
        check(GlMirror.matrixMode == GL11.GL_MODELVIEW,
                "applyOp dispatch restores attrib state at list replay");

        // ----- material-reuse versions ---------------------------------------------------
        long textureMatrixVersion = GlMirror.textureMatrixVersion;
        GlMirror.matrixMode(GL11.GL_TEXTURE);
        GlMirror.translate(1.0, 0.0, 0.0);
        check(GlMirror.textureMatrixVersion != textureMatrixVersion, "texture matrix mutation bumps its version");
        textureMatrixVersion = GlMirror.textureMatrixVersion;
        GlMirror.matrixMode(GL11.GL_PROJECTION);
        GlMirror.translate(1.0, 0.0, 0.0);
        check(GlMirror.textureMatrixVersion == textureMatrixVersion, "projection matrix mutation leaves texture version");
        long texEnvVersion = GlMirror.texEnvVersion;
        GlMirror.texEnvColor(0.25f, 0.5f, 0.75f, 1.0f);
        check(GlMirror.texEnvVersion != texEnvVersion, "texture environment mutation bumps its version");
        GlMirror.matrixMode(GL11.GL_MODELVIEW);

        float[] base = {
                0.8f, -0.2f, 0.31f, 0.0f,
                0.17f, 0.91f, -0.13f, 0.0f,
                -0.11f, 0.23f, 1.07f, 0.0f,
                2.5f, -3.75f, 4.125f, 1.0f
        };
        double[][] axes = {
                {37.0, 1.0, 0.0, 0.0},
                {-71.5, -1.0, 0.0, 0.0},
                {123.25, 0.0, 1.0, 0.0},
                {19.75, 0.0, -1.0, 0.0},
                {-149.5, 0.0, 0.0, 1.0},
                {88.0, 0.0, 0.0, -1.0}
        };
        FloatBuffer matrixOut = BufferUtils.createFloatBuffer(16);
        for (double[] axis : axes) {
            GlMirror.loadMatrix(FloatBuffer.wrap(base.clone()));
            GlMirror.rotate(axis[0], axis[1], axis[2], axis[3]);
            check(GlMirror.queryFloatv(GL11.GL_MODELVIEW_MATRIX, matrixOut), "modelview query for axis rotation");
            float[] expected = referenceRotate(base, axis[0], axis[1], axis[2], axis[3]);
            for (int i = 0; i < 16; i++) {
                check(Math.abs(matrixOut.get(i) - expected[i]) < 2e-6f,
                        "axis rotation fast path matches generic rotation");
            }
        }

        // ----- queries -------------------------------------------------------------------
        GlMirror.enable(GL11.GL_BLEND);
        check(GlMirror.queryEnabled(GL11.GL_BLEND) == Boolean.TRUE, "glIsEnabled(BLEND)");
        check(GlMirror.queryEnabled(GL11.GL_DITHER) == null, "untracked cap falls through");
        check(GlMirror.queryInteger(GL11.GL_DEPTH_FUNC) == GlMirror.STATE[1],
                "glGetInteger(DEPTH_FUNC)");
        check(GlMirror.queryInteger(GL13.GL_ACTIVE_TEXTURE)
                == GL13.GL_TEXTURE0 + GlMirror.activeUnit, "glGetInteger(ACTIVE_TEXTURE)");
        check(GlMirror.queryInteger(GL11.GL_BLEND_SRC) == GlMirror.STATE[2],
                "glGetInteger(BLEND_SRC)");
        check(GlMirror.queryInteger(GL11.GL_MAX_TEXTURE_SIZE) == null,
                "driver-dependent limits stay on the driver");
        check(GlMirror.queryBoolean(GL11.GL_DEPTH_WRITEMASK) != null, "glGetBoolean(DEPTH_WRITEMASK)");

        FloatBuffer fv = BufferUtils.createFloatBuffer(16);
        check(GlMirror.queryFloatv(GL11.GL_PROJECTION_MATRIX, fv), "glGetFloatv(PROJECTION)");
        check(!GlMirror.queryFloatv(GL11.GL_FOG_COLOR, fv), "untracked floatv falls through");
        IntBuffer iv = BufferUtils.createIntBuffer(4);
        check(GlMirror.queryIntegerv(GL11.GL_VIEWPORT, iv), "glGetIntegerv(VIEWPORT)");
        check(GlMirror.queryIntegerv(GL11.GL_DEPTH_FUNC, iv), "glGetIntegerv scalar fallback");
        check(!GlMirror.queryIntegerv(GL11.GL_RED_BITS, iv), "untracked integerv falls through");
        ByteBuffer bv = BufferUtils.createByteBuffer(4);
        check(GlMirror.queryBooleanv(GL11.GL_COLOR_WRITEMASK, bv), "glGetBooleanv(COLOR_WRITEMASK)");
        check(bv.get(0) == 0 && bv.get(1) == 1, "color mask bytes match masked channels");
        DoubleBuffer dv = BufferUtils.createDoubleBuffer(4);
        check(GlMirror.queryDoublev(GL11.GL_DEPTH_RANGE, dv), "glGetDoublev(DEPTH_RANGE)");

        // texenv: spec default when unset, set value when tracked, scale pnames truncate
        GlMirror.activeTexture(GL13.GL_TEXTURE0);
        check(GlMirror.queryTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE)
                == GL11.GL_MODULATE, "texenv unset pname answers the spec default");
        GlMirror.texEnvi(GL11.GL_TEXTURE_ENV_MODE, GL11.GL_REPLACE);
        check(GlMirror.queryTexEnvi(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_MODE)
                == GL11.GL_REPLACE, "texenv tracked pname answers the set value");
        GlMirror.texEnvf(GL13.GL_RGB_SCALE, 2.0f);
        check(GlMirror.queryTexEnvi(GL11.GL_TEXTURE_ENV, GL13.GL_RGB_SCALE) == 2,
                "texenv scale pname truncates to int like the driver");
        check(GlMirror.queryTexEnvi(0x8500 /* GL_TEXTURE_FILTER_CONTROL */, GL13.GL_COMBINE_RGB)
                == null, "non-env texenv target falls through");
        check(GlMirror.queryTexEnvfv(GL11.GL_TEXTURE_ENV, GL11.GL_TEXTURE_ENV_COLOR, fv),
                "texenv color floatv");

        // light/material: only lights 0-1 and front emission are tracked
        FloatBuffer light = FloatBuffer.wrap(new float[] {1f, 2f, 3f, 0f});
        GlMirror.matrixMode(GL11.GL_MODELVIEW);
        GlMirror.loadIdentity();
        GlMirror.light(GL11.GL_LIGHT0, GL11.GL_POSITION, light);
        check(GlMirror.queryLightfv(GL11.GL_LIGHT0, GL11.GL_POSITION, fv), "glGetLightfv(POSITION)");
        check(!GlMirror.queryLightfv(GL11.GL_LIGHT5, GL11.GL_POSITION, fv),
                "untracked light index falls through");
        FloatBuffer emit = FloatBuffer.wrap(new float[] {0.9f, 0.8f, 0.7f, 1f});
        GlMirror.material(GL11.GL_EMISSION, emit);
        check(GlMirror.queryMaterialfv(GL11.GL_FRONT, GL11.GL_EMISSION, fv), "glGetMaterialfv(EMISSION)");
        check(!GlMirror.queryMaterialfv(GL11.GL_BACK, GL11.GL_EMISSION, fv),
                "back-face material falls through");
    }

    private static float[] referenceRotate(float[] base, double angleDeg, double x, double y, double z) {
        double len = Math.sqrt(x * x + y * y + z * z);
        double nx = x / len, ny = y / len, nz = z / len;
        double rad = Math.toRadians(angleDeg);
        float c = (float) Math.cos(rad), s = (float) Math.sin(rad), t = (float) (1 - c);
        float[] rhs = new float[16];
        rhs[0] = (float) (nx * nx * t + c);
        rhs[1] = (float) (ny * nx * t + nz * s);
        rhs[2] = (float) (nz * nx * t - ny * s);
        rhs[4] = (float) (nx * ny * t - nz * s);
        rhs[5] = (float) (ny * ny * t + c);
        rhs[6] = (float) (nz * ny * t + nx * s);
        rhs[8] = (float) (nx * nz * t + ny * s);
        rhs[9] = (float) (ny * nz * t - nx * s);
        rhs[10] = (float) (nz * nz * t + c);
        rhs[15] = 1f;
        float[] out = new float[16];
        for (int col = 0; col < 3; col++) {
            for (int row = 0; row < 4; row++) {
                out[col * 4 + row] = base[row] * rhs[col * 4]
                        + base[4 + row] * rhs[col * 4 + 1]
                        + base[8 + row] * rhs[col * 4 + 2];
            }
        }
        out[12] = base[12];
        out[13] = base[13];
        out[14] = base[14];
        out[15] = base[15];
        return out;
    }

    private static void check(boolean value, String message) {
        if (!value) {
            throw new AssertionError("mirror bridge check failed: " + message);
        }
    }
}
