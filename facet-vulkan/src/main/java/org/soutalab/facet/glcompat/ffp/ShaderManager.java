package org.soutalab.facet.glcompat.ffp;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFlags;
import org.soutalab.facet.glcompat.gtnh.client.renderer.vertex.VertexFormat;
import org.soutalab.facet.core.DebugProps;
import org.soutalab.facet.glcompat.CompatUniformManager;
import org.soutalab.facet.glcompat.CoverageDiscard;
import org.soutalab.facet.glcompat.DepthPeel;
import org.soutalab.facet.glcompat.GLSMTextureLifetime;
import org.soutalab.facet.glcompat.GLStateManager;
import org.soutalab.facet.glcompat.QuadConverter;
import org.soutalab.facet.glcompat.RenderSystem;
import org.soutalab.facet.glcompat.debug.DrawDiagnostics;
import org.soutalab.facet.glcompat.debug.PerfSampler;
import org.soutalab.facet.glcompat.hooks.DeferredBlendHandler;
import org.soutalab.facet.glcompat.hooks.GLSMHooks;
import org.soutalab.facet.glcompat.hooks.GLSMInitConfig;
import org.soutalab.facet.glcompat.stacks.StackIdAllocator;
import org.soutalab.facet.glcompat.stacks.Vec3fStack;
import org.soutalab.facet.glcompat.stacks.Vec4fStack;
import org.soutalab.facet.glcompat.streaming.TessellatorStreamingDrawer;
import org.joml.Vector3f;
import org.joml.Vector4f;
import org.lwjgl.opengl.GL20;

import java.nio.file.Paths;
import java.util.Arrays;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;

public final class ShaderManager {

    private ShaderCache cache = new ShaderCache();
    private final Uniforms uniforms = new Uniforms();

    private boolean active;
    private Program currentProgram;
    private long currentVertexKeyPacked = Long.MIN_VALUE;
    private final long[] currentFKScratch = new long[FragmentKey.MAX_UNITS];
    private final long[] currentFKPacked = new long[FragmentKey.MAX_UNITS];
    private int currentFKLen;

    public final Vector3f currentNormal = new Vector3f(0.0f, 0.0f, 1.0f);
    public final Vector4f[] currentTexCoords = {
        new Vector4f(0.0f, 0.0f, 0.0f, 1.0f),
        new Vector4f(0.0f, 0.0f, 0.0f, 1.0f),
        new Vector4f(0.0f, 0.0f, 0.0f, 1.0f),
        new Vector4f(0.0f, 0.0f, 0.0f, 1.0f),
    };
    public final Vec3fStack normalStack = new Vec3fStack(currentNormal, StackIdAllocator.nextId());
    public final Vec4fStack texCoordStack = new Vec4fStack(currentTexCoords[0], StackIdAllocator.nextId());
    public int normalGeneration;
    public int texCoordGeneration;

    private static boolean enabled;
    private static boolean vertexFormatOverrideRegistered;

    public ShaderManager() {
        configureCacheDump();
    }

    private void configureCacheDump() {
        // Resolve through DebugProps directly, not through
        // CompatShaderTransformer.dumpShaders: loading that class pulls in
        // its ANTLR-based shader parser, which is absent on the forge122
        // test classpath, so routing this constructor through it made every
        // GL-context test fail with NoClassDefFoundError
        // (org/antlr/v4/runtime/tree/ParseTree). The grammar is the same
        // one seam (DebugProps) either way.
        if (DebugProps.parse(System.getProperty("angelica.dumpShaders"), false)) {
            cache.setDumpDir(Paths.get("ffp_shaders"));
        }
    }

    public static ShaderManager getInstance() {
        return GLStateManager.getFfp();
    }

    public static Vec3fStack getNormalStack() {
        return getInstance().normalStack;
    }

    public static Vec4fStack getTexCoordStack() {
        return getInstance().texCoordStack;
    }

    public static synchronized void enable() {
        warmUp();
        enabled = true;
        if (!vertexFormatOverrideRegistered) {
            VertexFormat.registerSetupBufferStateOverride((format, offset) -> {
                GLStateManager.getVaoManager().setFormatVertexFlags(format.getVertexFlags());
                return false;
            });
            vertexFormatOverrideRegistered = true;
        }
        GLStateManager.LOGGER.info("FFP shader emulation enabled");
    }

