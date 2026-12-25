package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.stacks.FogStateStack;
import org.soutalab.facet.glcompat.stacks.LightStateStack;
import org.soutalab.facet.glcompat.states.ClipPlaneState;
import org.soutalab.facet.glcompat.states.LightModelState;
import org.soutalab.facet.glcompat.states.LightState;
import org.soutalab.facet.glcompat.states.MaterialState;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Vector4f;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;

import java.nio.FloatBuffer;
import java.util.List;

/**
 * Per-program compat uniform location cache and upload manager.
 *
 * <p>Manages {@code facet_*} uniforms injected by {@link CompatShaderTransformer} and {@code iris_*} matrix uniforms used by Iris/celeritas shader
 * programs.
 */
public class CompatUniformManager {

    // Uniform location indices within the cached array (package-private for tests)
    static final int LOC_MODELVIEW = 0;
    static final int LOC_MODELVIEW_INVERSE = 1;
    static final int LOC_PROJECTION = 2;
    static final int LOC_PROJECTION_INVERSE = 3;
    static final int LOC_NORMAL = 4;
    static final int LOC_LIGHTMAP_TEXTURE_MATRIX = 5;
    static final int LOC_FOG_DENSITY = 6;
    static final int LOC_FOG_START = 7;
    static final int LOC_FOG_END = 8;
    static final int LOC_FOG_COLOR = 9;
    static final int LOC_IRIS_MODELVIEW = 10;
    static final int LOC_IRIS_PROJECTION = 11;
    static final int LOC_IRIS_NORMAL = 12;
    static final int LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX = 13;
    static final int LOC_IRIS_TEXTURE_MATRIX = 14;
    static final int LOC_ALPHA_TEST_REF = 15;
    static final int LOC_SCENE_COLOR = 16;
    static final int LOC_CLIP_PLANES = 17;
    static final int LOC_CLIP_PLANES_ENABLED = 18;
    static final int LOC_IRIS_COLOR_MODULATOR = 19;

    // Light source fields: 12 per light × 2 lights = 24 locations
    static final int LIGHT_FIELDS = 12;
    static final int LF_AMBIENT = 0, LF_DIFFUSE = 1, LF_SPECULAR = 2, LF_POSITION = 3;
    static final int LF_HALF_VECTOR = 4, LF_SPOT_DIRECTION = 5, LF_SPOT_EXPONENT = 6;
    static final int LF_SPOT_CUTOFF = 7, LF_SPOT_COS_CUTOFF = 8;
    static final int LF_CONSTANT_ATTEN = 9, LF_LINEAR_ATTEN = 10, LF_QUADRATIC_ATTEN = 11;
    static final int LOC_LIGHT_BASE = 20;

    // Material fields: 5 locations
    static final int MF_EMISSION = 0, MF_AMBIENT = 1, MF_DIFFUSE = 2, MF_SPECULAR = 3, MF_SHININESS = 4;
    static final int MAT_FIELDS = 5;
    static final int LOC_MAT_BASE = LOC_LIGHT_BASE + 2 * LIGHT_FIELDS; // 43

    static final int LOC_CLIP_PLANE_MASK = LOC_MAT_BASE + MAT_FIELDS;
    static final int LOC_COUNT = LOC_CLIP_PLANE_MASK + 1;

    // Frozen name tables: each index is the field/slot contract the
    // LF_*/MF_*/LOC_* constants name, so the tables are unmodifiable
    // lists - a writable array would let a held reference point a slot
    // at another slot's uniform name.
    private static final List<String> LIGHT_FIELD_NAMES = List.of(
        "ambient", "diffuse", "specular", "position", "halfVector",
        "spotDirection", "spotExponent", "spotCutoff", "spotCosCutoff",
        "constantAttenuation", "linearAttenuation", "quadraticAttenuation");
    private static final List<String> MAT_FIELD_NAMES = List.of(
        "emission", "ambient", "diffuse", "specular", "shininess");

    private static final List<String> UNIFORM_NAMES;

