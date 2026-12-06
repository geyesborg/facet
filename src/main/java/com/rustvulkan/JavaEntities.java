/*
 * Copyright (c) 2026 Matthew
 * SPDX-License-Identifier: MIT
 */

package com.rustvulkan;

import java.util.HashMap;
import java.util.Map;

import com.rustvulkan.javagpu.EntityPipeline;

/**
 * Java-owned entity models. {@code EntityModels.matrixPose} is the single
 * emission point the Rust-fed capture already funnels every posed
 * {@code ModelRenderer} tree through; when the Java renderer presents, each
 * pose additionally evaluates here — same inputs, same composition the Rust
 * renderer performs (camera view · entity translation · renderer root · node
 * chain) — and the frame's nodes queue into {@link EntityPipeline}. Nothing
 * is serialized, versioned or delta-coded: the model geometry and the pose
 * are already in-process, so the wire machinery has nothing to do.
 *
 * <p>Model geometry registers once per model (the extracted quads are
 * immutable) and lives in the pipeline's persistent vertex store; a frame
 * costs one small draw record per visible node.
 */
public final class JavaEntities {
    private static EntityPipeline pipeline;

    // Frame camera state, captured where the terrain frame opens.
    private static final float[] PROJ = new float[16];
    private static final float[] MV = new float[16];
    private static final float[] FOG = new float[8];
    private static final float[] LIGHT0 = new float[4];
    private static final float[] LIGHT1 = new float[4];
    private static double viewX;
    private static double viewY;
    private static double viewZ;
    private static boolean frameOpen;

    // Vanilla's entity light directions (RenderHelper), normalized.
    private static final float L0X = 0.2F / 1.2041595F, L0Y = 1.0F / 1.2041595F, L0Z = -0.7F / 1.2041595F;
    private static final float L1X = -0.2F / 1.2041595F, L1Y = 1.0F / 1.2041595F, L1Z = 0.7F / 1.2041595F;

    /** Model id → per-node base vertex in the pipeline store (-1: no geometry). */
    private static final Map<Integer, int[]> REGISTERED = new HashMap<>();

    // Matrix scratch, reused per pose evaluation on the client thread.
    private static final float[] BASE = new float[16];
    private static final float[] TMP = new float[16];
    private static final float[][] COMPOSED = new float[256][];
    private static final boolean[] VISIBLE = new boolean[256];

    private JavaEntities() {
    }

    public static void attach(EntityPipeline target) {
        pipeline = target;
    }

    public static void detach() {
        pipeline = null;
        REGISTERED.clear();
    }

    public static boolean active() {
        return pipeline != null && JavaTerrain.enabled();
    }

    /** {@code JavaTerrain.beginLayer}: the same camera state the terrain frame
     * uses, plus the eye-space entity light directions. */
    public static void beginFrame(float[] proj, float[] mv, double x, double y, double z) {
        EntityPipeline target = pipeline;
        if (target == null) {
            return;
        }
        System.arraycopy(proj, 0, PROJ, 0, 16);
        System.arraycopy(mv, 0, MV, 0, 16);
        viewX = x;
        viewY = y;
        viewZ = z;
        FogCapture.snapshot(FOG);
        // The GL lights were positioned with the camera rotation live, so
        // their eye-space directions are the rotation applied to the constants.
        rotateLight(LIGHT0, mv, L0X, L0Y, L0Z);
        rotateLight(LIGHT1, mv, L1X, L1Y, L1Z);
        target.beginFrame(PROJ, LIGHT0, LIGHT1, FOG);
        frameOpen = true;
    }

    private static void rotateLight(float[] out, float[] mv, float x, float y, float z) {
        // Upper 3x3 of the column-major modelview; w=0 directions ignore translation.
        out[0] = mv[0] * x + mv[4] * y + mv[8] * z;
        out[1] = mv[1] * x + mv[5] * y + mv[9] * z;
        out[2] = mv[2] * x + mv[6] * y + mv[10] * z;
        out[3] = 0;
    }

