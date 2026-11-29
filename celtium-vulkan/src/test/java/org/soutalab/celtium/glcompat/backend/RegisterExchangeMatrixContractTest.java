package org.soutalab.celtium.glcompat.backend;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;

import org.joml.Matrix4f;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.soutalab.celtium.glcompat.DirectGlDispatcher;
import org.soutalab.celtium.glcompat.GLSMMatrices;
import org.soutalab.celtium.glcompat.GLStateManager;
import org.soutalab.celtium.vulkan.lane2.Lane2StateMirror;

/**
 * glprobe seat C, second trace: why the seat-C wiring (MatrixEntryWiringTest) passed
 * its contract tests yet the reproof legs still read both FFP tracked stacks identity
 * on all 64 dump lines.
 * <p>
 * The real run's camera traffic never reaches the capture entry's dispatch: the
 * GlStateManager mixin hooks and the transformer's raw routes write the Lane 2 mirror
 * (its register for the model-view, its own stack for the projection), and the FFP
 * upload reads the converter's tracked stacks, which only an excursion's entry sync
 * seeds from Lane 2's truth. Two halves of that bridge were missing in production:
 * {@code DirectGlDispatcher.attachRegister} had no production caller at all (the
 * dispatcher's own contract names the frame owner as the attacher, and only tests
 * ever called it), so the entry sync never ran; and the exchange carried only the
 * model-view - the projection has no register field - so the tracked projection had
 * no supply path even with the register attached. A third gap sat on the probe's own
 * path: the hint's singular {@code glCallList} reached DisplayListManager without
 * opening an excursion, unlike the batched route.
 * <p>
 * These tests drive the traffic in the real run's shape - camera writes land on the
 * mirror, never on the stub dispatch - and pin the repaired bridge: the excursion
 * seeds both tracked stacks, a converter-side projection change inside the excursion
 * is written back to the mirror, the unattached shape (the legs' identity result)
 * stays reproducible as the negative case, and the production attach/wrap seats are
 * pinned in source form where a CPU-only JVM cannot drive them.
 */
final class RegisterExchangeMatrixContractTest {

    private static final int GL_MODELVIEW = 0x1700;
    private static final int GL_PROJECTION = 0x1701;
    private static final float EPS = 1.0e-5f;

    private static final Matrix4f CAMERA_PROJECTION =
            new Matrix4f().frustum(-0.5f, 0.5f, -0.375f, 0.375f, 0.05f, 2048.0f);
    private static final Matrix4f CAMERA_VIEW =
            new Matrix4f().translate(1.0f, 2.0f, 3.0f).rotateY((float) Math.toRadians(90.0));

    @BeforeEach
    void attachAndReset() {
        GLStateManager.setDrawableGLHolder(Thread.currentThread());
        Lane2StateMirror.current().reset();
        resetTrackedStacks();
        // The attachment the backend's constructor now performs at renderer start;
        // the wiring tests have always done it by hand, which is exactly why they
        // could not see its production absence.
        DirectGlDispatcher.attachRegister(Lane2StateMirror.current().register());
    }

    @AfterEach
    void detachAndReset() {
        DirectGlDispatcher.attachRegister(null);
        Lane2StateMirror.current().reset();
        resetTrackedStacks();
    }

    private static void resetTrackedStacks() {
        GLSMMatrices.glMatrixMode(GL_PROJECTION);
        GLSMMatrices.glLoadIdentity();
        GLSMMatrices.glMatrixMode(GL_MODELVIEW);
        GLSMMatrices.glLoadIdentity();
    }

    /**
     * The camera setup in the shape the real run issues it: the mixin hooks and the
     * raw transformer routes write the mirror (projection on its own stack,
     * model-view on the register), never the converter's tracked stacks.
     */
    private static void writeCameraIntoMirror() {
        Lane2StateMirror mirror = Lane2StateMirror.current();
        float[] projection = new float[16];
        CAMERA_PROJECTION.get(projection);
        mirror.setMatrixMode(GL_PROJECTION);
        mirror.loadIdentity();
        mirror.multMatrix(projection);
        float[] view = new float[16];
        CAMERA_VIEW.get(view);
        mirror.setMatrixMode(GL_MODELVIEW);
        mirror.loadIdentity();
        mirror.multMatrix(view);
    }

    private static void assertMatrixEquals(Matrix4f expected, Matrix4f actual, String what) {
        float[] e = new float[16];
        float[] a = new float[16];
        expected.get(e);
        actual.get(a);
        for (int i = 0; i < 16; i++) {
            assertEquals(e[i], a[i], EPS, what + " element " + i);
        }
    }

    private static void assertTrackedIdentity(String what) {
        assertMatrixEquals(new Matrix4f(), GLStateManager.getModelViewMatrix(), what + " model-view");
        assertMatrixEquals(new Matrix4f(), GLStateManager.getProjectionMatrix(), what + " projection");
    }

    // ------------------------------------------------------------ the bridge

