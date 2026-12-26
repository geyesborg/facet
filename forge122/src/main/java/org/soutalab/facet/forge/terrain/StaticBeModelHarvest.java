package org.soutalab.facet.forge.terrain;

import net.minecraft.client.model.ModelBox;
import net.minecraft.client.model.ModelRenderer;
import net.minecraft.client.model.PositionTextureVertex;
import net.minecraft.client.model.TexturedQuad;
import org.soutalab.facet.core.geometry.GeneralQuad;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;

/**
 * Extracts world-space quads from vanilla {@code ModelBase} part trees without touching
 * GL (#429 section 2 producer, PERF-BUG-HUNT C-3).
 *
 * <p>The extraction walks the <em>actual</em> model objects the vanilla tile-entity
 * renderers draw: every {@link ModelRenderer}'s {@code cubeList} holds {@link ModelBox}
 * instances whose {@code quadList} already carries the final textured quads - texture
 * offsets, mirror flips and box inflation applied at construction. Reading them (via
 * reflection over the one private field, with its SRG name as the production fallback)
 * means the harvested shape is the model's own, not a transcription of it. A part tree
 * is composed with the same transform rules {@code ModelRenderer.render(float)} applies:
 * the offset translation, then - for a part with any rotation angle - the rotation-point
 * translation followed by the Z, Y, X rotations in GL call order; a part with no angles
 * takes only its rotation-point translation. Children compose inside their parent's
 * transform, and hidden or non-shown parts prune their whole subtree, exactly as the
 * render does.
 *
 * <p>The caller supplies the renderer's own matrix chain (the {@code GlStateManager}
 * call sequence of the vanilla TESR, replayed through {@link Mat}) and the part list in
 * render order. Output positions are in the caller's frame - the producer builds the
 * chain relative to the block origin, so harvested positions are block-local and may
 * legitimately leave the [0, 1] cell (a large chest spans two cells, a dragon head's
 * lip reaches forward), exactly as the TESR's draw does.
 */
public final class StaticBeModelHarvest {

    private StaticBeModelHarvest() {
    }

    /** One harvested quad: 12 block-local position floats (4 corners x xyz), 8
     * sprite-local UV floats (4 corners x uv, fractions of the model's own texture),
     * and the packed face normal in {@code GeneralQuad.packNormal} form. */
    public record Quad(float[] positions, float[] uvs, int normalPacked) {
        Quad backFace() {
            float[] reversedPositions = new float[12];
            float[] reversedUvs = new float[8];
            for (int corner = 0; corner < 4; corner++) {
                System.arraycopy(positions, (3 - corner) * 3, reversedPositions, corner * 3, 3);
                System.arraycopy(uvs, (3 - corner) * 2, reversedUvs, corner * 2, 2);
            }
            // The TESR supplies the same model normal on both sides.
            return new Quad(reversedPositions, reversedUvs, normalPacked);
        }
    }

    /**
     * A minimal 4x4 matrix replaying GL's post-multiplied transform calls: each
     * operation post-multiplies the current matrix, so a sequence of calls composes
     * exactly as the same {@code GlStateManager} sequence does, and {@link #apply}
     * transforms a point by the composed matrix.
     */
    public static final class Mat {
        // Row-major storage, v' = M * v with v a column vector.
        private final float[] m = new float[16];

        public Mat() {
            m[0] = m[5] = m[10] = m[15] = 1.0f;
        }

        private Mat(float[] values) {
            System.arraycopy(values, 0, m, 0, 16);
        }

        public Mat copy() {
            return new Mat(m);
        }

        private Mat postMultiply(float[] op) {
            float[] r = new float[16];
            for (int row = 0; row < 4; row++) {
                for (int col = 0; col < 4; col++) {
                    float sum = 0.0f;
                    for (int k = 0; k < 4; k++) {
                        sum += m[row * 4 + k] * op[k * 4 + col];
                    }
                    r[row * 4 + col] = sum;
                }
            }
            System.arraycopy(r, 0, m, 0, 16);
            return this;
        }

        public Mat translate(double x, double y, double z) {
            return postMultiply(new float[]{
                    1, 0, 0, (float) x,
                    0, 1, 0, (float) y,
                    0, 0, 1, (float) z,
                    0, 0, 0, 1});
        }

        public Mat scale(double x, double y, double z) {
            return postMultiply(new float[]{
                    (float) x, 0, 0, 0,
                    0, (float) y, 0, 0,
                    0, 0, (float) z, 0,
                    0, 0, 0, 1});
        }

        /** GL rotation about the X axis; the angle is in radians (GlStateManager takes
         * degrees, the composition is identical). */
        public Mat rotateX(double radians) {
            float c = (float) Math.cos(radians);
            float s = (float) Math.sin(radians);
            return postMultiply(new float[]{
                    1, 0, 0, 0,
                    0, c, -s, 0,
                    0, s, c, 0,
                    0, 0, 0, 1});
        }

        public Mat rotateY(double radians) {
            float c = (float) Math.cos(radians);
            float s = (float) Math.sin(radians);
            return postMultiply(new float[]{
                    c, 0, s, 0,
                    0, 1, 0, 0,
                    -s, 0, c, 0,
                    0, 0, 0, 1});
        }

        public Mat rotateZ(double radians) {
            float c = (float) Math.cos(radians);
            float s = (float) Math.sin(radians);
            return postMultiply(new float[]{
                    c, -s, 0, 0,
                    s, c, 0, 0,
                    0, 0, 1, 0,
                    0, 0, 0, 1});
        }