    /** Captures a pose's texture if the Java renderer doesn't have it yet —
     * emission-time capture, the same rule the GUI paths follow. */
    public static void captureFor(int wireTexture) {
        if (pipeline != null) {
            int gl = com.rustvulkan.EntityTextures.glForHandle(wireTexture);
            if (gl > 0) {
                com.rustvulkan.javagpu.JavaTextures.captureRebinding(gl, 0);
            }
        }
    }

    /** {@code EntityModels.matrixPose}: one posed model instance. The body is
     * the wire-layout array — material block, then per node nine transform
     * floats and a visibility word — read directly, never serialized. */
    // Health counters for the probe summary: poses seen, node draws queued.
    private static int poses;
    private static int nodeDraws;
    private static int skippedNoFrame;

    public static String digest() {
        EntityPipeline target = pipeline;
        return "ent=" + poses + "/" + nodeDraws + (target == null ? ""
                : " gpu" + target.drawn() + " miss" + target.missing() + " ovf" + target.overflowed())
                + (skippedNoFrame > 0 ? " skip" + skippedNoFrame : "");
    }

    public static void pose(int modelId, java.util.List<EntityModels.Node> nodes, double x, double y, double z,
            float[] root, EntityModels.Material material, int[] body) {
        EntityPipeline target = pipeline;
        if (target == null || !frameOpen || nodes.size() > COMPOSED.length) {
            skippedNoFrame++;
            return;
        }
        poses++;
        // base = cameraView · T(position - eye) · root, Rust's exact composition.
        translation(TMP, (float) (x - viewX), (float) (y - viewY), (float) (z - viewZ));
        multiply(BASE, MV, TMP);
        multiply(TMP, BASE, root);
        System.arraycopy(TMP, 0, BASE, 0, 16);

        int[] vertices = REGISTERED.get(modelId);
        if (vertices == null) {
            vertices = register(target, nodes);
            REGISTERED.put(modelId, vertices);
        }

        int flags = material.flags();
        int shaderFlags = (flags & 16) != 0 ? 1 : 0; // GL lighting bit
        if ((flags & EntityDrawState.FOG) != 0) {
            shaderFlags |= 2;
        }
        int alphaFunc = (flags & 32) != 0 ? material.alphaFunc() : 519;
        float alphaRef = material.alphaRef();
        int cull = (flags & 1) != 0 ? 1 : 0;
        float[] color = material.color();
        float[] overlay = material.overlay();
        float[] lightmap = material.lightmap();

        for (int i = 0; i < nodes.size(); i++) {
            EntityModels.Node node = nodes.get(i);
            int at = EntityModels.BODY_MATERIAL_INTS + i * EntityModels.NODE_INTS;
            boolean visible = body[at + 9] != 0 && (node.parent() < 0 || VISIBLE[node.parent()]);
            VISIBLE[i] = visible;
            float[] local = localMatrix(TMP,
                    Float.intBitsToFloat(body[at]), Float.intBitsToFloat(body[at + 1]),
                    Float.intBitsToFloat(body[at + 2]), Float.intBitsToFloat(body[at + 3]),
                    Float.intBitsToFloat(body[at + 4]), Float.intBitsToFloat(body[at + 5]),
                    Float.intBitsToFloat(body[at + 6]), Float.intBitsToFloat(body[at + 7]),
                    Float.intBitsToFloat(body[at + 8]));
            float[] composed = COMPOSED[i];
            if (composed == null) {
                composed = COMPOSED[i] = new float[16];
            }
            if (node.parent() < 0) {
                multiply(composed, BASE, local);
            } else {
                multiply(composed, COMPOSED[node.parent()], local);
            }
            if (visible && vertices[i] >= 0) {
                nodeDraws++;
                target.draw(composed, color, overlay, lightmap[0], lightmap[1], alphaFunc, alphaRef, shaderFlags,
                        com.rustvulkan.EntityTextures.glForHandle(material.texture()), vertices[i],
                        node.quads().size(), cull);
            }
        }
    }

