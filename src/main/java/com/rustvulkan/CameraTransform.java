package com.rustvulkan;

public final class CameraTransform {
    public record Snapshot(float[] view, float[] offset, float yaw, float pitch) {
    }

    private CameraTransform() {
    }

    /** The camera transform read off a column-major matrix (the {@link
     * com.rustvulkan.gl.GlMirror} modelview): the rotation block with
     * translation zeroed, the inverse's translation as the render-origin
     * offset, and the yaw/pitch the camera carries. Null when the matrix
     * isn't a finite, invertible affine — callers treat it as no camera. */
    public static Snapshot snapshot(float[] m) {
        if (m == null || m.length != 16 || m[3] != 0 || m[7] != 0 || m[11] != 0 || m[15] != 1) {
            return null;
        }
        float[] inverse = JavaModelCapture.invertAffine(m);
        if (inverse == null) {
            return null;
        }
        float[] view = m.clone();
        for (float value : view) {
            if (!Float.isFinite(value)) {
                return null;
            }
        }
        float[] offset = {inverse[12], inverse[13], inverse[14]};
        for (float value : offset) {
            if (!Float.isFinite(value)) {
                return null;
            }
        }
        view[12] = view[13] = view[14] = 0;
        float yaw = (float) Math.toDegrees(Math.atan2(inverse[8], -inverse[10]));
        float pitch = (float) Math.toDegrees(Math.atan2(inverse[9], Math.hypot(inverse[8], inverse[10])));
        return new Snapshot(view, offset, yaw, pitch);
    }
}
