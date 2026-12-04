package com.rustvulkan;

import java.io.ByteArrayOutputStream;
import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.FloatBuffer;
import java.nio.file.Files;
import java.nio.file.Path;

import org.lwjgl.util.vector.Matrix4f;
import org.lwjgl.util.vector.Vector4f;

import com.rustvulkan.gl.GlMirror;

final class CameraBridgeCheck {
    static void run(FeedBuffer feed, MemorySegment buffer) throws Exception {
        var field = NativeRender.class.getDeclaredField("CAMERA_LAYOUT");
        field.setAccessible(true);
        MemoryLayout layout = (MemoryLayout) field.get(null);
        check(layout.byteSize() == 392, "camera ABI size");
        check(layout.byteOffset(MemoryLayout.PathElement.groupElement("view")) == 240, "camera matrix ABI offset");
        check(layout.byteOffset(MemoryLayout.PathElement.groupElement("offset")) == 304, "camera offset ABI offset");
        check(layout.byteOffset(MemoryLayout.PathElement.groupElement("worldFog")) == 320, "world fog ABI offset");
        check(layout.byteOffset(MemoryLayout.PathElement.groupElement("skyFog")) == 352, "sky fog ABI offset");
        ByteArrayOutputStream fixture = new ByteArrayOutputStream();
        for (int i = 0; i < 5; i++) {
            int mode = i < 3 ? i : i - 2;
            float distance = i < 3 ? 4 : 0.5F;
            float yaw = 37;
            float pitch = -20;
            // The production camera reads the GlMirror modelview: the harness
            // drives the same ops the GlStateManager stream forwards in game.
            GlMirror.matrixMode(5889);
            GlMirror.translate(999, 999, 999);
            GlMirror.loadIdentity();
            GlMirror.matrixMode(5888);
            GlMirror.loadIdentity();
            if (mode == 0) {
                GlMirror.translate(0, 0, 0.05F);
            } else {
                if (mode == 2) {
                    GlMirror.rotate(180, 0, 1, 0);
                    GlMirror.rotate(-180, 1, 0, 0);
                }
                GlMirror.translate(0, 0, -distance);
                if (mode == 2) {
                    GlMirror.rotate(180, 1, 0, 0);
                }
            }
            GlMirror.rotate(pitch, 1, 0, 0);
            GlMirror.rotate(yaw + 180, 0, 1, 0);
            GlMirror.translate(0, -1.62F, 0);
            var pose = CameraTransform.snapshot(GlMirror.modelview());
            check(pose != null, "resolved camera is invertible");
            double yr = Math.toRadians(yaw);
            double pr = Math.toRadians(pitch);
            double[] forward = {-Math.sin(yr) * Math.cos(pr), -Math.sin(pr), Math.cos(yr) * Math.cos(pr)};
            double shift = mode == 0 ? 0.05 : mode == 1 ? -distance : distance;
            for (int axis = 0; axis < 3; axis++) {
                near(pose.offset()[axis], forward[axis] * shift + (axis == 1 ? 1.62 : 0), "camera offset");
            }
            Matrix4f view = new Matrix4f();
            view.load(FloatBuffer.wrap(pose.view()));
            float sign = mode == 2 ? -1 : 1;
            Vector4f direction = Matrix4f.transform(view, new Vector4f(
                    (float) forward[0] * sign, (float) forward[1] * sign, (float) forward[2] * sign, 0), null);
            near(direction.x, 0, "camera forward x");
            near(direction.y, 0, "camera forward y");
            near(direction.z, -1, "camera forward z");
            feed.discard();
            EntityCapture.writeFrame(feed, i, new CameraCapture.Pose(
                    30_000_000.25 + pose.offset()[0], 65 + pose.offset()[1], -30_000_000.75 + pose.offset()[2], 70, pose));
            fixture.writeBytes(buffer.asSlice(0, 108).toArray(ValueLayout.JAVA_BYTE));
        }
        Files.write(Path.of("build", "bridge-check", "camera-frames.bin"), fixture.toByteArray());

        GlMirror.loadIdentity();
        GlMirror.translate(1, 2, 3);
        GlMirror.pushMatrix();
        GlMirror.rotate(35, 0, 1, 1);
        GlMirror.scale(2, 3, 4);
        check(CameraTransform.snapshot(GlMirror.modelview()) != null, "roll and nonuniform camera effects are retained");
        GlMirror.popMatrix();
        for (int i = 0; i < 3; i++) {
            near(CameraTransform.snapshot(GlMirror.modelview()).offset()[i], -i - 1, "matrix stack recovery");
        }
        GlMirror.loadIdentity();
        FloatBuffer matrix = FloatBuffer.allocate(18);
        matrix.position(2);
        Matrix4f translated = new Matrix4f();
        translated.m30 = 7;
        translated.store(matrix);
        matrix.position(2);
        GlMirror.multMatrix(matrix);
        check(matrix.position() == 2, "matrix capture must not consume the caller's buffer");
        near(CameraTransform.snapshot(GlMirror.modelview()).offset()[0], -7, "multMatrix captured");
        GlMirror.scale(0, 1, 1);
        check(CameraTransform.snapshot(GlMirror.modelview()) == null, "singular camera rejected");
        GlMirror.loadIdentity();
        GlMirror.scale(Float.NaN, 1, 1);
        check(CameraTransform.snapshot(GlMirror.modelview()) == null, "nonfinite camera rejected");
        GlMirror.loadIdentity();
        GlMirror.stackUnderflow = false;
        for (int i = 0; i < 33; i++) {
            GlMirror.popMatrix();
        }
        check(GlMirror.stackUnderflow, "unbalanced camera stack rejected");

        fogEnvironment();
    }