        /** Transforms one point; the result is written into {@code out} at {@code off}. */
        public void apply(double x, double y, double z, float[] out, int off) {
            out[off] = (float) (m[0] * x + m[1] * y + m[2] * z + m[3]);
            out[off + 1] = (float) (m[4] * x + m[5] * y + m[6] * z + m[7]);
            out[off + 2] = (float) (m[8] * x + m[9] * y + m[10] * z + m[11]);
        }
    }

    private static volatile Field quadListField;

    private static TexturedQuad[] quadsOf(ModelBox box) {
        Field field = quadListField;
        if (field == null) {
            field = resolveQuadListField();
            quadListField = field;
        }
        try {
            return (TexturedQuad[]) field.get(box);
        } catch (IllegalAccessException e) {
            throw new IllegalStateException("ModelBox.quadList read failed", e);
        }
    }

    private static Field resolveQuadListField() {
        for (String name : new String[]{"quadList", "field_78254_i"}) {
            try {
                Field field = ModelBox.class.getDeclaredField(name);
                field.setAccessible(true);
                return field;
            } catch (NoSuchFieldException ignored) {
                // Try the next name form (dev MCP name, then production SRG name).
            }
        }
        throw new IllegalStateException("ModelBox.quadList not found under any known name");
    }

    /**
     * Harvests every quad of {@code parts} (in render order) under the base matrix
     * {@code base}, applying each part's own {@code ModelRenderer.render} transform at
     * the given {@code scale} (the TESRs all render at 1/16).
     */
    public static List<Quad> harvest(List<ModelRenderer> parts, Mat base, float scale) {
        List<Quad> out = new ArrayList<>();
        for (ModelRenderer part : parts) {
            harvestPart(part, base, scale, out);
        }
        return out;
    }

    /**
     * Appends the back face of every quad currently in {@code quads}, in the
     * same order, with a plain loop over the size captured before appending
     * (so appended back faces are not themselves re-processed) instead of a
     * stream pipeline per bake. Package-private for the producer's contract
     * tests.
     */
    static void addBackFaces(List<Quad> quads) {
        int original = quads.size();
        for (int i = 0; i < original; i++) {
            quads.add(quads.get(i).backFace());
        }
    }

    private static void harvestPart(ModelRenderer part, Mat parent, float scale, List<Quad> out) {
        if (part.isHidden || !part.showModel) {
            return;
        }
        Mat mat = parent.copy();
        mat.translate(part.offsetX, part.offsetY, part.offsetZ);
        boolean rotated = part.rotateAngleX != 0.0f || part.rotateAngleY != 0.0f
                || part.rotateAngleZ != 0.0f;
        if (rotated) {
            mat.translate(part.rotationPointX * scale, part.rotationPointY * scale,
                    part.rotationPointZ * scale);
            // ModelRenderer.render calls rotate Z, then Y, then X (GL post-multiplied).
            if (part.rotateAngleZ != 0.0f) {
                mat.rotateZ(part.rotateAngleZ);
            }
            if (part.rotateAngleY != 0.0f) {
                mat.rotateY(part.rotateAngleY);
            }
            if (part.rotateAngleX != 0.0f) {
                mat.rotateX(part.rotateAngleX);
            }
        } else if (part.rotationPointX != 0.0f || part.rotationPointY != 0.0f
                || part.rotationPointZ != 0.0f) {
            mat.translate(part.rotationPointX * scale, part.rotationPointY * scale,
                    part.rotationPointZ * scale);
        }
        for (ModelBox box : part.cubeList) {
            for (TexturedQuad quad : quadsOf(box)) {
                out.add(convert(quad, mat, scale));
            }
        }
        if (part.childModels != null) {
            for (ModelRenderer child : part.childModels) {
                harvestPart(child, mat, scale, out);
            }
        }
    }

    private static Quad convert(TexturedQuad quad, Mat mat, float scale) {
        float[] positions = new float[12];
        float[] uvs = new float[8];
        PositionTextureVertex[] vertices = quad.vertexPositions;
        for (int c = 0; c < 4; c++) {
            PositionTextureVertex vertex = vertices[c];
            mat.apply(vertex.vector3D.x * scale, vertex.vector3D.y * scale,
                    vertex.vector3D.z * scale, positions, c * 3);
            uvs[c * 2] = vertex.texturePositionX;
            uvs[c * 2 + 1] = vertex.texturePositionY;
        }
        // The face normal exactly as TexturedQuad.draw derives it, from the
        // transformed corners: normalize((v2 - v1) x (v0 - v1)).
        double ax = positions[0] - positions[3];
        double ay = positions[1] - positions[4];
        double az = positions[2] - positions[5];
        double bx = positions[6] - positions[3];
        double by = positions[7] - positions[4];
        double bz = positions[8] - positions[5];
        double nx = by * az - bz * ay;
        double ny = bz * ax - bx * az;
        double nz = bx * ay - by * ax;
        double length = Math.sqrt(nx * nx + ny * ny + nz * nz);
        int normalPacked;
        if (length > 1.0e-9) {
            normalPacked = GeneralQuad.packNormal(
                    (float) (nx / length), (float) (ny / length), (float) (nz / length));
        } else {
            normalPacked = GeneralQuad.packNormal(0.0f, 1.0f, 0.0f);
        }
        return new Quad(positions, uvs, normalPacked);
    }
}