    /** Uploads a model's node quads once; per-node base vertex or -1. */
    private static int[] register(EntityPipeline target, java.util.List<EntityModels.Node> nodes) {
        int[] out = new int[nodes.size()];
        for (int i = 0; i < nodes.size(); i++) {
            java.util.List<float[]> quads = nodes.get(i).quads();
            if (quads.isEmpty()) {
                out[i] = -1;
                continue;
            }
            float[] flat = new float[quads.size() * 32];
            for (int q = 0; q < quads.size(); q++) {
                System.arraycopy(quads.get(q), 0, flat, q * 32, 32);
            }
            out[i] = target.addVertices(flat);
        }
        return out;
    }

    /** Column-major out = a · b, both 4x4 float[16]. out may alias neither. */
    private static void multiply(float[] out, float[] a, float[] b) {
        for (int c = 0; c < 4; c++) {
            for (int r = 0; r < 4; r++) {
                out[c * 4 + r] = a[r] * b[c * 4] + a[4 + r] * b[c * 4 + 1]
                        + a[8 + r] * b[c * 4 + 2] + a[12 + r] * b[c * 4 + 3];
            }
        }
    }

    private static void translation(float[] out, float x, float y, float z) {
        java.util.Arrays.fill(out, 0);
        out[0] = out[5] = out[10] = out[15] = 1;
        out[12] = x;
        out[13] = y;
        out[14] = z;
    }

    private static final float[] NODE = new float[16];

    /** T(xyz) · Rz · Ry · Rx · S — vanilla's part transform order, matching the
     * Rust renderer's {@code Transform::matrix} (EulerRot::ZYX, column scale). */
    private static float[] localMatrix(float[] scratch, float x, float y, float z,
            float rx, float ry, float rz, float sx, float sy, float sz) {
        float[] out = NODE;
        float cx = (float) Math.cos(rx), sxr = (float) Math.sin(rx);
        float cy = (float) Math.cos(ry), syr = (float) Math.sin(ry);
        float cz = (float) Math.cos(rz), szr = (float) Math.sin(rz);
        // R = Rz · Ry · Rx, column-major.
        // Ry·Rx first: columns of the product, then Rz applied on the left.
        float m00 = cy, m01 = sxr * syr, m02 = cx * syr;
        float m10 = 0, m11 = cx, m12 = -sxr;
        float m20 = -syr, m21 = sxr * cy, m22 = cx * cy;
        // R = Rz · (Ry · Rx): row-combine.
        float r00 = cz * m00 - szr * m10, r01 = cz * m01 - szr * m11, r02 = cz * m02 - szr * m12;
        float r10 = szr * m00 + cz * m10, r11 = szr * m01 + cz * m11, r12 = szr * m02 + cz * m12;
        float r20 = m20, r21 = m21, r22 = m22;
        // Scale the columns (R · S), translation in the last column.
        out[0] = r00 * sx; out[1] = r10 * sx; out[2] = r20 * sx; out[3] = 0;
        out[4] = r01 * sy; out[5] = r11 * sy; out[6] = r21 * sy; out[7] = 0;
        out[8] = r02 * sz; out[9] = r12 * sz; out[10] = r22 * sz; out[11] = 0;
        out[12] = x; out[13] = y; out[14] = z; out[15] = 1;
        return out;
    }

    /** Probe pass: the frame's entity nodes draw after the sky and before the
     * terrain — depth testing keeps opaque occlusion exact either way, and
     * vanilla draws translucent terrain after entities, so water covers them. */
    public static void draw(java.lang.foreign.MemorySegment pass) {
        EntityPipeline target = pipeline;
        if (target == null || !frameOpen) {
            return;
        }
        target.draw(pass, com.rustvulkan.javagpu.JavaTextures.viewFor(JavaTerrain.lightKey()));
        frameOpen = false;
    }

    /** The light key stays frame-open across a skipped present; the next
     * frame's begin resets the draw count, so nothing leaks. */
    public static void frameRendered() {
        frameOpen = false;
    }
}