    private static void warmUp() {
        try {
            final long[] fkScratch = new long[FragmentKey.MAX_UNITS];
            final int fkLen = FragmentKey.packFromState(fkScratch);
            final int fragMask = FragmentKey.unitMaskFromPacked(fkScratch, fkLen);
            final long vkPacked = VertexKey.packFromState(true, true, true, true, fragMask);
            final VertexKey vk = VertexKey.fromPacked(vkPacked);
            VertexShaderGenerator.generate(vk);
            FragmentShaderGenerator.generate(FragmentKey.fromPacked(fkScratch, fkLen));
            final Class<?>[] touched = { Program.class, ShaderCache.class, TessellatorStreamingDrawer.class, QuadConverter.class };
            for (Class<?> c : touched) c.getName();
        } catch (Throwable t) {
            GLStateManager.LOGGER.warn("FFP warmup failed; draw-path classes will resolve lazily", t);
        }
    }

    public static void disable() {
        enabled = false;
    }

    public synchronized void activate() {
        if (active) return;
        active = true;
        final int vertexFlags = GLStateManager.getVaoManager().getVertexFlags();
        updateVariant(
            (vertexFlags & VertexFlags.COLOR_BIT) != 0,
            (vertexFlags & VertexFlags.NORMAL_BIT) != 0,
            (vertexFlags & VertexFlags.TEXTURE_BIT) != 0,
            (vertexFlags & VertexFlags.BRIGHTNESS_BIT) != 0
        );
        uploadUniforms();
    }

    public synchronized void deactivate() {
        active = false;
    }

    // FACET_FFP_LIGHTMAP: the unit-1 state a brightness-less FFP draw is about to shade
    // under, printed only when the signature changes (item 29(b) re-separation: the hand
    // pin's pair reaches the replay residual - FACET_DLREC_BRIGHT reads (0,240) by night
    // and by day - yet the gun texel does not move, so the seat is downstream of the pin:
    // unit 1 disabled or unbound at the draw, a combine whose constant alpha zeroes the
    // light-map term, a texture matrix that does not map the pair onto the 16x16, or the
    // light-map content itself. This one line separates the first four from the last.
    private static String ffpLightmapLastSignature;
    private static int ffpLightmapPrints;
    private static final int FFP_LIGHTMAP_PRINT_LIMIT = 256;

    private static void noteFfpLightmapState() {
        if (ffpLightmapPrints >= FFP_LIGHTMAP_PRINT_LIMIT) return;
        try {
            final var textures = GLStateManager.getTextures();
            final boolean enabled = textures.getTextureUnitStates(1).isEnabled();
            final int binding = textures.getTextureUnitBindings(1).getBinding();
            final var env = textures.getTexEnvState(1);
            final var matrix = textures.getTextureUnitMatrix(1);
            // q-1142: the GLSM enable above does not prove the selected variant
            // carries a unit-1 term (FragmentKey packs enable+binding at selection),
            // nor that its lightmap-matrix uniform location resolved. The program
            // named here is the previous draw's variant - this census runs before
            // the variant commit - which is the gun's own variant on its repeats.
            final Program program = getInstance().currentProgram;
            String variant = "none";
            if (program != null) {
                // The uniform block's actual contents for the two lightmap inputs:
                // GLSM state being right does not prove the upload landed (the
                // generation guard can keep a stale identity in the block).
                java.nio.FloatBuffer buf = java.nio.FloatBuffer.allocate(16);
                EXECUTOR.getUniformfv(program.getProgramId(), program.locLightmapTextureMatrix, buf);
                float upM00 = buf.get(0);
                float upM11 = buf.get(5);
                float upM30 = buf.get(12);
                float upM31 = buf.get(13);
                buf.clear();
                EXECUTOR.getUniformfv(program.getProgramId(), program.locCurrentLightmapCoord, buf);
                variant = "fkUnit1=" + (program.getFragmentKey().unitEnabled(1) ? 1 : 0)
                        + " vkLightmap=" + (program.getVertexKey().lightmapEnabled() ? 1 : 0)
                        + " locLmMat=" + program.locLightmapTextureMatrix
                        + " locCoord=" + program.locCurrentLightmapCoord
                        + " locSampler1=" + program.locSampler[1]
                        + " upMat=" + upM00 + "," + upM11 + "," + upM30 + "," + upM31
                        + " upCoord=" + buf.get(0) + "," + buf.get(1);
            }
            final String signature = "enabled=" + (enabled ? 1 : 0)
                    + " bracket=" + (org.soutalab.facet.vulkan.lane2.Lane2StateMirror.current().lightmapUnitEnabled() ? 1 : 0)
                    + " hand=" + (org.soutalab.facet.vulkan.FramePassTimings.handSectionActive() ? 1 : 0)
                    + " binding=" + binding
                    + " " + variant
                    + " envMode=" + env.mode
                    + " combineRgb=" + env.combineRgb
                    + " envColorA=" + env.envColorA
                    + " coord=" + org.soutalab.facet.glcompat.hooks.GLSMConfig.getLastBrightnessX()
                    + "," + org.soutalab.facet.glcompat.hooks.GLSMConfig.getLastBrightnessY()
                    + " mat=" + matrix.m00() + "," + matrix.m11() + "," + matrix.m30() + "," + matrix.m31();
            if (!signature.equals(ffpLightmapLastSignature)) {
                ffpLightmapLastSignature = signature;
                ffpLightmapPrints++;
                System.out.println("[Facet] FACET_FFP_LIGHTMAP " + signature);
            }
        } catch (RuntimeException | LinkageError ignored) {
            // An instrument must never break the draw it observes.
        }
    }

