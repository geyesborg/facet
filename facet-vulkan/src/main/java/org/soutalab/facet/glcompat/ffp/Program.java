package org.soutalab.facet.glcompat.ffp;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.GLDebug;
import org.soutalab.facet.glcompat.DepthPeel;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.backend.DirectGlExecutor;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL32;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL43;
import org.lwjgl.opengl.KHRDebug;

import java.util.concurrent.atomic.AtomicInteger;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

/**
 * A compiled and linked FFP emulation program (vertex + fragment shaders). Owns the GL program handle and caches uniform locations.
 */
public class Program {

    private static final AtomicInteger PROGRAM_COUNTER = new AtomicInteger();

     private final int programId;
     private final VertexKey vertexKey;
     private final FragmentKey fragmentKey;
    private final ProgramUniformState uniformState = new ProgramUniformState();

    // Uniform locations (-1 = not present in this variant)
    // Matrices
    public int locModelViewMatrix = -1;
    public int locProjectionMatrix = -1;
    public int locMVPMatrix = -1;
    public int locNormalMatrix = -1;
    public int locTextureMatrix0 = -1;
    public int locTextureMatrix2 = -1;
    public int locTextureMatrix3 = -1;

    // Current state defaults
    public int locCurrentNormal = -1;
    int locWeatherParams0 = -1;
    int locWeatherParams1 = -1;
    int locWeatherParams2 = -1;
    int locWeatherParams3 = -1;
    public int locCurrentColor = -1;
    public int locCurrentTexCoord = -1;
    public int locCurrentTexCoord2 = -1;
    public int locCurrentTexCoord3 = -1;
    public int locCurrentLightmapCoord = -1;
    public int locLightmapTextureMatrix = -1;

    // Lighting - color material path (raw values)
    public int locLightModelAmbient = -1;
    public int locMaterialEmission = -1;
    public int locMaterialAmbient = -1;
    public int locMaterialDiffuse = -1;
    public int locMaterialSpecular = -1;
    public int locMaterialShininess = -1;
    public int locLight0Ambient = -1;
    public int locLight0Diffuse = -1;
    public int locLight0Specular = -1;
    public int locLight1Ambient = -1;
    public int locLight1Diffuse = -1;
    public int locLight1Specular = -1;

    // Lighting - pre-computed path
    public int locSceneColor = -1;
    public int locLightProd0Ambient = -1;
    public int locLightProd0Diffuse = -1;
    public int locLightProd0Specular = -1;
    public int locLightProd1Ambient = -1;
    public int locLightProd1Diffuse = -1;
    public int locLightProd1Specular = -1;

    // Light positions
    public int locLight0Position = -1;
    public int locLight1Position = -1;

    // Normal scale (for rescale normals)
    public int locNormalScale = -1;

    // TexGen plane uniforms
    public int locTexGenObjPlaneS = -1;
    public int locTexGenObjPlaneT = -1;
    public int locTexGenObjPlaneR = -1;
    public int locTexGenObjPlaneQ = -1;
    public int locTexGenEyePlaneS = -1;
    public int locTexGenEyePlaneT = -1;
    public int locTexGenEyePlaneR = -1;
    public int locTexGenEyePlaneQ = -1;

    // Clip planes
    public int locClipPlanes = -1;

    // Wide line emulation (line quads)
    public int locViewportSize = -1;
    public int locLineWidth = -1;

    // Line stipple (vertex + fragment shader)
    public int locViewport = -1;
    public int locLineStipple = -1;

    // Fragment uniforms
    public final int[] locSampler = { -1, -1, -1, -1 };
    public int locAlphaRef = -1;
    public int locAtlasGutter = -1;
    public final int[] locTexEnvColor = { -1, -1, -1, -1 };
    public int locOverlayColor = -1;
    public int locSecondaryColor = -1;
    public int locFogParams = -1;
    public int locFogColor = -1;
    private final int locPeelDepth;
    private final int locPeelScene;
    private final int locPeelMode;
    private int peelMode = -1;
    private final int locCoverMode;
    private int coverMode = -1;

