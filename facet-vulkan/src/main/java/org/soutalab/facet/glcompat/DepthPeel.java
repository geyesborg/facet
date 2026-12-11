package org.soutalab.facet.glcompat;
/*
 * Converted natively into facet from Angelica's GLSM (GTNewHorizons).
 * Original: com.gtnewhorizons.angelica.glsm (Angelica, LGPL-3.0).
 * License: LGPL-3.0 (with Mesa MIT pockets where the original file notes them).
 * See THIRD_PARTY_NOTICES.md. The supplier backend SPI (RenderBackend /
 * BackendManager) was NOT carried over; execution bottoms out on facet's
 * own DirectGlVulkanSink through DirectGlExecutor.
 */


import org.soutalab.facet.glcompat.ffp.ShaderManager;
import org.soutalab.facet.glcompat.stacks.ColorMaskStack;
import org.soutalab.facet.glcompat.stacks.DepthStateStack;
import org.lwjgl.opengl.GL11;

import static org.soutalab.facet.glcompat.backend.DirectGlExecutor.EXECUTOR;
import static org.soutalab.facet.glcompat.gtnh.lwjgl2.LWJGLServiceProvider.LWJGL;

/** Selects a depth interval for fixed-function draws and defers application shaders. */
public final class DepthPeel {
    public static final int TEXTURE_UNIT = 15;
    public static final int SCENE_TEXTURE_UNIT = 14;

    private static final int PASS_COLOR = 1;
    private static final int UNBOUNDED = 4;

    public static final String GLSL = """
        uniform sampler2D u_PeelDepth;
        uniform sampler2D u_PeelScene;
        uniform int u_PeelMode;

        void peelTest() {
            const float sceneTolerance = 6.0e-8;
            const float peelWindow = 2.4e-7;
            ivec2 texel = ivec2(gl_FragCoord.xy);
            float z = gl_FragCoord.z;
            if (z > texelFetch(u_PeelScene, texel, 0).r + sceneTolerance) discard;
            if ((u_PeelMode & %d) != 0) return;
            float bound = texelFetch(u_PeelDepth, texel, 0).r;
            if (u_PeelMode == %d) {
                if (z > bound || z < bound - peelWindow) discard;
            } else if (z >= bound - peelWindow) {
                discard;
            }
        }
        """.formatted(UNBOUNDED, PASS_COLOR);

    public enum Pass {
        OFF(0), DEPTH(0), COLOR(PASS_COLOR), REST(0), APPLICATION(0);

        /** Value reported to the shader for this pass, before the unbounded override. */
        private final int shaderMode;

        Pass(int shaderMode) {
            this.shaderMode = shaderMode;
        }
    }

    private static final ThreadLocal<Scope> SCOPES = new ThreadLocal<>();

    private DepthPeel() {}

    /** Per-thread peel state, pinned to the context that opened it. */
    private static final class Scope {
        private final GLContextState context = GLStateManager.ctx();
        private Pass pass;
        private boolean unbounded;
        private boolean skippedApplicationDraws;

        private boolean onCurrentContext() {
            return context == GLStateManager.ctx();
        }

        private void moveTo(Pass nextPass, boolean nextUnbounded) {
            pass = nextPass;
            unbounded = nextUnbounded;
        }
    }

    /** Checks for the desktop FFP pipeline and the depth and query features required by the peel passes. */
    public static boolean supported() {
        if (EXECUTOR.isSDLGPU()) return false;
        if (!EXECUTOR.hasContextOnThread()) return false;
        if (RenderSystem.isGLES()) return false;
        if (!LWJGL.isOpenGLVersionSupported(3, 3)) return false;
        if (!ShaderManager.isEnabled()) return false;
        return GLStateManager.MAX_TEXTURE_UNITS > TEXTURE_UNIT;
    }

    /** Switches passes on the render thread. The caller owns the framebuffer, viewport and sampler bindings. */
    public static void setPass(Pass pass, boolean unbounded) {
        if (pass == Pass.OFF) {
            SCOPES.remove();
            return;
        }
        openOrReuseScope().moveTo(pass, unbounded);
    }