    public void preDraw(boolean hasColor, boolean hasNormal, boolean hasTexCoord, boolean hasLightmap) {
        if (RenderSystem.isClipDistanceEmulated()) GLSMHooks.resolvePendingProgram();
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.FFP_PREDRAW) : 0L;
        GLStateManager.flushDeferredVertexAttribs();
        if (!hasLightmap) {
            noteFfpLightmapState();
        }
        GLStateManager.flushEntityIds(GLStateManager.ctx());
        final DeferredBlendHandler bh = GLSMHooks.blendHandler;
        if (bh != null) bh.flushDeferredBlend();

        if (!active) {
            if (enabled) {
                final int currentProgramId = GLStateManager.getActiveProgram();
                if (currentProgramId != 0) {
                    CompatUniformManager.onUseProgram(currentProgramId);
                    notifyDrawObserver(hasColor, hasNormal, hasTexCoord, hasLightmap);
                    if (perfDebugEnabled) PerfSampler.end(PerfSampler.Stage.FFP_PREDRAW, perfStart);
                    return;
                }
                active = true;
            } else {
                notifyDrawObserver(hasColor, hasNormal, hasTexCoord, hasLightmap);
                if (perfDebugEnabled) PerfSampler.end(PerfSampler.Stage.FFP_PREDRAW, perfStart);
                return;
            }
        }

        // The custom-program check the !active branch above already makes, on the active
        // path too: while a program the game bound itself is the tracked active program,
        // the draw belongs to that program, not to the FFP variant. Without this check a
        // variant change committed the FFP program over a custom program's own draw; the
        // !active branch routed the same draw to the compat uniform manager instead.
        final int boundProgramId = GLStateManager.getActiveProgram();
        if (boundProgramId != 0
                && (currentProgram == null || boundProgramId != currentProgram.getProgramId())) {
            CompatUniformManager.onUseProgram(boundProgramId);
            notifyDrawObserver(hasColor, hasNormal, hasTexCoord, hasLightmap);
            if (perfDebugEnabled) PerfSampler.end(PerfSampler.Stage.FFP_PREDRAW, perfStart);
            return;
        }