    /** Names of the fixed slots 0..19, in slot order. */
    private static final List<String> BASE_NAMES = List.of(
        "glsm_ModelViewMatrix", "glsm_ModelViewMatrixInverse",
        "glsm_ProjectionMatrix", "glsm_ProjectionMatrixInverse",
        "glsm_NormalMatrix", "glsm_LightmapTextureMatrix",
        "glsm_FogDensity", "glsm_FogStart",
        "glsm_FogEnd", "glsm_FogColor",
        "iris_ModelViewMatrix", "iris_ProjectionMatrix",
        "iris_NormalMatrix", "iris_LightmapTextureMatrix",
        "iris_TextureMatrix", "glsm_currentAlphaTest",
        "glsm_SceneColor", "glsm_ClipPlane[0]",
        "glsm_ClipPlanesEnabled", "iris_ColorModulator");

    static {
        String[] uniformNames = new String[LOC_COUNT];
        for (int i = 0; i < BASE_NAMES.size(); i++) {
            uniformNames[i] = BASE_NAMES.get(i);
        }
        uniformNames[LOC_CLIP_PLANE_MASK] = "glsm_ClipPlaneMask";
        for (int li = 0; li < 2; li++) {
            for (int fi = 0; fi < LIGHT_FIELDS; fi++) {
                uniformNames[LOC_LIGHT_BASE + li * LIGHT_FIELDS + fi] =
                        "glsm_LightSource[" + li + "]." + LIGHT_FIELD_NAMES.get(fi);
            }
        }
        for (int fi = 0; fi < MAT_FIELDS; fi++) {
            uniformNames[LOC_MAT_BASE + fi] = "glsm_FrontMaterial." + MAT_FIELD_NAMES.get(fi);
        }
        UNIFORM_NAMES = List.of(uniformNames);
    }

    /** Per-program compat uniform locations and upload generations. */
    private static final CompatProgramUniformStates programStates = new CompatProgramUniformStates();

    /** How often the T-3 guard had to align the store to the upload's program (see {@link #alignStoreWithProgram}). */
    private static long programAlignments;

    /** Upload scratch state is thread-local because a shared drawable can be current on another thread. */
    private static final ThreadLocal<UploadBuffers> UPLOAD_BUFFERS = ThreadLocal.withInitial(UploadBuffers::new);

    private static final float LIGHTMAP_SCALE = 1.0f / 256.0f;
    private CompatUniformManager() {}

    public static long beforeLinkProgram(int program) {
        return programStates.invalidate(program);
    }

    public static void onLinkProgram(int program, long linkEpoch) {
        if (EXECUTOR.getProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
            GLStateManager.LOGGER.warn("CompatUniformManager: not caching uniforms for unsuccessfully linked program {}", program);
            return;
        }

        int[] locs = new int[LOC_COUNT];
        for (int i = 0; i < LOC_COUNT; i++) {
            locs[i] = EXECUTOR.getUniformLocation(program, UNIFORM_NAMES.get(i));
        }

        if (programStates.storeLinkedProgram(program, linkEpoch, locs)) {
            GLStateManager.LOGGER.debug("CompatUniformManager: program {} has compat uniforms", program);
        }
    }