    Program(int programId, VertexKey vertexKey, FragmentKey fragmentKey) {
        this.programId = programId;
        this.vertexKey = vertexKey;
        this.fragmentKey = fragmentKey;
        resolveLocations();
        locPeelDepth = fragmentKey.depthPeel() ? loc("u_PeelDepth") : -1;
        locPeelScene = fragmentKey.depthPeel() ? loc("u_PeelScene") : -1;
        locPeelMode = fragmentKey.depthPeel() ? loc("u_PeelMode") : -1;
        locCoverMode = fragmentKey.coverageDiscard() ? loc("u_CoverMode") : -1;
    }

    void syncPeelMode(int mode) {
        peelMode = syncMode(locPeelMode, peelMode, mode);
    }

    /** Uploads a mode uniform only on change; returns the mode now in effect. */
    private static int syncMode(int loc, int current, int mode) {
        if (loc == -1 || current == mode) return current;
        EXECUTOR.uniform1i(loc, mode);
        return mode;
    }

    boolean hasCoverMode() {
        return locCoverMode != -1;
    }

    void syncCoverMode(int mode) {
        coverMode = syncMode(locCoverMode, coverMode, mode);
    }

    /** Uniform names in query order; the index of a name is its slot in the resolved array. */
    private static final String[] UNIFORM_NAMES = {
        "u_ModelViewMatrix", "u_ProjectionMatrix", "u_MVPMatrix", "u_NormalMatrix",
        "u_TextureMatrix0", "u_TextureMatrix2", "u_TextureMatrix3", "u_CurrentNormal",
        "u_WeatherParams0", "u_WeatherParams1", "u_WeatherParams2", "u_WeatherParams3",
        "u_CurrentColor", "u_CurrentTexCoord", "u_CurrentTexCoord2", "u_CurrentTexCoord3",
        "u_CurrentLightmapCoord", "u_LightmapTextureMatrix", "u_LightModelAmbient", "u_MaterialEmission",
        "u_MaterialAmbient", "u_MaterialDiffuse", "u_MaterialSpecular", "u_MaterialShininess",
        "u_Light0Ambient", "u_Light0Diffuse", "u_Light0Specular", "u_Light1Ambient",
        "u_Light1Diffuse", "u_Light1Specular", "u_SceneColor", "u_LightProd0Ambient",
        "u_LightProd0Diffuse", "u_LightProd0Specular", "u_LightProd1Ambient", "u_LightProd1Diffuse",
        "u_LightProd1Specular", "u_Light0Position", "u_Light1Position", "u_NormalScale",
        "u_TexGenObjPlaneS", "u_TexGenObjPlaneT", "u_TexGenObjPlaneR", "u_TexGenObjPlaneQ",
        "u_TexGenEyePlaneS", "u_TexGenEyePlaneT", "u_TexGenEyePlaneR", "u_TexGenEyePlaneQ",
        "u_ClipPlane[0]", "u_ViewportSize", "u_LineWidth", "u_Viewport",
        "u_LineStipple", "u_Sampler0", "u_Sampler1", "u_Sampler2",
        "u_Sampler3", "u_AlphaRef", "u_AtlasGutter", "u_TexEnvColor0",
        "u_TexEnvColor1", "u_TexEnvColor2", "u_TexEnvColor3", "u_OverlayColor",
        "u_SecondaryColor", "u_FogParams", "u_FogColor",
    };