        // Item 29(b): the lightmap bracket's enable/disable travels the manager route
        // (EntityRenderer.enableLightmap -> backend flag), never the GLSM face, so a
        // draw inside an excursion entered before the bracket opened read unit 1 as
        // disabled and the variant was built without a lightmap sampler - the hand gun
        // shaded full-bright at night. Sync the gate's unit-1 enable from the bracket
        // flag at variant selection, the last seat before the key packs it.
        GLStateManager.getTextures().getTextureUnitStates(1).setEnabled(
                org.soutalab.facet.vulkan.lane2.Lane2StateMirror.current().lightmapUnitEnabled()
                        || org.soutalab.facet.vulkan.FramePassTimings.handSectionActive());
        final int fkLen = FragmentKey.packFromState(currentFKScratch);
        final int fragUnitMask = FragmentKey.unitMaskFromPacked(currentFKScratch, fkLen);
        final long vkPacked = VertexKey.packFromState(hasColor, hasNormal, hasTexCoord, hasLightmap, fragUnitMask);
        if (!isCurrentVariant(currentVertexKeyPacked, currentFKPacked, currentFKLen, vkPacked, currentFKScratch, fkLen)) {
            commitVariant(vkPacked, fkLen);
        } else if (currentProgram != null && EXECUTOR.currentProgram() != currentProgram.getProgramId()) {
            // The variant is unchanged, but the runtime store no longer names this FFP
            // program: a game-side glUseProgram (a custom program bind, or the
            // glUseProgram(0) that follows one) rewrote the store's current program, and
            // nothing on this path re-issued ours - the draw assembler then resolved the
            // foreign (or zero) program and dropped the draw at its head gate. Re-issue
            // only on this mismatch, the shape updateVariant's else branch already has;
            // an unchanged variant over an intact store issues nothing.
            EXECUTOR.useProgram(currentProgram.getProgramId());
        }
        uploadUniforms();
        notifyDrawObserver(hasColor, hasNormal, hasTexCoord, hasLightmap);
        if (perfDebugEnabled) PerfSampler.end(PerfSampler.Stage.FFP_PREDRAW, perfStart);
    }

    private static void notifyDrawObserver(boolean hasColor, boolean hasNormal, boolean hasTexCoord, boolean hasLightmap) {
        final var observer = GLSMHooks.drawCallObserver;
        if (observer == null) return;
        int vertexFlags = 0;
        if (hasColor) vertexFlags |= VertexFlags.COLOR_BIT;
        if (hasNormal) vertexFlags |= VertexFlags.NORMAL_BIT;
        if (hasTexCoord) vertexFlags |= VertexFlags.TEXTURE_BIT;
        if (hasLightmap) vertexFlags |= VertexFlags.BRIGHTNESS_BIT;
        observer.beforeDraw(vertexFlags);
    }

    /** @return whether the bound FFP program samples its atlas a whole texel at a time */
    boolean isTextureSupersampling() {
        return currentProgram != null && currentProgram.getFragmentKey().textureSupersamplingSamples() > 1;
    }

    public synchronized void preDraw(int vertexFlags) {
        setCurrentVertexFlags(vertexFlags);
        DrawDiagnostics.logFfpPreDraw(vertexFlags);
        preDraw(
            (vertexFlags & VertexFlags.COLOR_BIT) != 0,
            (vertexFlags & VertexFlags.NORMAL_BIT) != 0,
            (vertexFlags & VertexFlags.TEXTURE_BIT) != 0,
            (vertexFlags & VertexFlags.BRIGHTNESS_BIT) != 0
        );
    }

    public void preDraw() {
        preDraw(GLStateManager.getVaoManager().currentClientArrayVertexFlags());
    }

    private void updateVariant(boolean hasColor, boolean hasNormal, boolean hasTexCoord, boolean hasLightmap) {
        final int fkLen = FragmentKey.packFromState(currentFKScratch);
        final int fragUnitMask = FragmentKey.unitMaskFromPacked(currentFKScratch, fkLen);
        final long vkPacked = VertexKey.packFromState(hasColor, hasNormal, hasTexCoord, hasLightmap, fragUnitMask);
        final boolean variantChanged = currentProgram == null
            || !isCurrentVariant(currentVertexKeyPacked, currentFKPacked, currentFKLen, vkPacked, currentFKScratch, fkLen);
        if (variantChanged) {
            commitVariant(vkPacked, fkLen);
        } else {
            EXECUTOR.useProgram(currentProgram.getProgramId());
        }
    }

    static boolean isCurrentVariant(
        long currentVertexKey,
        long[] currentFragmentKey,
        int currentFragmentKeyLength,
        long candidateVertexKey,
        long[] candidateFragmentKey,
        int candidateFragmentKeyLength
    ) {
        return currentVertexKey == candidateVertexKey
            && Arrays.equals(
                currentFragmentKey,
                0,
                currentFragmentKeyLength,
                candidateFragmentKey,
                0,
                candidateFragmentKeyLength
            );
    }

    private void commitVariant(long vkPacked, int fkLen) {
        // The candidate key travels in the scratch array; the committed key
        // state below is only overwritten once the program actually exists.
        // The previous shape committed the key state before creating: a failed
        // create left the manager reporting an unbuilt variant as current
        // while the old program stayed bound, and the next preDraw never
        // retried the variant.
        final Program program = cache.getOrCreate(vkPacked, currentFKScratch, fkLen);
        currentVertexKeyPacked = vkPacked;
        System.arraycopy(currentFKScratch, 0, currentFKPacked, 0, fkLen);
        currentFKLen = fkLen;
        currentProgram = program;
        EXECUTOR.useProgram(currentProgram.getProgramId());
    }

    private void uploadUniforms() {
        if (currentProgram == null) return;
        final boolean perfDebugEnabled = PerfSampler.isEnabled();
        final long perfStart = perfDebugEnabled ? PerfSampler.begin(PerfSampler.Stage.FFP_UNIFORMS) : 0L;
        uniforms.upload(currentProgram);
        if (currentProgram.getFragmentKey().depthPeel()) currentProgram.syncPeelMode(DepthPeel.shaderMode());
        if (currentProgram.hasCoverMode()) {
            currentProgram.syncCoverMode(CoverageDiscard.drawMode());
        }
        if (perfDebugEnabled) PerfSampler.end(PerfSampler.Stage.FFP_UNIFORMS, perfStart);
    }

    /** Applies coverage discard to an immediate depth echo. The native draw must preserve the bound program. */
    public void withDepthEchoCoverage(Runnable draw) {
        final Program program = currentProgram;
        if (!active || program == null || !program.hasCoverMode() || EXECUTOR.isSDLGPU()
            || EXECUTOR.getInteger(GL20.GL_CURRENT_PROGRAM) != program.getProgramId()) {
            draw.run();
            return;
        }

        try {
            program.syncCoverMode(CoverageDiscard.mode());
            draw.run();
        } finally {
            program.syncCoverMode(CoverageDiscard.drawMode());
        }
    }

    public static Vector3f getCurrentNormal() {
        return getInstance().currentNormal;
    }

    public static Vector4f getCurrentTexCoord() {
        return getInstance().currentTexCoords[0];
    }

    public static Vector4f getCurrentTexCoord(int unit) {
        return getInstance().currentTexCoords[unit];
    }

    public static void setCurrentNormal(float x, float y, float z) {
        GLStateManager.recordExitNormal();
        final ShaderManager ffp = getInstance();
        ffp.normalStack.beforeModify();
        ffp.currentNormal.set(x, y, z);
        ffp.normalGeneration++;
    }

    public static void setCurrentTexCoord(float s, float t, float r, float q) {
        GLStateManager.recordExitTexCoord(0);
        final ShaderManager ffp = getInstance();
        ffp.texCoordStack.beforeModify();
        ffp.currentTexCoords[0].set(s, t, r, q);
        ffp.texCoordGeneration++;
    }

    public static void setCurrentTexCoord(int unit, float s, float t, float r, float q) {
        GLStateManager.recordExitTexCoord(unit);
        final ShaderManager ffp = getInstance();
        if (unit == 0) ffp.texCoordStack.beforeModify();
        ffp.currentTexCoords[unit].set(s, t, r, q);
        ffp.texCoordGeneration++;
    }

    public static int getNormalGeneration() {
        return getInstance().normalGeneration;
    }

    public static int getTexCoordGeneration() {
        return getInstance().texCoordGeneration;
    }

    public static void bumpNormalGeneration() {
        getInstance().normalGeneration++;
    }

    public static void bumpTexCoordGeneration() {
        getInstance().texCoordGeneration++;
    }

    public void enableClientVertexFlag(int flag) {
        GLStateManager.getVaoManager().enableClientVertexFlag(flag);
    }

    public void disableClientVertexFlag(int flag) {
        GLStateManager.getVaoManager().disableClientVertexFlag(flag);
    }

    public void clearClientVertexFlags() {
        GLStateManager.getVaoManager().setVertexFlags(0);
    }

    public int getCurrentVertexFlags() {
        return GLStateManager.getVaoManager().getVertexFlags();
    }

    public void setCurrentVertexFlags(int flags) {
        GLStateManager.getVaoManager().setVertexFlags(flags);
    }

    public void invalidateProgram() {
        currentProgram = null;
        currentVertexKeyPacked = Long.MIN_VALUE;
        currentFKLen = 0;
    }

    public void resetForContextMigration() {
        cache = new ShaderCache();
        configureCacheDump();
        invalidateProgram();
    }

    /**
     * Advances the frame clocks the FFP layer keeps. Run once per rendered frame, after its draws.
     */
    public static void endFrame() {
        FfpExtendedAttribs.endFrame();
        FfpMatrixDump.noteFrameEnd();
        // The deferred texture release clock advances here (#3472): this method is the
        // production frame boundary (EntityRendererMixin calls it once per rendered frame,
        // after the frame's draws, on the render thread with the GL context current), which
        // is the point where the release pass's bind through the executor is safe. Without
        // this call the pass never runs and deleted texture storage is held until the next
        // glGenTextures flush.
        GLSMTextureLifetime.onFrameEnd();
    }

    public void destroy() {
        cache.destroy();
        uniforms.destroy();
        FfpExtendedAttribs.reset();
        final GLSMInitConfig config = GLStateManager.getInitConfig();
        if (config != null && config.getStreamingDrawerDestroy() != null) config.getStreamingDrawerDestroy().run();
        QuadConverter.destroy();
        active = false;
        currentProgram = null;
    }

    public String getDebugInfo() {
        return String.format(
            "FFP: %d programs (%d vert, %d frag variants)",
            cache.getProgramCount(), cache.getVertexVariantCount(), cache.getFragmentVariantCount());
    }

    // -- explicit accessors (delomboked during the S4 native conversion) --
    public boolean isActive() { return active; }
    public static boolean isEnabled() { return enabled; }
}