    public static void onUseProgram(int program) {
        if (program == 0) return;
        if (!GLStateManager.isCachingEnabled()) {
            // SharedDrawable does not keep GLStateManager's source cache current.
            return;
        }

        CompatProgramUniformState state = programStates.get(program);
        if (state == null || !state.isValid()) return;

        alignStoreWithProgram(program);

        int[] locs = state.getLocations();
        // Uniform values are program-local, so each category is tracked per linked program on the cache-owning context.
        final int mvGen = GLStateManager.getMvGeneration();
        final int projGen = GLStateManager.getProjGeneration();
        final int texMatGen = GLStateManager.getTexMatrixGeneration();
        final boolean mvChanged = state.needsModelViewUpload(mvGen);
        final boolean projChanged = state.needsProjectionUpload(projGen);
        final boolean texMatChanged = state.needsTextureMatrixUpload(texMatGen);
        if (mvChanged || projChanged || texMatChanged) {
            if (!state.isValid()) return;
            uploadMatrices(locs, mvChanged, projChanged, texMatChanged);
            if (mvChanged) state.markModelViewUploaded(mvGen);
            if (projChanged) state.markProjectionUploaded(projGen);
            if (texMatChanged) state.markTextureMatrixUploaded(texMatGen);
        }

        final int fragGen = GLStateManager.getFragmentGeneration();
        final boolean fragmentChanged = state.needsFragmentUpload(fragGen);
        if (fragmentChanged) {
            if (!state.isValid()) return;
            uploadFragmentUniforms(locs);
            state.markFragmentUploaded(fragGen);
        }

        final int colorGen = GLStateManager.getColorGeneration();
        final boolean colorChanged = state.needsColorUpload(colorGen);
        if (colorChanged) {
            if (!state.isValid()) return;
            uploadColorModulator(locs);
            state.markColorUploaded(colorGen);
        }

        final int litGen = GLStateManager.getLightingGeneration();
        final boolean lightingChanged = state.needsLightingUpload(litGen);
        if (lightingChanged) {
            if (!state.isValid()) return;
            if (locs[LOC_SCENE_COLOR] != -1) uploadSceneColor(locs);
            uploadLightSources(locs);
            uploadMaterial(locs);
            state.markLightingUploaded(litGen);
        }

        final boolean hasClipPlaneUniforms = locs[LOC_CLIP_PLANES] != -1 || locs[LOC_CLIP_PLANES_ENABLED] != -1
            || locs[LOC_CLIP_PLANE_MASK] != -1;
        if (hasClipPlaneUniforms) {
            final int cpGen = GLStateManager.getClipPlaneGeneration();
            final boolean clipPlaneChanged = state.needsClipPlaneUpload(cpGen);
            if (clipPlaneChanged) {
                if (!state.isValid()) return;
                uploadClipPlanes(locs);
                state.markClipPlaneUploaded(cpGen);
            }
        }
    }

    /**
     * T-3 static defense (GL11/Forge seam census C-6, Neon escalation ruling 2026-11-30):
     * every {@code EXECUTOR.uniform*} upload in this class resolves against the runtime
     * store's current program ({@code DirectGlProgramStore}'s member/block lookup), never
     * against the {@code program} the upload belongs to, so the two must agree before any
     * upload runs. The normal path keeps them equal - {@code GLSMPrograms.glUseProgram}
     * binds the guest program into the store immediately before calling here - but the
     * store's current program can be left naming another program (the FFP variant, in the
     * seam's worst branch) or 0 (after {@code deleteProgram} zeroed it while the tracked
     * active program stayed set) or a stale excursion value (the register seed restores
     * the guest selection without restoring the store's current program). Without this
     * guard the uploads then land in that other program's uniform block under this
     * program's location indices, or drop silently against program 0.
     *
     * <p>The guard aligns the store's converter-side bind only; it never forges the
     * guest's own selection. It runs after the state-validity check, so a deleted
     * program (whose state was invalidated on the delete path) is never resurrected
     * into the store - its uploads keep dropping, as before.
     */
    private static void alignStoreWithProgram(int program) {
        final int current = EXECUTOR.currentProgram();
        if (current == program) return;
        if (programAlignments == 0) {
            GLStateManager.LOGGER.warn(
                "CompatUniformManager: the store named program {} while compat uniforms for {} were uploaded; aligning the store (further alignments are counted, not logged)",
                current, program);
        }
        programAlignments++;
        EXECUTOR.useProgram(program);
    }

    /** How often {@link #alignStoreWithProgram} had to fire (package-private for tests). */
    static long programAlignmentCount() {
        return programAlignments;
    }

    public static void refreshCurrentProgramMatrices() {
        if (!GLStateManager.isCachingEnabled()) {
            // Matrix state belongs to the cache-owning context during the splash screen.
            return;
        }

        final int program = GLStateManager.getActiveProgram();
        if (program == 0) {
            return;
        }

        CompatProgramUniformState state = programStates.get(program);
        if (state == null || !state.isValid()) {
            return;
        }

        int[] locs = state.getLocations();
        if (!state.isValid()) {
            return;
        }
        alignStoreWithProgram(program);
        uploadMatrices(locs, true, true, true);
        state.markModelViewUploaded(GLStateManager.getMvGeneration());
        state.markProjectionUploaded(GLStateManager.getProjGeneration());
        state.markTextureMatrixUploaded(GLStateManager.getTexMatrixGeneration());
    }

