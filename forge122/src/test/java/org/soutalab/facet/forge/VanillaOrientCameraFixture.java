package org.soutalab.facet.forge;

import org.joml.Matrix4d;
import org.joml.Matrix4f;
import org.joml.Vector3d;

import java.util.List;

/**
 * The exact model-view stack vanilla 1.12.2 {@code EntityRenderer.orientCamera}
 * builds, as a shared fixture for every coordinate-space test:
 * <pre>
 * M = T(boom/nudge) * Rz(roll) * Rx(pitch) * Ry(yaw + 180) * T(0, -eyeHeight, 0)
 * </pre>
 * The stack carries LOCAL terms only - the first-person 0.05 nudge or the
 * third-person boom along view Z, the roll/pitch/yaw rotations, the eye-height
 * drop - and NO world translation: the view entity's feet never enter the
 * matrix. The third-person front view wraps the boom in orientCamera's
 * compensating 180-degree rotations, mirrored here the way the Lane 1 cull
 * contract's fixture encodes them.
 * <p>
 * Coordinate-space tests must take their model views from this fixture (or an
 * equivalent real orientCamera stack). Synthesizing a world-translated model
 * view instead - {@code [R | -R * worldPos]}, or a {@code lookAt(worldEye,
 * worldTarget, up)} - feeds the code under test a matrix vanilla never
 * produces, and is exactly how the CS-1 defect family hid behind green tests:
 * a derivation that is correct for the real stack and a derivation that is
 * correct for the synthetic one disagree by the whole eye offset.
 * <p>
 * The expected eye is computed from a double-precision copy of the same
 * stack: the eye is {@code feet + inverse(M)}'s translation, evaluated in
 * {@link Matrix4d} so the oracle does not share the production float path.
 */
public final class VanillaOrientCameraFixture {

    private VanillaOrientCameraFixture() {
    }

    /**
     * One camera case: the view entity's interpolated feet, the orientCamera
     * angles, the view-Z translation (the +0.05 first-person nudge, or the
     * negated third-person boom distance), the front-view flag and the eye
     * height.
     */
    public record Case(String name, double feetX, double feetY, double feetZ,
                       float yawDegrees, float pitchDegrees, float rollDegrees,
                       float translateZ, boolean front, float eyeHeight) {
    }

    /** The five standard cases every coordinate-space test runs. */
    public static List<Case> standardCases() {
        return List.of(
                new Case("first person level",
                        100.5, 64.0, -200.5, -90.0f, 0.0f, 0.0f, 0.05f, false, 1.62f),
                new Case("first person pitch and roll",
                        -40.5, 70.0, 12.5, 30.0f, -20.0f, 7.0f, 0.05f, false, 1.62f),
                new Case("third person back boom",
                        10.0, 70.0, 10.0, 37.0f, 23.0f, 0.0f, -3.7f, false, 1.62f),
                new Case("third person front boom",
                        -128.25, 64.5, 127.875, -117.0f, -21.0f, 0.0f, -4.0f, true, 1.62f),
                new Case("world border",
                        29_999_900.125, 253.75, -29_999_900.375,
                        141.0f, 31.0f, -3.0f, -4.0f, false, 1.62f));
    }

    /** The case's model view, stacked exactly as orientCamera stacks it (float path). */
    public static Matrix4f modelView(Case camera) {
        Matrix4f view = new Matrix4f();
        if (camera.front()) {
            view.rotateY((float) Math.PI).rotateX((float) -Math.PI);
        }
        view.translate(0.0f, 0.0f, camera.translateZ());
        if (camera.front()) {
            view.rotateX((float) Math.PI);
        }
        return view.rotateZ(radians(camera.rollDegrees()))
                .rotateX(radians(camera.pitchDegrees()))
                .rotateY(radians(camera.yawDegrees() + 180.0f))
                .translate(0.0f, -camera.eyeHeight(), 0.0f);
    }

    /**
     * The exact eye position the case's stack encodes: feet plus the
     * translation of the stack's inverse, evaluated in double precision.
     */
    public static Vector3d expectedEye(Case camera) {
        Matrix4d view = new Matrix4d();
        if (camera.front()) {
            view.rotateY(Math.PI).rotateX(-Math.PI);
        }
        view.translate(0.0, 0.0, camera.translateZ());
        if (camera.front()) {
            view.rotateX(Math.PI);
        }
        view.rotateZ(Math.toRadians(camera.rollDegrees()))
                .rotateX(Math.toRadians(camera.pitchDegrees()))
                .rotateY(Math.toRadians(camera.yawDegrees() + 180.0))
                .translate(0.0, -camera.eyeHeight(), 0.0);
        Matrix4d inverse = view.invert();
        return new Vector3d(
                camera.feetX() + inverse.m30(),
                camera.feetY() + inverse.m31(),
                camera.feetZ() + inverse.m32());
    }

    /** A standard test projection: 70-degree vertical FOV, 16:9, near 0.05, far 1000. */
    public static Matrix4f projection() {
        return new Matrix4f().perspective(
                (float) Math.toRadians(70.0), 16.0f / 9.0f, 0.05f, 1000.0f);
    }

    private static float radians(float degrees) {
        return (float) Math.toRadians(degrees);
    }
}