    private void resolveLocations() {
        final int[] resolved = new int[UNIFORM_NAMES.length];
        for (int i = 0; i < UNIFORM_NAMES.length; i++) resolved[i] = loc(UNIFORM_NAMES[i]);
        locModelViewMatrix = resolved[0];
        locProjectionMatrix = resolved[1];
        locMVPMatrix = resolved[2];
        locNormalMatrix = resolved[3];
        locTextureMatrix0 = resolved[4];
        locTextureMatrix2 = resolved[5];
        locTextureMatrix3 = resolved[6];
        locCurrentNormal = resolved[7];
        locWeatherParams0 = resolved[8];
        locWeatherParams1 = resolved[9];
        locWeatherParams2 = resolved[10];
        locWeatherParams3 = resolved[11];
        locCurrentColor = resolved[12];
        locCurrentTexCoord = resolved[13];
        locCurrentTexCoord2 = resolved[14];
        locCurrentTexCoord3 = resolved[15];
        locCurrentLightmapCoord = resolved[16];
        locLightmapTextureMatrix = resolved[17];
        locLightModelAmbient = resolved[18];
        locMaterialEmission = resolved[19];
        locMaterialAmbient = resolved[20];
        locMaterialDiffuse = resolved[21];
        locMaterialSpecular = resolved[22];
        locMaterialShininess = resolved[23];
        locLight0Ambient = resolved[24];
        locLight0Diffuse = resolved[25];
        locLight0Specular = resolved[26];
        locLight1Ambient = resolved[27];
        locLight1Diffuse = resolved[28];
        locLight1Specular = resolved[29];
        locSceneColor = resolved[30];
        locLightProd0Ambient = resolved[31];
        locLightProd0Diffuse = resolved[32];
        locLightProd0Specular = resolved[33];
        locLightProd1Ambient = resolved[34];
        locLightProd1Diffuse = resolved[35];
        locLightProd1Specular = resolved[36];
        locLight0Position = resolved[37];
        locLight1Position = resolved[38];
        locNormalScale = resolved[39];
        locTexGenObjPlaneS = resolved[40];
        locTexGenObjPlaneT = resolved[41];
        locTexGenObjPlaneR = resolved[42];
        locTexGenObjPlaneQ = resolved[43];
        locTexGenEyePlaneS = resolved[44];
        locTexGenEyePlaneT = resolved[45];
        locTexGenEyePlaneR = resolved[46];
        locTexGenEyePlaneQ = resolved[47];
        locClipPlanes = resolved[48];
        locViewportSize = resolved[49];
        locLineWidth = resolved[50];
        locViewport = resolved[51];
        locLineStipple = resolved[52];
        System.arraycopy(resolved, 53, locSampler, 0, 4);
        locAlphaRef = resolved[57];
        locAtlasGutter = resolved[58];
        System.arraycopy(resolved, 59, locTexEnvColor, 0, 4);
        locOverlayColor = resolved[63];
        locSecondaryColor = resolved[64];
        locFogParams = resolved[65];
        locFogColor = resolved[66];
    }
    private int loc(String name) {
        return EXECUTOR.getUniformLocation(programId, name);
    }

    ProgramUniformState getUniformState() {
        return uniformState;
    }

    public void destroy() {
        EXECUTOR.deleteProgram(programId);
    }

