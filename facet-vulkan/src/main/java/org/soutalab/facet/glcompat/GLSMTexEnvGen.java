package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import java.nio.DoubleBuffer;
import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL13;
import org.lwjgl.opengl.GL14;
import static org.soutalab.facet.glcompat.GLStateManager.handleTexEnvScalar;
import static org.soutalab.facet.glcompat.GLSMDraws.guardUnsupportedFFP;
import static org.soutalab.facet.glcompat.GLStateManager.beforeUncapturedStateChange;
import static org.soutalab.facet.glcompat.GLStateManager.ctx;
import static org.soutalab.facet.glcompat.GLStateManager.rejectExitCapture;
import static org.soutalab.facet.glcompat.GLStateManager.glTexParameterf;
import static org.soutalab.facet.glcompat.GLStateManager.isCachingEnabled;
import static org.soutalab.facet.glcompat.GLStateManager.texGenTempPlane;
import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

public final class GLSMTexEnvGen {

    private GLSMTexEnvGen() {}

    // Buffer forms must refuse a short buffer or a non-finite component
    // before touching tracked state: the absolute reads below otherwise
    // throw IndexOutOfBoundsException out of a GL call (after a partial
    // write, for the getters), and a NaN/infinite env colour or texgen
    // plane poisons the recorded state and its mirror. A refused call
    // leaves state and generations unchanged, as GL_INVALID_VALUE does.
    private static boolean finite4(float a, float b, float c, float d) {
        return Float.isFinite(a) && Float.isFinite(b) && Float.isFinite(c) && Float.isFinite(d);
    }

    private static boolean validCoord(int coord) {
        return coord == GL11.GL_S || coord == GL11.GL_T || coord == GL11.GL_R || coord == GL11.GL_Q;
    }

    /**
     * Records a refused texenv/texgen call's GL error before returning.
     * These routes execute immediately (they are not display-list
     * recorded), so the error belongs at call time in either cache mode;
     * the guards sit before any state, mirror or generation moves.
     * Returning silently made glGetError report GL_NO_ERROR for calls GL
     * errors on. Defined forms this seat does not track (combine params
     * via a float buffer, an int-buffer env colour or texgen plane, LOD
     * bias via the buffer form) record no error rather than claiming
     * they are undefined.
     */
    private static void recordRefusal(int error) {
        EXECUTOR.recordError(error);
    }

    /** The scalar texenv pnames the tracked state stores (colour is buffer-only). */
    private static boolean validTexEnvScalarPname(int pname) {
        return switch (pname) {
            case GL11.GL_TEXTURE_ENV_MODE, GL13.GL_COMBINE_RGB, GL13.GL_COMBINE_ALPHA,
                 GL13.GL_SOURCE0_RGB, GL13.GL_SOURCE1_RGB, GL13.GL_SOURCE2_RGB,
                 GL13.GL_SOURCE0_ALPHA, GL13.GL_SOURCE1_ALPHA, GL13.GL_SOURCE2_ALPHA,
                 GL13.GL_OPERAND0_RGB, GL13.GL_OPERAND1_RGB, GL13.GL_OPERAND2_RGB,
                 GL13.GL_OPERAND0_ALPHA, GL13.GL_OPERAND1_ALPHA, GL13.GL_OPERAND2_ALPHA,
                 GL13.GL_RGB_SCALE, GL11.GL_ALPHA_SCALE -> true;
            default -> false;
        };
    }

    /** The five generation modes GL defines, mirroring TexGenState.setMode. */
    private static boolean validTexGenMode(int mode) {
        return switch (mode) {
            case GL11.GL_EYE_LINEAR, GL11.GL_OBJECT_LINEAR, GL11.GL_SPHERE_MAP,
                 GL13.GL_NORMAL_MAP, GL13.GL_REFLECTION_MAP -> true;
            default -> false;
        };
    }

    private static boolean validTexGenPname(int pname) {
        return pname == GL11.GL_TEXTURE_GEN_MODE
                || pname == GL11.GL_OBJECT_PLANE || pname == GL11.GL_EYE_PLANE;
    }

