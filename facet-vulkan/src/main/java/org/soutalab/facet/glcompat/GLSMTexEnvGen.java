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

    public static void glTexEnvi(int target, int pname, int param) {
        handleTexEnvScalar(target, pname, param);
    }

    public static void glTexEnvf(int target, int pname, float param) {
            handleTexEnvScalar(target, pname, param);
        }

    public static void glTexEnv(int target, int pname, FloatBuffer params) {
        rejectExitCapture();
            if (target == GL11.GL_TEXTURE_ENV && pname == GL11.GL_TEXTURE_ENV_COLOR && params.remaining() >= 4) {
                final int pos = params.position();
                if (!finite4(params.get(pos), params.get(pos + 1), params.get(pos + 2), params.get(pos + 3))) {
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
                guardUnsupportedFFP(
                        "glTexEnv",
                        "LOD bias via buffer glTexEnv is not supported; use glTexParameterf(GL_TEXTURE_2D, GL_TEXTURE_LOD_BIAS, value) instead.");
                return;
            }
            // Silently ignore other buffer glTexEnv calls (some mods pass combine params via buffers)
        }

    public static void glTexEnv(int target, int pname, IntBuffer params) {
        rejectExitCapture();
            if (target == GL11.GL_TEXTURE_ENV && params.remaining() >= 1) {
                handleTexEnvScalar(target, pname, (float) params.get(params.position()));
            }
        }

    public static float glGetTexEnvf(int target, int pname) {
            return (float) glGetTexEnvi(target, pname);
        }

    public static int glGetTexEnvi(int target, int pname) {
        rejectExitCapture();
            if (target != GL11.GL_TEXTURE_ENV) return 0;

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
            if (target != GL11.GL_TEXTURE_ENV) return;
            if (params.remaining() < (pname == GL11.GL_TEXTURE_ENV_COLOR ? 4 : 1)) return;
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
            if (target != GL11.GL_TEXTURE_ENV) return;
            if (params.remaining() < (pname == GL11.GL_TEXTURE_ENV_COLOR ? 4 : 1)) return;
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
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                if (params.remaining() < 1) return;
            } else if (pname == GL11.GL_OBJECT_PLANE || pname == GL11.GL_EYE_PLANE) {
                final int p0 = params.position();
                if (!validCoord(coord) || params.remaining() < 4
                        || !finite4(params.get(p0), params.get(p0 + 1), params.get(p0 + 2), params.get(p0 + 3))) {
                    return;
                }
            } else {
                return;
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
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                if (params.remaining() < 1) return;
            } else if (pname == GL11.GL_OBJECT_PLANE || pname == GL11.GL_EYE_PLANE) {
                if (!validCoord(coord) || params.remaining() < 4
                        || !finite4((float) params.get(pos), (float) params.get(pos + 1),
                                (float) params.get(pos + 2), (float) params.get(pos + 3))) {
                    return;
                }
            } else {
                return;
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
            if (pname != GL11.GL_TEXTURE_GEN_MODE || params.remaining() < 1) return;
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
            if (pname == GL11.GL_TEXTURE_GEN_MODE) {
                return ctx().textures.getTexGenState(ctx().activeTextureUnit.getValue()).getMode(coord);
            }
            return 0;
        }

    public static float glGetTexGenf(int coord, int pname) {
            return (float) glGetTexGeni(coord, pname);
        }

    public static double glGetTexGend(int coord, int pname) {
            return glGetTexGeni(coord, pname);
        }

    public static void glGetTexGen(int coord, int pname, IntBuffer params) {
            if (pname == GL11.GL_TEXTURE_GEN_MODE && params.remaining() >= 1) {
                params.put(params.position(), glGetTexGeni(coord, pname));
            }
        }

    public static void glGetTexGen(int coord, int pname, FloatBuffer params) {
        rejectExitCapture();
            if (params.remaining() < (pname == GL11.GL_TEXTURE_GEN_MODE ? 1 : 4)) return;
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
            if (params.remaining() < (pname == GL11.GL_TEXTURE_GEN_MODE ? 1 : 4)) return;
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
