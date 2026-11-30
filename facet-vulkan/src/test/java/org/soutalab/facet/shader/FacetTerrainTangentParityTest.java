package org.soutalab.facet.shader;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * The AXIS/GENERAL tangent parity contract (Neon at_tangent ruling, sections
 * 3.2 and 4.3): the general stream's in-shader derivation - differentiating the
 * quad record's own four corners - must reproduce the axis stream's closed form
 * on the six canonical faces, follow rotated and mirrored UVs (w = -1 exactly
 * for a single mirror, +1 for a 180-degree rotation), be invariant under the
 * sprite rectangle's positive axis scales, and degrade to a unit
 * normal-orthogonal vector on degenerate quads. Both derivations are mirrored
 * here from {@code FacetTerrainFetch}'s headers; the ground truth is the
 * ruling's section 3.2 table, not either mirror.
 */
class FacetTerrainTangentParityTest {

    /** The sprite-local UVs of a canonical quad's corners, in perimeter order. */
    private static final float[][] CANONICAL_UV = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};

    /** Mirror of the AXIS closed form in FacetTerrainFetch (ruling section 3.2). */
    private static float[] axisTangent(int axis, boolean negativeFacing) {
        if (axis == 0) {
            return new float[]{0, 0, negativeFacing ? 1 : -1, 1};
        }
        if (axis == 1) {
            return new float[]{1, 0, 0, 1};
        }
        return new float[]{negativeFacing ? -1 : 1, 0, 0, 1};
    }

    /** Mirror of the GENERAL derivation in FacetTerrainFetch, Q1.15 UVs included. */
    private static float[] generalTangent(float[][] p, float[][] uv, float[] n) {
        float[][] q = new float[4][2];
        for (int i = 0; i < 4; i++) {
            q[i][0] = Math.round(uv[i][0] * 32768f) / 32768f;
            q[i][1] = Math.round(uv[i][1] * 32768f) / 32768f;
        }
        float[] e1 = sub(p[1], p[0]);
        float[] e2 = sub(p[2], p[0]);
        float[] d1 = sub2(q[1], q[0]);
        float[] d2 = sub2(q[2], q[0]);
        float det = d1[0] * d2[1] - d2[0] * d1[1];
        if (Math.abs(det) < 1e-12f) {
            e1 = sub(p[2], p[0]);
            e2 = sub(p[3], p[0]);
            d1 = sub2(q[2], q[0]);
            d2 = sub2(q[3], q[0]);
            det = d1[0] * d2[1] - d2[0] * d1[1];
        }
        if (Math.abs(det) >= 1e-12f) {
            float r = 1.0f / det;
            float[] t = {
                    (e1[0] * d2[1] - e2[0] * d1[1]) * r,
                    (e1[1] * d2[1] - e2[1] * d1[1]) * r,
                    (e1[2] * d2[1] - e2[2] * d1[1]) * r};
            float[] b = {
                    (-e1[0] * d2[0] + e2[0] * d1[0]) * r,
                    (-e1[1] * d2[0] + e2[1] * d1[0]) * r,
                    (-e1[2] * d2[0] + e2[2] * d1[0]) * r};
            float dotNT = n[0] * t[0] + n[1] * t[1] + n[2] * t[2];
            float[] tOrtho = {t[0] - n[0] * dotNT, t[1] - n[1] * dotNT, t[2] - n[2] * dotNT};
            float lengthSq = tOrtho[0] * tOrtho[0] + tOrtho[1] * tOrtho[1] + tOrtho[2] * tOrtho[2];
            if (lengthSq >= 1e-12f) {
                float inv = 1.0f / (float) Math.sqrt(lengthSq);
                float[] tangent = {tOrtho[0] * inv, tOrtho[1] * inv, tOrtho[2] * inv};
                float[] cross = cross(tangent, n);
                float w = cross[0] * b[0] + cross[1] * b[1] + cross[2] * b[2] < 0 ? -1f : 1f;
                return new float[]{tangent[0], tangent[1], tangent[2], w};
            }
        }
        float[] ref = Math.abs(n[0]) < 0.9f ? new float[]{1, 0, 0} : new float[]{0, 0, 1};
        float[] c = cross(ref, n);
        float inv = 1.0f / (float) Math.sqrt(c[0] * c[0] + c[1] * c[1] + c[2] * c[2]);
        return new float[]{c[0] * inv, c[1] * inv, c[2] * inv, 1f};
    }

    private static float[] sub(float[] a, float[] b) {
        return new float[]{a[0] - b[0], a[1] - b[1], a[2] - b[2]};
    }

    private static float[] sub2(float[] a, float[] b) {
        return new float[]{a[0] - b[0], a[1] - b[1]};
    }

    private static float[] cross(float[] a, float[] b) {
        return new float[]{
                a[1] * b[2] - a[2] * b[1],
                a[2] * b[0] - a[0] * b[2],
                a[0] * b[1] - a[1] * b[0]};
    }

    private static void assertTangent(float[] expected, float[] actual, float[] normal, String what) {
        for (int i = 0; i < 4; i++) {
            assertEquals(expected[i], actual[i], 1e-5f, what + " component " + i);
        }
        assertValid(actual, normal, what);
    }

    private static void assertValid(float[] tangent, float[] normal, String what) {
        float length = (float) Math.sqrt(
                tangent[0] * tangent[0] + tangent[1] * tangent[1] + tangent[2] * tangent[2]);
        assertEquals(1.0f, length, 1e-5f, what + ": unit length");
        float dot = tangent[0] * normal[0] + tangent[1] * normal[1] + tangent[2] * normal[2];
        assertEquals(0.0f, dot, 1e-5f, what + ": orthogonal to the normal");
        for (float component : tangent) {
            assertFalse(Float.isNaN(component), what + ": no NaN");
        }
        assertTrue(tangent[3] == 1.0f || tangent[3] == -1.0f, what + ": w is a sign");
    }

    private record Face(int axis, boolean negativeFacing, float[] normal,
                        float[][] corners, float[] expected) {
    }

    private static final Face[] FACES = {
            new Face(0, true, new float[]{-1, 0, 0},
                    new float[][]{{0, 1, 0}, {0, 1, 1}, {0, 0, 1}, {0, 0, 0}},
                    new float[]{0, 0, 1, 1}),
            new Face(0, false, new float[]{1, 0, 0},
                    new float[][]{{1, 1, 1}, {1, 1, 0}, {1, 0, 0}, {1, 0, 1}},
                    new float[]{0, 0, -1, 1}),
            new Face(1, true, new float[]{0, -1, 0},
                    new float[][]{{0, 0, 1}, {1, 0, 1}, {1, 0, 0}, {0, 0, 0}},
                    new float[]{1, 0, 0, 1}),
            new Face(1, false, new float[]{0, 1, 0},
                    new float[][]{{0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {0, 1, 1}},
                    new float[]{1, 0, 0, 1}),
            new Face(2, true, new float[]{0, 0, -1},
                    new float[][]{{1, 1, 0}, {0, 1, 0}, {0, 0, 0}, {1, 0, 0}},
                    new float[]{-1, 0, 0, 1}),
            new Face(2, false, new float[]{0, 0, 1},
                    new float[][]{{0, 1, 1}, {1, 1, 1}, {1, 0, 1}, {0, 0, 1}},
                    new float[]{1, 0, 0, 1}),
    };

    @Test
    void generalDerivationReproducesTheAxisClosedFormOnAllSixFaces() {
        for (Face face : FACES) {
            String what = "face axis=" + face.axis() + " negative=" + face.negativeFacing();
            float[] axis = axisTangent(face.axis(), face.negativeFacing());
            assertTangent(face.expected(), axis, face.normal(), what + " (axis ground truth)");
            float[] general = generalTangent(face.corners(), CANONICAL_UV, face.normal());
            assertTangent(face.expected(), general, face.normal(), what + " (general)");
            for (int i = 0; i < 4; i++) {
                assertEquals(axis[i], general[i], 1e-5f, what + " parity component " + i);
            }
        }
    }

    @Test
    void generalDerivationFollowsRotatedAndMirroredUvs() {
        Face up = FACES[3];
        // 90-degree rotated UVs (the sideways-log case): the tangent follows the UV.
        float[][] rotated = {{0, 1}, {0, 0}, {1, 0}, {1, 1}};
        assertTangent(new float[]{0, 0, 1, 1},
                generalTangent(up.corners(), rotated, up.normal()), up.normal(), "rotated 90");
        // A single mirror flips both the tangent direction and the handedness.
        float[][] mirrorU = {{1, 0}, {0, 0}, {0, 1}, {1, 1}};
        assertTangent(new float[]{-1, 0, 0, -1},
                generalTangent(up.corners(), mirrorU, up.normal()), up.normal(), "mirror U");
        float[][] mirrorV = {{0, 1}, {1, 1}, {1, 0}, {0, 0}};
        assertTangent(new float[]{1, 0, 0, -1},
                generalTangent(up.corners(), mirrorV, up.normal()), up.normal(), "mirror V");
        // Both mirrors are a 180-degree rotation: direction flips, handedness stays.
        float[][] mirrorBoth = {{1, 1}, {0, 1}, {0, 0}, {1, 0}};
        assertTangent(new float[]{-1, 0, 0, 1},
                generalTangent(up.corners(), mirrorBoth, up.normal()), up.normal(), "mirror UV");
    }

    @Test
    void generalDerivationIsInvariantUnderTheSpriteRectangleScale() {
        Face up = FACES[3];
        // A non-square sprite rectangle (offset + positive axis scales): the
        // derivation over atlas UVs must equal the one over sprite-local UVs.
        float[][] atlas = new float[4][2];
        float[][] atlasMirror = new float[4][2];
        float[][] mirrorU = {{1, 0}, {0, 0}, {0, 1}, {1, 1}};
        for (int i = 0; i < 4; i++) {
            atlas[i][0] = 0.25f + CANONICAL_UV[i][0] * 0.5f;
            atlas[i][1] = 0.5f + CANONICAL_UV[i][1] * 0.25f;
            atlasMirror[i][0] = 0.25f + mirrorU[i][0] * 0.5f;
            atlasMirror[i][1] = 0.5f + mirrorU[i][1] * 0.25f;
        }
        assertTangent(new float[]{1, 0, 0, 1},
                generalTangent(up.corners(), atlas, up.normal()), up.normal(), "atlas-scaled");
        assertTangent(new float[]{-1, 0, 0, -1},
                generalTangent(up.corners(), atlasMirror, up.normal()), up.normal(),
                "atlas-scaled mirror");
    }

    @Test
    void generalDerivationDegradesSafelyOnDegenerateQuads() {
        Face up = FACES[3];
        // P2 == P3: the first triangle still spans the face.
        float[][] collapsedTail = {
                {0, 1, 0}, {1, 1, 0}, {1, 1, 1}, {1, 1, 1}};
        float[][] collapsedTailUv = {{0, 0}, {1, 0}, {1, 1}, {1, 1}};
        assertTangent(new float[]{1, 0, 0, 1},
                generalTangent(collapsedTail, collapsedTailUv, up.normal()), up.normal(),
                "P2 == P3");
        // P0 == P1 (position and UV): the first triangle's Jacobian collapses and
        // the derivation falls back to the (0,2,3) triangle.
        float[][] collapsedHead = {
                {0, 1, 0}, {0, 1, 0}, {1, 1, 1}, {0, 1, 1}};
        float[][] collapsedHeadUv = {{0, 0}, {0, 0}, {1, 1}, {0, 1}};
        assertTangent(new float[]{1, 0, 0, 1},
                generalTangent(collapsedHead, collapsedHeadUv, up.normal()), up.normal(),
                "P0 == P1 second-triangle fallback");
        // Fully degenerate UVs: the normal-orthogonal fallback, never NaN.
        float[][] flatUv = {{0.5f, 0.5f}, {0.5f, 0.5f}, {0.5f, 0.5f}, {0.5f, 0.5f}};
        assertTangent(new float[]{0, 0, 1, 1},
                generalTangent(up.corners(), flatUv, up.normal()), up.normal(),
                "degenerate UVs, +Y normal");
        Face east = FACES[1];
        assertTangent(new float[]{0, 1, 0, 1},
                generalTangent(east.corners(), flatUv, east.normal()), east.normal(),
                "degenerate UVs, +X normal");
    }
}