    // Guarded uploads: a -1 location (uniform absent from the program) is a no-op.
    private static void u1f(int[] locs, int slot, float value) {
        if (locs[slot] != -1) EXECUTOR.uniform1f(locs[slot], value);
    }

    private static void u1i(int[] locs, int slot, int value) {
        if (locs[slot] != -1) EXECUTOR.uniform1i(locs[slot], value);
    }

    private static void u4f(int[] locs, int slot, Vector4f v) {
        if (locs[slot] != -1) EXECUTOR.uniform4f(locs[slot], v.x, v.y, v.z, v.w);
    }

    private static void send4(FloatBuffer buf, int loc, float x, float y, float z, float w) {
        buf.clear();
        buf.put(x).put(y).put(z).put(w);
        buf.flip();
        EXECUTOR.uniform4(loc, buf);
    }

    /** One matrix into the shared buffer, fanned out to the glsm and iris slots in that order. */
    private static void mat4Pair(int[] locs, int glsmSlot, int irisSlot, Matrix4f matrix, UploadBuffers buffers) {
        if (locs[glsmSlot] == -1 && locs[irisSlot] == -1) return;
        matrix.get(buffers.mat4Buf);
        if (locs[glsmSlot] != -1) EXECUTOR.uniformMatrix4(locs[glsmSlot], false, buffers.mat4Buf);
        if (locs[irisSlot] != -1) EXECUTOR.uniformMatrix4(locs[irisSlot], false, buffers.mat4Buf);
    }

    private static void mat4Inverse(int[] locs, int slot, Matrix4f matrix, UploadBuffers buffers) {
        if (locs[slot] == -1) return;
        matrix.invert(buffers.scratchMatrix);
        buffers.scratchMatrix.get(buffers.mat4Buf);
        EXECUTOR.uniformMatrix4(locs[slot], false, buffers.mat4Buf);
    }

    private static void texMat(int[] locs, int slot, int unit, UploadBuffers buffers) {
        if (locs[slot] == -1) return;
        GLStateManager.getTextures().getTextureUnitMatrix(unit).get(buffers.mat4Buf);
        EXECUTOR.uniformMatrix4(locs[slot], false, buffers.mat4Buf);
    }

