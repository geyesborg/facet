package org.soutalab.facet.glcompat.states;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;

/**
 * Per-texture-unit storage for texgen mode and plane coefficients. Based on Mesa's texgen.c storage model.
 */
public class TexGenState {
    // GL's initial GL_TEXTURE_GEN_MODE is GL_EYE_LINEAR for every coordinate, as the
    // planes below already carry their GL initial values and the NativeTexGen mirror
    // already defaults. Zero is not a defined mode - setMode refuses it - so a fresh
    // state answered 0 to glGetTexGen and an enable-only draw encoded no generation
    // on the FFP path while the native mirror generated eye-linear.
    private int modeS = GL11.GL_EYE_LINEAR, modeT = GL11.GL_EYE_LINEAR,
            modeR = GL11.GL_EYE_LINEAR, modeQ = GL11.GL_EYE_LINEAR;

    private final float[] objectPlaneS = {1, 0, 0, 0};
    private final float[] objectPlaneT = {0, 1, 0, 0};
    private final float[] objectPlaneR = {0, 0, 0, 0};
    private final float[] objectPlaneQ = {0, 0, 0, 0};

    private final float[] eyePlaneS = {1, 0, 0, 0};
    private final float[] eyePlaneT = {0, 1, 0, 0};
    private final float[] eyePlaneR = {0, 0, 0, 0};
    private final float[] eyePlaneQ = {0, 0, 0, 0};

    private static final Vector4f tempPlane = new Vector4f();
    private static final Matrix4f tempInverse = new Matrix4f();

    public int getMode(int coord) {
        return switch (coord) {
            case GL11.GL_S -> modeS;
            case GL11.GL_T -> modeT;
            case GL11.GL_R -> modeR;
            case GL11.GL_Q -> modeQ;
            default -> 0;
        };
    }

    /**
     * Records a {@code GL_TEXTURE_GEN_MODE} write, returning whether it landed.
     * Only the five generation modes GL defines are accepted; any other value
     * (including the 0 a NaN float/double parameter casts to) is
     * GL_INVALID_ENUM and leaves the recorded mode unchanged, as an unknown
     * coord already did. Recording a refused mode made glGetTexGen answer it
     * back and bumped the texgen generation on a GL no-op.
     */
    public boolean setMode(int coord, int mode) {
        switch (mode) {
            case GL11.GL_EYE_LINEAR, GL11.GL_OBJECT_LINEAR, GL11.GL_SPHERE_MAP,
                 GL13.GL_NORMAL_MAP, GL13.GL_REFLECTION_MAP -> {
            }
            default -> {
                return false;
            }
        }
        switch (coord) {
            case GL11.GL_S -> modeS = mode;
            case GL11.GL_T -> modeT = mode;
            case GL11.GL_R -> modeR = mode;
            case GL11.GL_Q -> modeQ = mode;
            default -> {
                return false;
            }
        }
        return true;
    }

    public float[] getObjectPlane(int coord) {
        return switch (coord) {
            case GL11.GL_S -> objectPlaneS;
            case GL11.GL_T -> objectPlaneT;
            case GL11.GL_R -> objectPlaneR;
            case GL11.GL_Q -> objectPlaneQ;
            // An unknown coord is GL_INVALID_ENUM: it must not alias the S
            // plane, or glTexGen with a bad coord would overwrite S state
            // (setMode already ignores an unknown coord the same way). A
            // throwaway zero plane makes the setters no-ops and reads zero.
            default -> new float[4];
        };
    }

    public float[] getEyePlane(int coord) {
        return switch (coord) {
            case GL11.GL_S -> eyePlaneS;
            case GL11.GL_T -> eyePlaneT;
            case GL11.GL_R -> eyePlaneR;
            case GL11.GL_Q -> eyePlaneQ;
            default -> new float[4];
        };
    }

    public void setObjectPlane(int coord, float[] plane) {
        final float[] dest = getObjectPlane(coord);
        System.arraycopy(plane, 0, dest, 0, 4);
    }

    /**
     * Set eye plane coefficients. Per GL spec (Mesa texgen.c:154), the plane is transformed by the inverse of the current modelview matrix at the time of the call.
     */
    public void setEyePlane(int coord, float[] plane, Matrix4f modelView) {
        final float[] dest = getEyePlane(coord);
        modelView.invert(tempInverse);
        tempPlane.set(plane[0], plane[1], plane[2], plane[3]);
        tempInverse.transformTranspose(tempPlane);
        dest[0] = tempPlane.x;
        dest[1] = tempPlane.y;
        dest[2] = tempPlane.z;
        dest[3] = tempPlane.w;
    }
}
