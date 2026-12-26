package org.soutalab.facet.forge.mixin.core;

import java.nio.FloatBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.shader.Shader;
import net.minecraft.client.shader.ShaderGroup;
import net.minecraft.client.shader.ShaderManager;
import net.minecraft.client.shader.ShaderUniform;
import org.soutalab.facet.vulkan.FacetBackend;
import org.soutalab.facet.vulkan.FacetBackends;
import org.soutalab.facet.vulkan.FrameCoordinator;
import org.soutalab.facet.vulkan.VanillaPostPassSpec;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Sends the vanilla post-process chain to the native executor instead of drawing it through GL,
 * under the two-category contract of the G2-26 ruling (section 5.3).
 * <p>
 * {@code ShaderGroup.render} is a list of fullscreen passes over the group's framebuffers. Each pass is collected
 * with its live uniform values and the whole chain runs natively inside a GL-to-Vulkan handoff, ordered exactly
 * where the GL chain ran - after the world, before the HUD.
 * <p>
 * <b>Category A - a bundled vanilla chain</b> (the group's main framebuffer is the game's own and every program
 * belongs to the bundled set): the chain runs through {@link FrameCoordinator#runVanillaPostChain} and the GL
 * original is cancelled <em>whether the run succeeds or not</em> - on the GL-less path a silent fallback would
 * draw nothing and say nothing. A refusal (preflight, or a pass this boundary could not describe) draws nothing,
 * is counted on the executor's census, and is named by a {@code FACET_CHAIN_SKIP} line.
 * <p>
 * <b>Category B - anything else</b> (a group built around a framebuffer that is not the game's own, or a chain
 * containing a program outside the bundled set): the hook does not intercept at all. The original runs and the
 * mod's GL calls are handled by the regular Lane 3 path; the boundary is applicability, not a loss, so no
 * refusal counter moves.
 * <p>
 * The group's main framebuffer is the game's own for every reachable vanilla chain, the entity-outline group
 * included: its silhouette does not live in the group's main but in a <em>named target</em> the game fills itself -
 * {@code RenderGlobal.entityOutlineFramebuffer}, the outline group's {@code final} target - and the chain both reads
 * that target first and writes it last. The framebuffer a chain reads is therefore what this hook reports: when it
 * is not the game's own framebuffer it is an image the renderer already keeps under that framebuffer's identity
 * (the silhouette was drawn into it while the game had that framebuffer bound), so its identity, the GL colour
 * texture behind it and its size go to the backend, which adopts that image for the chain and publishes it under
 * the texture name the game's own composite binds. Reporting it here, at the moment the chain is about to run, is
 * what lets the chain sample and write the silhouette instead of an empty chain target - and what keeps the
 * silhouette off the scene it used to be painted flat onto.
 */
@Mixin(ShaderGroup.class)
public abstract class ShaderGroupMixin {

    @Shadow
    private List<Shader> listShaders;

    @Shadow
    private float time;

    @Shadow
    private float lastStamp;

    @Shadow
    private net.minecraft.client.shader.Framebuffer mainFramebuffer;

    @Inject(method = "render", at = @At("HEAD"), cancellable = true, require = 0)
    private void facet$renderChainNatively(float partialTicks, CallbackInfo info) {
        Minecraft minecraft = Minecraft.getMinecraft();
        boolean mainIsGame = this.mainFramebuffer == minecraft.getFramebuffer();
        FacetBackend current = FacetBackends.current();
        if (!(current instanceof org.soutalab.facet.vulkan.VulkanBackendAdapter backend)) {
            facet$skip("unavailable");
            return;
        }
        if (!mainIsGame) {
            // Category B: a group built around a different framebuffer (vanilla builds none - ShaderGroup
            // is constructed with Minecraft.getFramebuffer() - but a mod can) is not intercepted; its
            // "main" passes would sample and write the wrong image if the executor adopted them, and its
            // own GL calls belong to Lane 3. The audit's N04 rule in its ruling form: applicability is a
            // boundary, not a refusal, so nothing is counted here.
            facet$skip("main-not-game");
            return;
        }
        FrameCoordinator coordinator = backend.facet$frameCoordinator();
        // The framebuffer the chain reads first - its entry point. For every chain that starts from the game's main
        // image this is the game framebuffer itself; for the entity-outline group it is the outline target the game
        // filled with the silhouette, which the chain also writes last. That framebuffer is the game's own buffer for
        // the composite: the name it binds is read from here, so this is where the associations the executor needs
        // come from.
        net.minecraft.client.shader.Framebuffer chainInput = facet$chainInput();
        boolean inputIsGame = chainInput == null || chainInput == minecraft.getFramebuffer();
        if (!inputIsGame && chainInput.framebufferTexture <= 0) {
            // An input the game filled without a colour texture cannot be supplied natively. The chain is
            // a category-A target (its main is the game's own), so the refusal is counted and the GL
            // original is still cancelled - it could only draw from the same unsuppliable input.
            coordinator.refuseVanillaPostChain("input-without-texture");
            facet$skip("input-without-texture");
            info.cancel();
            return;
        }
        int inputIdentity = 0;
        int inputTexture = 0;
        int inputW = 0;
        int inputH = 0;
        if (!inputIsGame) {
            // The image under this identity is the one the renderer kept when the game drew the silhouette into it,
            // and the GL name is what the game binds again to composite the finished outline. Both are reported
            // before the passes are collected, because they say where the input lives even when the chain itself
            // turns out not to be a native target - and because the bind hook's own report is a bind-time
            // association this one refreshes at the moment of use.
            inputIdentity = System.identityHashCode(chainInput);
            inputTexture = chainInput.framebufferTexture;
            inputW = chainInput.framebufferTextureWidth;
            inputH = chainInput.framebufferTextureHeight;
            backend.bindFramebufferColorTexture(inputIdentity, inputTexture, inputW, inputH);
        }

        // The time accumulation is the group's own; the mixin cannot call the original when it cancels,
        // so it keeps the contract itself. Doing it here is safe for the paths that do not cancel either:
        // the accumulation sets lastStamp to this call's partialTicks, so an original that still runs
        // afterwards adds exactly zero.
        facet$accumulateTime(partialTicks);
        float passTime = this.time / 20.0F;

        List<VanillaPostPassSpec> passes = new ArrayList<>(this.listShaders.size());
        for (int i = 0; i < this.listShaders.size(); i++) {
            boolean first = i == 0 && !inputIsGame;
            VanillaPostPassSpec pass = collect(this.listShaders.get(i), passTime, minecraft, this.mainFramebuffer,
                    first ? inputTexture : 0, first ? inputIdentity : 0, first ? inputW : 0, first ? inputH : 0);
            if (pass == null) {
                // A pass that cannot be described natively refuses the whole group - partial chains are
                // not a mode the GL and native outputs can be compared on. Category A: counted, cancelled.
                coordinator.refuseVanillaPostChain("pass-not-collected");
                facet$skip("pass-not-collected");
                info.cancel();
                return;
            }
            passes.add(pass);
        }
        if (passes.isEmpty()) {
            return;
        }
        if (!FrameCoordinator.isBundledVanillaPostChain(passes)) {
            // Category B: a program outside the bundled set. Not intercepted, not counted - the
            // original runs and its GL is Lane 3's ordinary work.
            facet$noteChainPrograms(passes, mainIsGame);
            facet$skip("non-vanilla-program");
            return;
        }
        // The chain's input image has to hold the geometry the game just drew into it before the first pass
        // samples it. The model path coalesces its own flushes to one per target change, so the silhouette batches
        // that arrived after that first flush are still queued here - and the bind below is the only other flush,
        // which makes the outcome depend on a bind that exists for another reason. This asks for the flush
        // explicitly, while the chain's own framebuffer is still the current target and before main is bound.
        try {
            backend.facet$flushPendingForChainInput();
        } catch (RuntimeException | LinkageError error) {
            // An ordering hint must never stop the chain from running - but a flush that
            // fails here leaves the pending geometry unsubmitted at the moment the chain
            // reads the frame, so the failure is counted and printed by the backend
            // instead of swallowed whole (drawpath audit DP-32).
            backend.facet$noteChainInputFlushFailure(error);
        }
        // The handoff validates the bound framebuffer, and under adoption the game framebuffer's binding is the
        // shared one - exactly what a mid-frame acquire needs to see. The bind is also what flushes the batches
        // the game left pending for the framebuffer the chain is about to read: for the outline group those are
        // the silhouette draws, and they must have reached the image before the first pass samples it.
        minecraft.getFramebuffer().bindFramebuffer(true);
        FrameCoordinator.VanillaPostOutcome outcome = coordinator.runVanillaPostChain(passes);
        if (outcome != FrameCoordinator.VanillaPostOutcome.EXECUTED) {
            String reason = coordinator.lastVanillaPostRefusalReason();
            facet$skip(reason != null ? reason : outcome.name().toLowerCase(java.util.Locale.ROOT));
        }
        // Category A cancels the GL original whether the chain ran or was refused (ruling 5.3).
        info.cancel();
    }

    /** The group's own time accumulation, kept by this hook whenever it cancels the original render. */
    private void facet$accumulateTime(float partialTicks) {
        if (partialTicks < this.lastStamp) {
            this.time += 1.0F - this.lastStamp;
            this.time += partialTicks;
        } else {
            this.time += partialTicks - this.lastStamp;
        }
        for (this.lastStamp = partialTicks; this.time > 20.0F; this.time -= 20.0F) {
            ;
        }
    }

    /**
     * A chain left to GL draws nothing on the GL-less path, so each way out is named, once per reason (a chain a mod
     * keeps on screen comes through here every frame): the outline group ran once and never again in leg postshader4-glow-amd-1 with no line saying why.
     */
    private static void facet$skip(String reason) {
        org.soutalab.facet.vulkan.FacetLogLimiter.emitDistinct("[Facet] FACET_CHAIN_SKIP reason=" + reason);
    }

    /** Program-set signatures already printed by the K36 instrument, deduped process-wide. */
    private static final java.util.Set<String> FACET$CHAIN_PROGRAMS_SEEN =
            java.util.Collections.synchronizedSet(new java.util.HashSet<>());

    /**
     * #1494 PREREG-K36 instrument: at the non-vanilla-program gate only, print the group's
     * program set once per distinct signature (not per frame), naming each pass's program and
     * whether it is in the bundled set. No behaviour change: the group still runs its GL
     * original exactly as before.
     */
    private void facet$noteChainPrograms(List<VanillaPostPassSpec> passes, boolean mainIsGame) {
        String signature = FrameCoordinator.chainProgramsSignature(passes);
        if (FACET$CHAIN_PROGRAMS_SEEN.add(signature)) {
            System.out.println("[Facet] FACET_CHAIN_PROGRAMS group=" + System.identityHashCode(this)
                    + " mainIsGame=" + mainIsGame + " passes=[" + signature + "]");
        }
    }

    /** {@return the framebuffer the chain's first pass reads}, or null when the group has no pass at all. */
    private net.minecraft.client.shader.Framebuffer facet$chainInput() {
        return this.listShaders.isEmpty() ? null : this.listShaders.get(0).framebufferIn;
    }

    private static VanillaPostPassSpec collect(Shader shader, float passTime, Minecraft minecraft,
            net.minecraft.client.shader.Framebuffer groupMain,
            int groupMainTextureId, int groupMainFbId, int groupMainW, int groupMainH) {
        try {
            ShaderManager manager = shader.getShaderManager();
            net.minecraft.client.shader.Framebuffer in = shader.framebufferIn;
            net.minecraft.client.shader.Framebuffer out = shader.framebufferOut;
            // The dynamic uniforms Shader.render would set. ProjMat was installed at createBindFramebuffers, and
            // the chain's own uniform values came with the pass JSON - both already sit in the uniform objects.
            manager.getShaderUniformOrDefault("ProjMat").set(((ShaderAccessor) shader).facet$projectionMatrix());
            manager.getShaderUniformOrDefault("InSize").set(
                    (float) in.framebufferTextureWidth, (float) in.framebufferTextureHeight);
            manager.getShaderUniformOrDefault("OutSize").set(
                    (float) out.framebufferTextureWidth, (float) out.framebufferTextureHeight);
            manager.getShaderUniformOrDefault("Time").set(passTime);
            manager.getShaderUniformOrDefault("ScreenSize").set(
                    (float) minecraft.displayWidth, (float) minecraft.displayHeight);
            List<Object> auxFramebuffers = ((ShaderAccessor) shader).facet$auxFramebuffers();
            for (int i = 0; i < auxFramebuffers.size(); ++i) {
                Object aux = auxFramebuffers.get(i);
                if (aux instanceof net.minecraft.client.shader.Framebuffer) {
                    net.minecraft.client.shader.Framebuffer fbo = (net.minecraft.client.shader.Framebuffer) aux;
                    manager.getShaderUniformOrDefault("AuxSize" + i).set(
                            (float) fbo.framebufferTextureWidth, (float) fbo.framebufferTextureHeight);
                }
            }

            String program = programName(manager);
            // 'main' in a chain means the group's own main framebuffer; how the executor resolves it - shared
            // image for the game's, seeded chain target for an external one - is the run's decision.
            boolean inIsMain = in == groupMain;
            boolean outIsMain = out == groupMain;
            // Identity keys, not GL framebuffer ids: the executor only matches them, and identity keeps each
            // framebuffer distinct even where the GL object name would be zero (a context-less path assigns no
            // real ids at all).
            int inFbId = System.identityHashCode(in);
            int outFbId = System.identityHashCode(out);
            int[] auxFbIds = new int[0];
            int[] auxW = new int[0];
            int[] auxH = new int[0];
            if (!auxFramebuffers.isEmpty()) {
                auxFbIds = new int[auxFramebuffers.size()];
                auxW = new int[auxFramebuffers.size()];
                auxH = new int[auxFramebuffers.size()];
                for (int i = 0; i < auxFramebuffers.size(); ++i) {
                    Object aux = auxFramebuffers.get(i);
                    if (!(aux instanceof net.minecraft.client.shader.Framebuffer)) {
                        return null;
                    }
                    net.minecraft.client.shader.Framebuffer fbo = (net.minecraft.client.shader.Framebuffer) aux;
                    // 0 marks the group's main framebuffer, resolved the same way intarget is.
                    auxFbIds[i] = fbo == groupMain ? 0 : System.identityHashCode(fbo);
                    auxW[i] = fbo.framebufferTextureWidth;
                    auxH[i] = fbo.framebufferTextureHeight;
                }
            }
            int[] outBytes = new int[1];
            List<String> blockNames = new ArrayList<>();
            List<Integer> blockOffsets = new ArrayList<>();
            float[] block = pack(manager, outBytes, blockNames, blockOffsets);
            if (block == null || outBytes[0] <= 0 || outBytes[0] > block.length * 4) {
                return null;
            }
            int[] blockOffsetArray = new int[blockOffsets.size()];
            for (int i = 0; i < blockOffsets.size(); ++i) {
                blockOffsetArray[i] = blockOffsets.get(i).intValue();
            }
            // The group-main adoption fields ride on the first pass only (the executor reads them there):
            // the framebuffer whose image the executor must adopt, on the pass it reads it from - identity,
            // GL colour texture and size. Zero - the game's own framebuffer - marks the shared frame image
            // instead, which the chain already resolves without an adoption.
            return new VanillaPostPassSpec(program,
                    inFbId, in.framebufferTextureWidth, in.framebufferTextureHeight,
                    outFbId, out.framebufferTextureWidth, out.framebufferTextureHeight,
                    inIsMain, outIsMain, auxFbIds, auxW, auxH,
                    block, outBytes[0], blockNames.toArray(new String[0]), blockOffsetArray,
                    groupMainTextureId, groupMainFbId, groupMainW, groupMainH);
        } catch (RuntimeException | LinkageError error) {
            facet$skip("collect-error " + error);
            return null;
        }
    }

    /** Whether a declared uniform name is part of the block's fixed head, packed at its known offset. */
    private static boolean isHeadUniform(String name) {
        return "ProjMat".equals(name) || "InSize".equals(name) || "OutSize".equals(name)
                || "Time".equals(name);
    }

    /**
     * {@return the program's push block in the normalized schema the ported shaders declare} - ProjMat at 0,
     * InSize at 64, OutSize at 72, Time at 80, then every remaining declared uniform in JSON order, aligned like
     * GLSL does (matrices and vec3+ at 16 bytes, vec2 at 8, scalars at 4) - with the same layout reported member by
     * member through {@code names} and {@code offsets}.
     * <p>
     * The extras start at 84, not at 88: Time is a float, so the next member is aligned from the byte after it. A
     * first extra of vec2/vec3/vec4 lands at 88/96/96 either way, but a first extra that is a scalar - invert's
     * InverseAmount, bits' Resolution - lands at 84, and packing it at 88 made the native pass read the four bytes
     * between them instead of the value (measured: invert read 0.0 for an InverseAmount the GL chain uploaded as
     * 0.8, and bits' Resolution/Saturation/MosaicSize were all shifted by four). The shaders declare those at 84
     * because that is where the compiler puts them; the executor now compares the two member by member.
     */
    private static float[] pack(ShaderManager manager, int[] outBytes, List<String> names, List<Integer> offsets) {
        float[] block = new float[64];
        if (!writeNamed(block, 0, manager, "ProjMat") || !writeNamed(block, 64, manager, "InSize")
                || !writeNamed(block, 72, manager, "OutSize") || !writeNamed(block, 80, manager, "Time")) {
            return null;
        }
        // The head is written at fixed offsets whether or not the program declares it, so its layout is reported the
        // same way: the executor compares by name, and a head member missing from the report would read as a member
        // the packer never placed.
        names.add("ProjMat");
        offsets.add(Integer.valueOf(0));
        names.add("InSize");
        offsets.add(Integer.valueOf(64));
        names.add("OutSize");
        offsets.add(Integer.valueOf(72));
        names.add("Time");
        offsets.add(Integer.valueOf(80));
        int offset = 84;
        List<ShaderUniform> uniforms = ((ShaderManagerAccessor) manager).facet$shaderUniforms();
        for (ShaderUniform uniform : uniforms) {
            if (isHeadUniform(uniform.getShaderName())) {
                continue;
            }
            ShaderUniformAccessor accessor = (ShaderUniformAccessor) uniform;
            int type = accessor.facet$uniformType();
            int count = accessor.facet$uniformCount();
            int align = type >= 8 ? 16 : (count >= 3 ? 16 : (count == 2 ? 8 : 4));
            offset = (offset + align - 1) & ~(align - 1);
            if (offset + count * 4 > block.length * 4) {
                return null;
            }
            if (!writeUniform(block, offset, uniform)) {
                return null;
            }
            names.add(uniform.getShaderName());
            offsets.add(Integer.valueOf(offset));
            offset += count * 4;
        }
        outBytes[0] = offset;
        return block;
    }

    /** Writes a named uniform's value at a byte offset; an absent or unset uniform packs as zeros. */
    private static boolean writeNamed(float[] block, int byteOffset, ShaderManager manager, String name) {
        ShaderUniform uniform = manager.getShaderUniform(name);
        if (uniform == null) {
            return true;
        }
        return writeUniform(block, byteOffset, uniform);
    }

    private static boolean writeUniform(float[] block, int byteOffset, ShaderUniform uniform) {
        ShaderUniformAccessor accessor = (ShaderUniformAccessor) uniform;
        int type = accessor.facet$uniformType();
        int count = accessor.facet$uniformCount();
        if (type < 4) {
            IntBuffer buffer = accessor.facet$uniformIntBuffer();
            if (buffer == null) {
                return false;
            }
            for (int i = 0; i < count; ++i) {
                block[byteOffset / 4 + i] = Float.intBitsToFloat(buffer.get(i));
            }
        } else {
            FloatBuffer buffer = accessor.facet$uniformFloatBuffer();
            if (buffer == null) {
                return false;
            }
            // Matrices (types 8-10: 2x2, 3x3, 4x4) are stored row by row - ShaderUniform.set(Matrix4f) writes m00, m01,
            // ... and vanilla uploads them with glUniformMatrix*(transpose = true). The block is read by GLSL as
            // column-major, so they are transposed here. Copied as stored, ProjMat arrived transposed and blit.vsh,
            // which drops w, put every chain quad in one quadrant of its target (leg postshader3-creeper-amd-1: the
            // first pass wrote 230400 of 921600 pixels).
            int order = type == 10 && count == 16 ? 4 : type == 9 && count == 9 ? 3 : type == 8 && count == 4 ? 2 : 0;
            if (order != 0) {
                for (int row = 0; row < order; ++row) {
                    for (int column = 0; column < order; ++column) {
                        block[byteOffset / 4 + column * order + row] = buffer.get(row * order + column);
                    }
                }
                return true;
            }
            for (int i = 0; i < count; ++i) {
                block[byteOffset / 4 + i] = buffer.get(i);
            }
        }
        return true;
    }

    /** {@return the program id reduced to the shader name}, for example {@code shaders/program/invert.json -> invert}. */
    private static String programName(ShaderManager manager) {
        String name = ((ShaderManagerAccessor) manager).facet$programFilename();
        if (name == null) {
            return "";
        }
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        if (name.endsWith(".json")) {
            name = name.substring(0, name.length() - 5);
        }
        int colon = name.indexOf(':');
        if (colon >= 0) {
            name = name.substring(colon + 1);
        }
        return name;
    }
}