    private static void uploadMatrices(int[] locs, boolean mvChanged, boolean projChanged, boolean texMatChanged) {
        final Matrix4f mv = GLStateManager.getModelViewMatrix();
        final Matrix4f proj = GLStateManager.getProjectionMatrix();
        final UploadBuffers buffers = UPLOAD_BUFFERS.get();

        if (mvChanged) {
            mat4Pair(locs, LOC_MODELVIEW, LOC_IRIS_MODELVIEW, mv, buffers);
            mat4Inverse(locs, LOC_MODELVIEW_INVERSE, mv, buffers);

            // Normal matrix (inverse-transpose of upper-left 3x3 of ModelView), glsm slot then iris slot
            if (locs[LOC_NORMAL] != -1 || locs[LOC_IRIS_NORMAL] != -1) {
                mv.normal(buffers.normalMatrix);
                buffers.normalMatrix.get(buffers.mat3Buf);
                if (locs[LOC_NORMAL] != -1) EXECUTOR.uniformMatrix3(locs[LOC_NORMAL], false, buffers.mat3Buf);
                if (locs[LOC_IRIS_NORMAL] != -1) EXECUTOR.uniformMatrix3(locs[LOC_IRIS_NORMAL], false, buffers.mat3Buf);
            }
        }

        if (projChanged) {
            mat4Pair(locs, LOC_PROJECTION, LOC_IRIS_PROJECTION, proj, buffers);
            mat4Inverse(locs, LOC_PROJECTION_INVERSE, proj, buffers);
        }

        if (texMatChanged) {
            // Iris lightmap matrix is the precomputed constant; the glsm slot takes the
            // live unit-1 matrix and the iris texture slot the live unit-0 matrix.
            if (locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX] != -1) {
                EXECUTOR.uniformMatrix4(locs[LOC_IRIS_LIGHTMAP_TEXTURE_MATRIX], false, buffers.lightmapMatrixBuf);
            }
            texMat(locs, LOC_LIGHTMAP_TEXTURE_MATRIX, 1, buffers);
            texMat(locs, LOC_IRIS_TEXTURE_MATRIX, 0, buffers);
        }
    }

    private static void uploadFragmentUniforms(int[] locs) {
        // Fog uniforms
        FogStateStack fog = GLStateManager.getFogState();
        u1f(locs, LOC_FOG_DENSITY, Math.max(0.0f, fog.getDensity()));
        u1f(locs, LOC_FOG_START, fog.getStart());
        u1f(locs, LOC_FOG_END, fog.getEnd());
        if (locs[LOC_FOG_COLOR] != -1) {
            send4(UPLOAD_BUFFERS.get().vec4Buf, locs[LOC_FOG_COLOR],
                (float) fog.getFogColor().x, (float) fog.getFogColor().y, (float) fog.getFogColor().z, fog.getFogAlpha());
        }

        // Alpha test reference — core profile replacement for GL_ALPHA_TEST
        // Return -1.0f for ALWAYS or disabled so `alpha <= ref` never discards.
        if (locs[LOC_ALPHA_TEST_REF] != -1) {
            final float ref;
            if (!GLStateManager.getAlphaTest().isEnabled() || GLStateManager.getAlphaState().getFunction() == GL11.GL_ALWAYS) {
                ref = -1.0f;
            } else {
                ref = GLStateManager.getAlphaState().getReference();
            }
            EXECUTOR.uniform1f(locs[LOC_ALPHA_TEST_REF], ref);
        }

    }

    private static void uploadColorModulator(int[] locs) {
        if (locs[LOC_IRIS_COLOR_MODULATOR] == -1) {
            return;
        }

        final var color = GLStateManager.getColor();
        send4(UPLOAD_BUFFERS.get().vec4Buf, locs[LOC_IRIS_COLOR_MODULATOR],
            color.getRed(), color.getGreen(), color.getBlue(), color.getAlpha());
    }

    /**
     * Scene color = emission + ambient * lightModel.ambient, alpha = diffuse.a Same computation as {@code Uniforms.uploadLightingPreComputed()}.
     */
    private static void uploadSceneColor(int[] locs) {
        final MaterialState mat = GLStateManager.getFrontMaterial();
        final LightModelState lm = GLStateManager.getLightModel();
        send4(UPLOAD_BUFFERS.get().vec4Buf, locs[LOC_SCENE_COLOR],
            mat.emission.x + mat.ambient.x * lm.ambient.x,
            mat.emission.y + mat.ambient.y * lm.ambient.y,
            mat.emission.z + mat.ambient.z * lm.ambient.z,
            mat.diffuse.w);
    }

    private static void uploadLightSources(int[] locs) {
        if (!hasUniformLocation(locs, LOC_LIGHT_BASE, 2 * LIGHT_FIELDS)) return;
        final LightStateStack[] lights = GLStateManager.getLightDataStates();
        for (int li = 0; li < 2; li++) {
            final int base = LOC_LIGHT_BASE + li * LIGHT_FIELDS;
            final LightState light = lights[li];

            u4f(locs, base + LF_AMBIENT, light.ambient);
            u4f(locs, base + LF_DIFFUSE, light.diffuse);
            u4f(locs, base + LF_SPECULAR, light.specular);
            u4f(locs, base + LF_POSITION, light.position);
            if (locs[base + LF_HALF_VECTOR] != -1) {
                // halfVector = normalize(normalize(position.xyz) + eye), eye=(0,0,1) for infinite viewer
                float hx, hy, hz;
                if (light.position.w == 0.0f) {
                    final float len = (float) Math.sqrt(light.position.x * light.position.x
                            + light.position.y * light.position.y
                            + light.position.z * light.position.z);
                    if (len > 0) {
                        hx = light.position.x / len;
                        hy = light.position.y / len;
                        hz = light.position.z / len + 1.0f;
                    } else {
                        hx = 0; hy = 0; hz = 1;
                    }
                } else {
                    hx = 0; hy = 0; hz = 1;
                }
                final float hlen = (float) Math.sqrt(hx * hx + hy * hy + hz * hz);
                if (hlen > 0) { hx /= hlen; hy /= hlen; hz /= hlen; }
                EXECUTOR.uniform4f(locs[base + LF_HALF_VECTOR], hx, hy, hz, 0.0f);
            }
            if (locs[base + LF_SPOT_DIRECTION] != -1) EXECUTOR.uniform3f(locs[base + LF_SPOT_DIRECTION], light.spotDirection.x, light.spotDirection.y, light.spotDirection.z);
            u1f(locs, base + LF_SPOT_EXPONENT, light.spotExponent);
            u1f(locs, base + LF_SPOT_CUTOFF, light.spotCutoff);
            u1f(locs, base + LF_SPOT_COS_CUTOFF, light.spotCosCutoff);
            u1f(locs, base + LF_CONSTANT_ATTEN, light.constantAttenuation);
            u1f(locs, base + LF_LINEAR_ATTEN, light.linearAttenuation);
            u1f(locs, base + LF_QUADRATIC_ATTEN, light.quadraticAttenuation);
        }
    }

    private static void uploadMaterial(int[] locs) {
        if (!hasUniformLocation(locs, LOC_MAT_BASE, MAT_FIELDS)) return;
        final MaterialState mat = GLStateManager.getFrontMaterial();
        u4f(locs, LOC_MAT_BASE + MF_EMISSION, mat.emission);
        u4f(locs, LOC_MAT_BASE + MF_AMBIENT, mat.ambient);
        u4f(locs, LOC_MAT_BASE + MF_DIFFUSE, mat.diffuse);
        u4f(locs, LOC_MAT_BASE + MF_SPECULAR, mat.specular);
        u1f(locs, LOC_MAT_BASE + MF_SHININESS, mat.shininess);
    }

    static boolean hasUniformLocation(int[] locations, int offset, int count) {
        for (int index = offset; index < offset + count; index++) {
            if (locations[index] != -1) {
                return true;
            }
        }
        return false;
    }

    private static void uploadClipPlanes(int[] locs) {
        u1i(locs, LOC_CLIP_PLANE_MASK, GLStateManager.ctx().clipPlaneEnabledMask);
        u1i(locs, LOC_CLIP_PLANES_ENABLED, GLStateManager.anyClipPlaneEnabled() ? 1 : 0);
        if (locs[LOC_CLIP_PLANES] != -1) {
            final ClipPlaneState cps = GLStateManager.getClipPlaneState();
            FloatBuffer clipPlaneBuf = UPLOAD_BUFFERS.get().clipPlaneBuf;
            clipPlaneBuf.clear();
            cps.putEffectivePlanes(GLStateManager.ctx().clipPlaneEnabledMask, clipPlaneBuf);
            clipPlaneBuf.flip();
            EXECUTOR.uniform4(locs[LOC_CLIP_PLANES], clipPlaneBuf);
        }
    }

    public static void onDeleteProgram(int program) {
        programStates.invalidate(program);
    }

    /** Upload scratch buffers local to one GL-owning thread. */
    private static final class UploadBuffers {
        private final FloatBuffer mat4Buf = BufferUtils.createFloatBuffer(16);
        private final FloatBuffer mat3Buf = BufferUtils.createFloatBuffer(9);
        private final FloatBuffer vec4Buf = BufferUtils.createFloatBuffer(4);
        private final FloatBuffer clipPlaneBuf = BufferUtils.createFloatBuffer(32);
        private final FloatBuffer lightmapMatrixBuf = BufferUtils.createFloatBuffer(16);
        private final Matrix3f normalMatrix = new Matrix3f();
        private final Matrix4f scratchMatrix = new Matrix4f();

        private UploadBuffers() {
            new Matrix4f().scale(LIGHTMAP_SCALE).translate(8.0f, 8.0f, 8.0f).get(lightmapMatrixBuf);
        }
    }
}
