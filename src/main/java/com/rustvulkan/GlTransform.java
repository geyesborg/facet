package com.rustvulkan;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;

import com.rustvulkan.gl.GlStreamTable;

import net.minecraft.launchwrapper.IClassTransformer;
import com.rustvulkan.gl.GlState;

/**
 * Rewrites direct {@code org.lwjgl.opengl.GL11.*} calls in classes the mixin
 * net can't reach — Forge's splash runs on its own thread before any render
 * hook exists, and raw-GL mods bypass {@code GlStateManager} entirely.
 * Immediate-mode calls are redirected to {@link GlProxy}, which forwards to
 * the real GL while recording the same geometry for the Rust path.
 */
public final class GlTransform implements IClassTransformer {

    // Class loads after start-up are recorded for next launch's warm-up
    // (LoadWarmup). Only JDK types here: a helper class would be loaded
    // through this very transformer while it runs (ClassCircularityError).
    private static volatile java.util.Set<String> loads;

    /** The renderer is switched off (the vanilla reference run): no class is
     * rewritten. Same test as {@link MixinGate}; JDK types only. */
    private static final boolean DISABLED = Boolean.getBoolean("rustvulkan.disable")
            || new java.io.File("rustvulkan-disable").exists();

    static void recordLoads(java.util.Set<String> sink) {
        loads = sink;
    }

    @Override
    public byte[] transform(String name, String transformedName, byte[] basicClass) {
        if (DISABLED) {
            return basicClass;
        }
        java.util.Set<String> sink = loads;
        if (sink != null && basicClass != null && transformedName != null && sink.size() < 4096) {
            sink.add(transformedName);
        }
        try {
            return rewrite(transformedName, basicClass);
        } catch (Throwable t) {
            // A class we cannot rewrite must still load: it just stays outside the capture.
            System.err.println("[rustvulkan] GlTransform left " + transformedName + " unchanged: " + t);
            return basicClass;
        }
    }

    private byte[] rewrite(String transformedName, byte[] basicClass) {
        if (basicClass == null || !isTarget(transformedName, basicClass)) {
            return basicClass;
        }
        if (VERBOSE) {
            System.out.println("[rustvulkan] GlTransform applying to " + transformedName);
        }
        // Vanilla's state wrappers only get the state-stream rewrite: the mixins already capture their draws.
        boolean stateOnly = stateOnly(transformedName);
        ClassReader reader = new ClassReader(basicClass);
        ClassWriter writer = new ClassWriter(reader, 0);
        reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
            @Override
            public MethodVisitor visitMethod(int access, String methodName, String descriptor,
                    String signature, String[] exceptions) {
                MethodVisitor target =
                        super.visitMethod(access, methodName, descriptor, signature, exceptions);
                return new MethodVisitor(Opcodes.ASM9, target) {
                    @Override
                    public void visitMethodInsn(int opcode, String owner, String mname,
                            String mdesc, boolean itf) {
                        if (opcode == Opcodes.INVOKESTATIC) {
                            // Capture first: GlProxy's wrappers do record-side work the
                            // stream can't replace (list replay, intra-list bakes). They
                            // delegate the real call to GlStream, which mirrors the state.
                            if (!stateOnly && GlProxy.handles(owner, mname, mdesc)) {
                                super.visitMethodInsn(opcode, "com/rustvulkan/GlProxy",
                                        mname, mdesc, false);
                                return;
                            }
                            String wrapper = GlStreamTable.wrapper(owner, mname, mdesc);
                            if (wrapper != null) {
                                super.visitMethodInsn(opcode, "com/rustvulkan/gl/GlStream",
                                        wrapper, mdesc, false);
                                return;
                            }
                        }
                        super.visitMethodInsn(opcode, owner, mname, mdesc, itf);
                    }
                };
            }
        }, 0);
        return writer.toByteArray();
    }

    /** Per-class transform notices — off unless {@code -Drustvulkan.stats}. */
    private static final boolean VERBOSE = Boolean.getBoolean("rustvulkan.stats");

    private static final byte[] GL_MARKER = "org/lwjgl/opengl/".getBytes(
            java.nio.charset.StandardCharsets.UTF_8);

    /** Packages that must not be rewritten: our own proxy/transformer
     * (recursion), LWJGL itself, and vanilla classes already covered by the
     * mixin hooks — transforming those would double-capture. The match is
     * package-boundary aware: "net.minecraft" must not also exclude
     * net.minecraftforge — FML's own classes (the splash thread among them)
     * are exactly the raw-GL call sites this transformer exists to reach. */
    private static final String[] EXCLUDED = {
            "com.rustvulkan", "org.lwjgl", "net.minecraft",
            "java", "jdk", "sun", "org.objectweb.asm", "com.google",
            "org.apache", "io.netty", "scala", "com.typesafe", "argo",
            "joptsimple", "paulscode", "com.jcraft", "ibxm", "com.mojang",
    };

    /** Vanilla classes that are state-stream targets despite the {@code net.minecraft} exclusion;
     * {@code GlStateManager$BooleanState} issues every glEnable/glDisable. The three GUI/
     * renderer classes are the only {@code Project.gluPerspective} call sites — their other
     * GL traffic already goes through {@code GlStateManager}. {@code ShaderLinkHelper} is
     * the funnel vanilla {@code glUseProgramObjectARB} calls take — mirroring them keeps
     * {@code GlState.program()} honest so captures bail under any bound shader.
     * {@code RenderHelper} issues raw {@code glEnable(GL_LIGHTING)}/{@code glLight}/
     * {@code glMaterial} around every item render; {@code TextureUtil} binds textures
     * behind the mirror's back on upload/delete; {@code Minecraft}'s resize does a raw
     * {@code glViewport}; {@code LoadingScreenRenderer} and {@code RenderGlobal} (sky
     * lists) carry matrix/list traffic. All are safe to mirror: state rewrites can't
     * double-capture because {@code GlProxy} never fires in state-only mode. */
    private static final java.util.Set<String> STATE_ONLY = java.util.Set.of(
            "net.minecraft.client.renderer.GlStateManager",
            "net.minecraft.client.renderer.OpenGlHelper",
            "net.minecraft.client.renderer.EntityRenderer",
            "net.minecraft.client.renderer.RenderHelper",
            "net.minecraft.client.renderer.RenderGlobal",
            "net.minecraft.client.renderer.texture.TextureUtil",
            "net.minecraft.client.Minecraft",
            "net.minecraft.client.LoadingScreenRenderer",
            "net.minecraft.client.gui.GuiEnchantment",
            "net.minecraft.client.gui.GuiMainMenu",
            "net.minecraft.client.shader.ShaderLinkHelper");
    private static final String GL_STATE_MANAGER = "net.minecraft.client.renderer.GlStateManager";

    private static boolean stateOnly(String name) {
        return STATE_ONLY.contains(name) || name.startsWith(GL_STATE_MANAGER + "$");
    }

    private static boolean isTarget(String name, byte[] bytes) {
        if (name == null) {
            return false;
        }
        if (stateOnly(name)) {
            return contains(bytes, GL_MARKER);
        }
        for (String prefix : EXCLUDED) {
            if (name.equals(prefix) || name.startsWith(prefix + ".")) {
                return false;
            }
        }
        return contains(bytes, GL_MARKER);
    }

    /** Constant-pool scan: a class that never references org/lwjgl/opengl/*
     * can't issue raw GL calls, so it skips the ASM pass entirely. */
    private static boolean contains(byte[] haystack, byte[] needle) {
        outer:
        for (int i = 0; i <= haystack.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    continue outer;
                }
            }
            return true;
        }
        return false;
    }
}