    public static void glTexEnvi(int target, int pname, int param) {
        if (!validTexEnvScalar(target, pname)) {
            recordRefusal(GL11.GL_INVALID_ENUM);
            return;
        }
        handleTexEnvScalar(target, pname, param);
    }

    public static void glTexEnvf(int target, int pname, float param) {
            if (!validTexEnvScalar(target, pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (!Float.isFinite(param)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            handleTexEnvScalar(target, pname, param);
        }

    private static boolean validTexEnvScalar(int target, int pname) {
        if (target == GL14.GL_TEXTURE_FILTER_CONTROL) {
            return pname == GL14.GL_TEXTURE_LOD_BIAS;
        }
        return target == GL11.GL_TEXTURE_ENV && validTexEnvScalarPname(pname);
    }

    public static void glTexEnv(int target, int pname, FloatBuffer params) {
        rejectExitCapture();
            if (target == GL11.GL_TEXTURE_ENV && pname == GL11.GL_TEXTURE_ENV_COLOR) {
                if (params.remaining() < 4) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
                final int pos = params.position();
                if (!finite4(params.get(pos), params.get(pos + 1), params.get(pos + 2), params.get(pos + 3))) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
                beforeUncapturedStateChange();
                final int unit = ctx().activeTextureUnit.getValue();
                final var envState = ctx().textures.getTexEnvState(unit);
                envState.beforeModify();
                envState.envColorR = params.get(pos);
                envState.envColorG = params.get(pos + 1);
                envState.envColorB = params.get(pos + 2);
                envState.envColorA = params.get(pos + 3);
                ctx().fragmentGeneration++;
                // Mirror into the store model replay reads (#3655), on the stub's active unit.
                org.soutalab.facet.vulkan.NativeTextureEnvironment.current().color(unit, target, pname,
                        envState.envColorR, envState.envColorG, envState.envColorB, envState.envColorA);
                return;
            }
            if (target == GL14.GL_TEXTURE_FILTER_CONTROL) {
                if (pname != GL14.GL_TEXTURE_LOD_BIAS) {
                    recordRefusal(GL11.GL_INVALID_ENUM);
                    return;
                }
                guardUnsupportedFFP(
                        "glTexEnv",
                        "LOD bias via buffer glTexEnv is not supported; use glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, value) instead.");
                return;
            }
            if (target != GL11.GL_TEXTURE_ENV || !validTexEnvScalarPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            // Silently ignore other buffer glTexEnv calls (some mods pass combine params via buffers)
        }

    public static void glTexEnv(int target, int pname, IntBuffer params) {
        rejectExitCapture();
            if (target == GL14.GL_TEXTURE_FILTER_CONTROL) {
                if (pname != GL14.GL_TEXTURE_LOD_BIAS) {
                    recordRefusal(GL11.GL_INVALID_ENUM);
                }
                return;
            }
            if (target != GL11.GL_TEXTURE_ENV
                    || (!validTexEnvScalarPname(pname) && pname != GL11.GL_TEXTURE_ENV_COLOR)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < 1) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            if (pname != GL11.GL_TEXTURE_ENV_COLOR) {
                handleTexEnvScalar(target, pname, (float) params.get(params.position()));
            }
        }

    public static float glGetTexEnvf(int target, int pname) {
            return (float) glGetTexEnvi(target, pname);
        }

    public static int glGetTexEnvi(int target, int pname) {
        rejectExitCapture();
            if (target == GL14.GL_TEXTURE_FILTER_CONTROL && pname == GL14.GL_TEXTURE_LOD_BIAS) return 0;
            if (target != GL11.GL_TEXTURE_ENV || !validTexEnvScalarPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return 0;
            }

            final var envState = ctx().textures.getTexEnvState(ctx().activeTextureUnit.getValue());
            return switch (pname) {
                case GL11.GL_TEXTURE_ENV_MODE -> envState.mode;
                case GL13.GL_COMBINE_RGB -> envState.combineRgb;
                case GL13.GL_COMBINE_ALPHA -> envState.combineAlpha;
                case GL13.GL_SOURCE0_RGB -> envState.sourceRgb[0];
                case GL13.GL_SOURCE1_RGB -> envState.sourceRgb[1];
                case GL13.GL_SOURCE2_RGB -> envState.sourceRgb[2];
                case GL13.GL_SOURCE0_ALPHA -> envState.sourceAlpha[0];
                case GL13.GL_SOURCE1_ALPHA -> envState.sourceAlpha[1];
                case GL13.GL_SOURCE2_ALPHA -> envState.sourceAlpha[2];
                case GL13.GL_OPERAND0_RGB -> envState.operandRgb[0];
                case GL13.GL_OPERAND1_RGB -> envState.operandRgb[1];
                case GL13.GL_OPERAND2_RGB -> envState.operandRgb[2];
                case GL13.GL_OPERAND0_ALPHA -> envState.operandAlpha[0];
                case GL13.GL_OPERAND1_ALPHA -> envState.operandAlpha[1];
                case GL13.GL_OPERAND2_ALPHA -> envState.operandAlpha[2];
                case GL13.GL_RGB_SCALE -> (int) envState.scaleRgb;
                case GL11.GL_ALPHA_SCALE -> (int) envState.scaleAlpha;
                default -> 0;
            };
        }

    public static void glGetTexEnv(int target, int pname, IntBuffer params) {
        rejectExitCapture();
            if (target == GL14.GL_TEXTURE_FILTER_CONTROL && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
            if (target != GL11.GL_TEXTURE_ENV
                    || (!validTexEnvScalarPname(pname) && pname != GL11.GL_TEXTURE_ENV_COLOR)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < (pname == GL11.GL_TEXTURE_ENV_COLOR ? 4 : 1)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            if (pname == GL11.GL_TEXTURE_ENV_COLOR) {
                final var envState = ctx().textures.getTexEnvState(ctx().activeTextureUnit.getValue());
                params.put(params.position(), (int) (envState.envColorR * 2147483647.0f));
                params.put(params.position() + 1, (int) (envState.envColorG * 2147483647.0f));
                params.put(params.position() + 2, (int) (envState.envColorB * 2147483647.0f));
                params.put(params.position() + 3, (int) (envState.envColorA * 2147483647.0f));
            } else {
                params.put(params.position(), glGetTexEnvi(target, pname));
            }
        }

    public static void glGetTexEnv(int target, int pname, FloatBuffer params) {
        rejectExitCapture();
            if (target == GL14.GL_TEXTURE_FILTER_CONTROL && pname == GL14.GL_TEXTURE_LOD_BIAS) return;
            if (target != GL11.GL_TEXTURE_ENV
                    || (!validTexEnvScalarPname(pname) && pname != GL11.GL_TEXTURE_ENV_COLOR)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < (pname == GL11.GL_TEXTURE_ENV_COLOR ? 4 : 1)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            if (pname == GL11.GL_TEXTURE_ENV_COLOR) {
                final var envState = ctx().textures.getTexEnvState(ctx().activeTextureUnit.getValue());
                params.put(params.position(), envState.envColorR);
                params.put(params.position() + 1, envState.envColorG);
                params.put(params.position() + 2, envState.envColorB);
                params.put(params.position() + 3, envState.envColorA);
            } else {
                params.put(params.position(), (float) glGetTexEnvi(target, pname));
            }
        }

    public static void glTexGeni(int coord, int pname, int param) {
            if (!validCoord(coord) || pname != GL11.GL_TEXTURE_GEN_MODE || !validTexGenMode(param)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            if (!isCachingEnabled()) return;
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                final int unit = ctx().activeTextureUnit.getValue();
                if (ctx().textures.getTexGenState(unit).setMode(coord, param)) {
                    ctx().texGenGeneration++;
                }
            }
        }

    public static void glTexGenf(int coord, int pname, float param) {
            // Single-float form only valid for GL_TEXTURE_GEN_MODE
            glTexGeni(coord, pname, (int) param);
        }

    public static void glTexGend(int coord, int pname, double param) {
            glTexGeni(coord, pname, (int) param);
        }

    public static void glTexGen(int coord, int pname, FloatBuffer params) {
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                if (params.remaining() < 1) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
                if (!validTexGenMode((int) params.get(params.position()))) {
                    recordRefusal(GL11.GL_INVALID_ENUM);
                    return;
                }
            } else {
                final int p0 = params.position();
                if (params.remaining() < 4
                        || !finite4(params.get(p0), params.get(p0 + 1), params.get(p0 + 2), params.get(p0 + 3))) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
            }
            beforeUncapturedStateChange();
            if (!isCachingEnabled()) return;
            final int unit = ctx().activeTextureUnit.getValue();
            final var texGenState = ctx().textures.getTexGenState(unit);
            final int pos = params.position();
            switch (pname) {
                case GL11.GL_TEXTURE_GEN_MODE -> {
                    if (texGenState.setMode(coord, (int) params.get(pos))) {
                        ctx().texGenGeneration++;
                    }
                }
                case GL11.GL_OBJECT_PLANE -> {
                    texGenTempPlane[0] = params.get(pos);
                    texGenTempPlane[1] = params.get(pos + 1);
                    texGenTempPlane[2] = params.get(pos + 2);
                    texGenTempPlane[3] = params.get(pos + 3);
                    texGenState.setObjectPlane(coord, texGenTempPlane);
                    ctx().texGenGeneration++;
                }
                case GL11.GL_EYE_PLANE -> {
                    texGenTempPlane[0] = params.get(pos);
                    texGenTempPlane[1] = params.get(pos + 1);
                    texGenTempPlane[2] = params.get(pos + 2);
                    texGenTempPlane[3] = params.get(pos + 3);
                    texGenState.setEyePlane(coord, texGenTempPlane, ctx().modelViewMatrix);
                    ctx().texGenGeneration++;
                }
            }
        }

    public static void glTexGen(int coord, int pname, DoubleBuffer params) {
            final int pos = params.position();
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                if (params.remaining() < 1) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
                if (!validTexGenMode((int) params.get(pos))) {
                    recordRefusal(GL11.GL_INVALID_ENUM);
                    return;
                }
            } else {
                if (params.remaining() < 4
                        || !finite4((float) params.get(pos), (float) params.get(pos + 1),
                                (float) params.get(pos + 2), (float) params.get(pos + 3))) {
                    recordRefusal(GL11.GL_INVALID_VALUE);
                    return;
                }
            }
            beforeUncapturedStateChange();
            if (!isCachingEnabled()) return;
            final int unit = ctx().activeTextureUnit.getValue();
            final var texGenState = ctx().textures.getTexGenState(unit);
            switch (pname) {
                case GL11.GL_TEXTURE_GEN_MODE -> {
                    // Mode needs only the one component the guard checked;
                    // reading plane components here threw on a valid
                    // one-to-three-element mode buffer.
                    if (texGenState.setMode(coord, (int) params.get(pos))) {
                        ctx().texGenGeneration++;
                    }
                }
                case GL11.GL_OBJECT_PLANE -> {
                    texGenTempPlane[0] = (float) params.get(pos);
                    texGenTempPlane[1] = (float) params.get(pos + 1);
                    texGenTempPlane[2] = (float) params.get(pos + 2);
                    texGenTempPlane[3] = (float) params.get(pos + 3);
                    texGenState.setObjectPlane(coord, texGenTempPlane);
                    ctx().texGenGeneration++;
                }
                case GL11.GL_EYE_PLANE -> {
                    texGenTempPlane[0] = (float) params.get(pos);
                    texGenTempPlane[1] = (float) params.get(pos + 1);
                    texGenTempPlane[2] = (float) params.get(pos + 2);
                    texGenTempPlane[3] = (float) params.get(pos + 3);
                    texGenState.setEyePlane(coord, texGenTempPlane, ctx().modelViewMatrix);
                    ctx().texGenGeneration++;
                }
            }
        }

    public static void glTexGen(int coord, int pname, IntBuffer params) {
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < 1) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            // The int-buffer plane form is defined GL this seat does not track.
            if (pname != GL11.GL_TEXTURE_GEN_MODE) return;
            if (!validTexGenMode(params.get(params.position()))) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            beforeUncapturedStateChange();
            if (!isCachingEnabled()) return;
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                final int unit = ctx().activeTextureUnit.getValue();
                if (ctx().textures.getTexGenState(unit).setMode(coord, params.get(params.position()))) {
                    ctx().texGenGeneration++;
                }
            }
        }

    public static int glGetTexGeni(int coord, int pname) {
        rejectExitCapture();
            if (!validCoord(coord) || pname != GL11.GL_TEXTURE_GEN_MODE) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return 0;
            }
            return ctx().textures.getTexGenState(ctx().activeTextureUnit.getValue()).getMode(coord);
        }

    public static float glGetTexGenf(int coord, int pname) {
            return (float) glGetTexGeni(coord, pname);
        }

    public static double glGetTexGend(int coord, int pname) {
            return glGetTexGeni(coord, pname);
        }

    public static void glGetTexGen(int coord, int pname, IntBuffer params) {
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < (pname == GL11.GL_TEXTURE_GEN_MODE ? 1 : 4)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            // The int-buffer plane form is defined GL this seat does not track.
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                params.put(params.position(), glGetTexGeni(coord, pname));
            }
        }

    public static void glGetTexGen(int coord, int pname, FloatBuffer params) {
        rejectExitCapture();
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < (pname == GL11.GL_TEXTURE_GEN_MODE ? 1 : 4)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            final var state = ctx().textures.getTexGenState(ctx().activeTextureUnit.getValue());
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                params.put(params.position(), (float) state.getMode(coord));
            } else if (pname == GL11.GL_OBJECT_PLANE) {
                final float[] plane = state.getObjectPlane(coord);
                params.put(params.position(), plane[0]);
                params.put(params.position() + 1, plane[1]);
                params.put(params.position() + 2, plane[2]);
                params.put(params.position() + 3, plane[3]);
            } else if (pname == GL11.GL_EYE_PLANE) {
                final float[] plane = state.getEyePlane(coord);
                params.put(params.position(), plane[0]);
                params.put(params.position() + 1, plane[1]);
                params.put(params.position() + 2, plane[2]);
                params.put(params.position() + 3, plane[3]);
            }
        }

    public static void glGetTexGen(int coord, int pname, DoubleBuffer params) {
        rejectExitCapture();
            if (!validCoord(coord) || !validTexGenPname(pname)) {
                recordRefusal(GL11.GL_INVALID_ENUM);
                return;
            }
            if (params.remaining() < (pname == GL11.GL_TEXTURE_GEN_MODE ? 1 : 4)) {
                recordRefusal(GL11.GL_INVALID_VALUE);
                return;
            }
            final var state = ctx().textures.getTexGenState(ctx().activeTextureUnit.getValue());
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                params.put(params.position(), state.getMode(coord));
            } else if (pname == GL11.GL_OBJECT_PLANE) {
                final float[] plane = state.getObjectPlane(coord);
                params.put(params.position(), plane[0]);
                params.put(params.position() + 1, plane[1]);
                params.put(params.position() + 2, plane[2]);
                params.put(params.position() + 3, plane[3]);
            } else if (pname == GL11.GL_EYE_PLANE) {
                final float[] plane = state.getEyePlane(coord);
                params.put(params.position(), plane[0]);
                params.put(params.position() + 1, plane[1]);
                params.put(params.position() + 2, plane[2]);
                params.put(params.position() + 3, plane[3]);
            }
        }
}