    /** Fog snapshots land at their ABI offsets under the same seqlock; reset restores the sentinel. */
    private static void fogEnvironment() throws Exception {
        try (Arena arena = Arena.ofConfined()) {
        var segment = arena.allocate(392, 8);
        var cameraField = NativeRender.class.getDeclaredField("camera");
        var readyField = NativeRender.class.getDeclaredField("ready");
        cameraField.setAccessible(true);
        readyField.setAccessible(true);
        Object originalCamera = cameraField.get(null);
        boolean originalReady = readyField.getBoolean(null);
        try {
            cameraField.set(null, segment);
            readyField.setBoolean(null, true);
            float[] lightmapParams = new float[NativeRender.LIGHTMAP_PARAMS];
            lightmapParams[0] = 1.0f;
            NativeRender.camera(8.0, 65.0, 8.0, 0, 0, 70, 192, 0.6f, 0.7f, 0.8f, lightmapParams,
                    new float[NativeRender.SKY_FLOATS], new float[] {
                        1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1, 0, 0, 0, 0, 1 }, new float[3]);
            float[] world = { 2, 0, 64, .1f, .2f, .3f, .4f, 1 };
            float[] sky = { 1, 0, 192, 0, .6f, .7f, .8f, 0 };
            NativeRender.fogState(false, world);
            NativeRender.fogState(true, sky);
            for (int i = 0; i < 8; i++) {
                check(segment.get(ValueLayout.JAVA_FLOAT, 320 + i * 4L) == world[i], "world fog float " + i);
                check(segment.get(ValueLayout.JAVA_FLOAT, 352 + i * 4L) == sky[i], "sky fog float " + i);
            }
            check(segment.get(ValueLayout.JAVA_FLOAT, 64) == 1.0f, "lightmap sun scalar");
            check(segment.get(ValueLayout.JAVA_INT, 0) % 2 == 0, "seq even after fog writes");
            NativeRender.resetFogState();
            check(segment.get(ValueLayout.JAVA_FLOAT, 320) == -1.0f, "world fog reset sentinel");
            check(segment.get(ValueLayout.JAVA_FLOAT, 352) == -1.0f, "sky fog reset sentinel");
            check(segment.get(ValueLayout.JAVA_INT, 0) % 2 == 0, "seq even after fog reset");
            NativeRender.fogState(false, world);
            NativeRender.fogState(true, sky);
            Files.write(Path.of("build", "bridge-check", "camera-environment.bin"),
                    segment.asSlice(0, 392).toArray(ValueLayout.JAVA_BYTE));
        } finally {
            cameraField.set(null, originalCamera);
            readyField.setBoolean(null, originalReady);
        }
        }
    }

    private static void near(double actual, double expected, String message) {
        check(Math.abs(actual - expected) < 2e-5, message + ": " + actual + " != " + expected);
    }

    private static void check(boolean value, String message) {
        if (!value) {
            throw new AssertionError(message);
        }
    }
}