    private static Scope openOrReuseScope() {
        final Scope existing = SCOPES.get();
        if (existing == null) {
            if (!supported() || DepthEcho.replaying()) {
                throw new IllegalStateException("Depth peeling requires desktop OpenGL outside depth echo replay");
            }
            final Scope opened = new Scope();
            SCOPES.set(opened);
            return opened;
        }
        if (!existing.onCurrentContext()) {
            throw new IllegalStateException("Depth peel passes must use the same OpenGL context");
        }
        return existing;
    }

    /** The live scope, or null when absent or pinned to another context (never throws, never evicts). */
    private static Scope current() {
        final Scope scope = SCOPES.get();
        return scope != null && scope.onCurrentContext() ? scope : null;
    }

    public static boolean active() {
        return current() != null;
    }

    public static boolean shaderActive() {
        final Scope scope = current();
        return scope != null && scope.pass != Pass.APPLICATION;
    }

    public static boolean skippedApplicationDraws() {
        final Scope scope = current();
        return scope != null && scope.skippedApplicationDraws;
    }

    public static int shaderMode() {
        final Scope scope = current();
        if (scope == null) return 0;
        // Only an unbounded DEPTH pass overrides the per-pass table value.
        if (scope.pass == Pass.DEPTH && scope.unbounded) return UNBOUNDED;
        return scope.pass.shaderMode;
    }

    /** Submits a native desktop draw with temporary driver state while preserving GLSM's cached state. */
    public static void submit(Runnable draw) {
        final Scope scope = current();
        if (scope == null) {
            DepthEcho.submit(draw);
            return;
        }
        final boolean fixedFunction = GLSMPrograms.getActiveProgram() == 0;
        if (scope.pass == Pass.APPLICATION) {
            if (!fixedFunction) DepthEcho.submit(draw);
            return;
        }
        if (!fixedFunction) {
            scope.skippedApplicationDraws = true;
            return;
        }
        routeFixedFunction(scope.pass, draw);
    }

    private static void routeFixedFunction(Pass pass, Runnable draw) {
        switch (pass) {
            case DEPTH -> drawDepth(draw);
            case COLOR -> DepthEcho.submit(() -> drawColor(draw), draw);
            case REST -> DepthEcho.submit(draw);
            default -> throw new IllegalStateException("Unexpected depth peel pass: " + pass);
        }
    }

    private static void drawDepth(Runnable draw) {
        final ColorMaskStack mask = GLSMBlend.getColorMask();
        final DepthStateStack depth = GLSMDepthStencilAlpha.getDepthState();
        final boolean depthTest = GLSMDepthStencilAlpha.getDepthTest().isEnabled();
        try {
            applyDepthPassState(depthTest);
            draw.run();
        } finally {
            restoreDepthPassState(mask, depth, depthTest);
        }
    }

    private static void applyDepthPassState(boolean depthTest) {
        if (!depthTest) EXECUTOR.enable(GL11.GL_DEPTH_TEST);
        EXECUTOR.colorMask(false, false, false, false);
        EXECUTOR.depthMask(true);
        EXECUTOR.depthFunc(GL11.GL_GREATER);
    }

    private static void restoreDepthPassState(ColorMaskStack mask, DepthStateStack depth, boolean depthTest) {
        EXECUTOR.depthFunc(depth.getFunc());
        EXECUTOR.depthMask(depth.isMaskEnabled());
        EXECUTOR.colorMask(mask.red, mask.green, mask.blue, mask.alpha);
        if (!depthTest) EXECUTOR.disable(GL11.GL_DEPTH_TEST);
    }

    private static void drawColor(Runnable draw) {
        withDepthFunc(GL11.GL_ALWAYS, draw);
    }

    /** Runs {@code draw} under a temporary depth function, restoring the cached one afterwards. */
    private static void withDepthFunc(int func, Runnable draw) {
        final int depthFunc = GLSMDepthStencilAlpha.getDepthState().getFunc();
        try {
            EXECUTOR.depthFunc(func);
            draw.run();
        } finally {
            EXECUTOR.depthFunc(depthFunc);
        }
    }
}