    @Test
    void mirrorWrittenCameraReachesTheTrackedStacksAcrossAnExcursion() {
        writeCameraIntoMirror();
        // The two-store shape the legs measured: mirror writes alone never touch
        // the tracked stacks, so before any excursion the upload still reads
        // identity - the supply is the excursion's entry sync, not the writes.
        assertTrackedIdentity("before the excursion the tracked stacks are untouched:");

        int projGenBefore = GLSMMatrices.getProjGeneration();
        int mvGenBefore = GLSMMatrices.getMvGeneration();
        DirectGlDispatcher.enterLane3();
        try {
            assertMatrixEquals(CAMERA_VIEW, GLStateManager.getModelViewMatrix(),
                    "the entry sync seeds the tracked model-view from the register");
            assertMatrixEquals(CAMERA_PROJECTION, GLStateManager.getProjectionMatrix(),
                    "the entry sync seeds the tracked projection from the mirror");
        } finally {
            DirectGlDispatcher.exitLane3();
        }
        assertTrue(GLSMMatrices.getProjGeneration() > projGenBefore,
                "the projection generation advances with the seed, so the upload gate re-uploads");
        assertTrue(GLSMMatrices.getMvGeneration() > mvGenBefore,
                "the model-view generation advances with the seed");
    }

    @Test
    void withoutTheFrameOwnersAttachTheExcursionSeedsNothing() {
        // The negative case: the reproof legs' shape, reproduced at contract scale.
        // With no attachment the dispatcher still dispatches (its documented
        // contract), the exchange simply has no Lane 2 side - and the tracked
        // stacks keep the identity the dump read on all 64 lines.
        DirectGlDispatcher.attachRegister(null);
        writeCameraIntoMirror();
        DirectGlDispatcher.enterLane3();
        try {
            assertTrackedIdentity("unattached, the excursion seeds nothing:");
        } finally {
            DirectGlDispatcher.exitLane3();
        }
    }

    @Test
    void excursionProjectionChangesAreWrittenBackToTheMirror() {
        writeCameraIntoMirror();
        Matrix4f inside = new Matrix4f().ortho(0.0f, 854.0f, 480.0f, 0.0f, 0.1f, 1000.0f);
        DirectGlDispatcher.enterLane3();
        try {
            // A converter-side projection change inside the excursion - the shape
            // of a replayed list's recorded projection ops.
            GLSMMatrices.glMatrixMode(GL_PROJECTION);
            GLSMMatrices.glLoadIdentity();
            GLSMMatrices.glOrtho(0.0, 854.0, 480.0, 0.0, 0.1, 1000.0);
            GLSMMatrices.glMatrixMode(GL_MODELVIEW);
        } finally {
            DirectGlDispatcher.exitLane3();
        }
        float[] projection = new float[16];
        Lane2StateMirror.current().projectionMatrix(projection);
        assertMatrixEquals(inside, new Matrix4f().set(projection),
                "the exit sync writes the tracked projection back to the mirror");
        float[] view = new float[16];
        Lane2StateMirror.current().modelViewMatrix(view);
        assertMatrixEquals(CAMERA_VIEW, new Matrix4f().set(view),
                "and the model-view write-back leaves the camera view in place");
    }

    // ------------------------------------------------------------ production seats

    @Test
    void backendConstructionAttachesTheMirrorRegister() throws IOException {
        // Constructing a VulkanBackendAdapter needs a live Vulkan context, so the
        // seat is pinned in source form (the shape MatrixEntryWiringTest uses for
        // the frame-clock call site).
        String adapter = Files.readString(findRepoFile(
                "celtium-vulkan/src/main/java/org/soutalab/celtium/vulkan/VulkanBackendAdapter.java"));
        int attach = adapter.indexOf("DirectGlDispatcher.attachRegister(");
        assertTrue(attach >= 0, "the backend attaches the dispatcher's register");
        assertTrue(adapter.indexOf("Lane2StateMirror.current().register()", attach) > attach,
                "and what it attaches is the mirror's register");
        int detach = adapter.indexOf("celtium$detachRegistration()");
        assertTrue(detach >= 0, "the registration detach exists");
        assertTrue(adapter.indexOf("attachRegister(null)", detach) > detach,
                "and retiring the registration detaches the register with it");
    }

    @Test
    void rawCallListRouteOpensAnExcursion() throws IOException {
        String hint = Files.readString(findRepoFile(
                "forge122/src/main/java/org/soutalab/celtium/core/CeltiumGllessHint.java"));
        int route = hint.indexOf("public static void glCallList(int list)");
        assertTrue(route >= 0, "the singular raw glCallList route exists");
        int enter = hint.indexOf("DirectGlDispatcher.enterLane3()", route);
        int replay = hint.indexOf("DisplayListManager.glCallList(list)", route);
        int exit = hint.indexOf("DirectGlDispatcher.exitLane3()", route);
        assertTrue(enter > route && replay > enter && exit > replay,
                "the replay runs inside an excursion, so its draws upload seeded matrices");
    }

    private static Path findRepoFile(String repoRelative) {
        Path direct = Paths.get(repoRelative);
        if (Files.exists(direct)) {
            return direct;
        }
        Path fromModule = Paths.get("..").resolve(repoRelative);
        if (Files.exists(fromModule)) {
            return fromModule;
        }
        throw new IllegalStateException("cannot locate " + repoRelative + " from " + Paths.get("").toAbsolutePath());
    }
}