    /**
     * Compile vertex + fragment shaders, link into a program, and return the FFPProgram.
     */
    static Program create(VertexKey vk, FragmentKey fk, String vertSrc, String fragSrc) {
        if (org.soutalab.facet.core.DebugProps.bool("facet.debug.samplerResolve")) {
            System.out.println("[Facet] FACET_FFP_PROGRAM fkUnits=" + fk.nrEnabledUnits()
                    + " unit0=" + (fk.unitEnabled(0) ? 1 : 0)
                    + " unit1=" + (fk.nrEnabledUnits() > 1 && fk.unitEnabled(1) ? 1 : 0)
                    + " mode1=" + (fk.nrEnabledUnits() > 1 ? fk.unitMode(1) : -1)
                    + " vkLm=" + (vk.lightmapEnabled() ? 1 : 0)
                    + " vkVertLm=" + (vk.hasVertexLightmap() ? 1 : 0)
                    + " fragTex1=" + (fragSrc.contains("tex1Color") ? 1 : 0)
                    + " fragMul1=" + (fragSrc.contains("* tex1Color") ? 1 : 0)
                    + " vertCoord1=" + (vertSrc.contains("v_TexCoord1 =") ? 1 : 0));
        }
        final DirectGlExecutor backend = EXECUTOR;
        final int id = PROGRAM_COUNTER.getAndIncrement();
        final String vkHex = Long.toHexString(vk.pack());

        int shaderCount = 0;
        final int[] shaders = new int[2];
        int program = 0;
        try {
            shaders[shaderCount++] = compileShader(GL20.GL_VERTEX_SHADER, vertSrc, "ffp_v_" + vkHex);
            shaders[shaderCount++] = compileShader(GL20.GL_FRAGMENT_SHADER, fragSrc, "ffp_f_" + id);

            program = backend.createProgram();
            for (int i = 0; i < shaderCount; i++) backend.attachShader(program, shaders[i]);
            backend.linkProgram(program);

            final String log = backend.getProgramInfoLog(program, backend.getProgrami(program, GL20.GL_INFO_LOG_LENGTH));
            if (!log.isEmpty()) {
                GLStateManager.LOGGER.warn("FFP program link log (vk=0x{}, fk={}): {}", vkHex, fk, log);
            }

            if (backend.getProgrami(program, GL20.GL_LINK_STATUS) != GL11.GL_TRUE) {
                throw new RuntimeException("FFP shader link failed (vk=0x" + vkHex + ", fk=" + fk + "): " + log);
            }

            final String debugName = "FFP(v=0x" + vkHex + ",f=" + id + ")";
            GLDebug.nameObject(KHRDebug.GL_PROGRAM, program, debugName);

            // Detach and delete individual shaders — they're linked into the program
            for (int i = 0; i < shaderCount; i++) {
                backend.detachShader(program, shaders[i]);
                backend.deleteShader(shaders[i]);
            }
            shaderCount = 0;

            final Program ffpProgram = new Program(program, vk, fk);

            final int previousProgram = GLStateManager.getActiveProgram();
            backend.useProgram(program);
            for (int i = 0; i < 4; i++) {
                if (ffpProgram.locSampler[i] != -1) backend.uniform1i(ffpProgram.locSampler[i], i);
            }
            uniform1iIfPresent(backend, ffpProgram.locPeelDepth, DepthPeel.TEXTURE_UNIT);
            uniform1iIfPresent(backend, ffpProgram.locPeelScene, DepthPeel.SCENE_TEXTURE_UNIT);
            backend.useProgram(previousProgram);

            return ffpProgram;
        } catch (RuntimeException e) {
            if (program != 0) backend.deleteProgram(program);
            for (int i = 0; i < shaderCount; i++) backend.deleteShader(shaders[i]);
            throw e;
        }
    }

    private static void uniform1iIfPresent(DirectGlExecutor backend, int loc, int value) {
        if (loc != -1) backend.uniform1i(loc, value);
    }

    private static int compileShader(int type, String src, String name) {
        final DirectGlExecutor backend = EXECUTOR;
        final int shader = backend.createShader(type);
        backend.shaderSource(shader, src);
        backend.compileShader(shader);

        final String typeName = switch (type) {
            case GL20.GL_VERTEX_SHADER -> "vertex";
            case GL20.GL_FRAGMENT_SHADER -> "fragment";
            case GL32.GL_GEOMETRY_SHADER -> "geometry";
            case GL40.GL_TESS_CONTROL_SHADER -> "tess_control";
            case GL40.GL_TESS_EVALUATION_SHADER -> "tess_evaluation";
            case GL43.GL_COMPUTE_SHADER -> "compute";
            default -> "unknown(0x" + Integer.toHexString(type) + ")";
        };
        GLDebug.nameObject(KHRDebug.GL_SHADER, shader, name + "(" + typeName + ")");

        final String log = backend.getShaderInfoLog(shader, backend.getShaderi(shader, GL20.GL_INFO_LOG_LENGTH));
        if (!log.isEmpty()) {
            GLStateManager.LOGGER.warn("FFP {} shader compilation log for {}: {}", typeName, name, log);
        }

        final int result = backend.getShaderi(shader, GL20.GL_COMPILE_STATUS);
        if (result != GL11.GL_TRUE) {
            GLStateManager.LOGGER.error("FFP {} shader source:\n{}", typeName, src);
            backend.deleteShader(shader);
            throw new RuntimeException("FFP " + typeName + " shader compilation failed for " + name + ": " + log);
        }

        return shader;
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public int getProgramId() { return programId; }
    public VertexKey getVertexKey() { return vertexKey; }
    public FragmentKey getFragmentKey() { return fragmentKey; }
}
