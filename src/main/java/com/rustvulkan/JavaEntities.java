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
    /** Model id → the model's node list, for frame poses (hands) that arrive
     * with only the id. */
    private static final Map<Integer, java.util.List<EntityModels.Node>> NODES = new HashMap<>();
    /** Flat item model id → per-tint-group quads (stride-8 float arrays). */
    private static final Map<Integer, float[][][]> ITEM_QUADS = new HashMap<>();
    /** Item model id → per-node base vertex in the pipeline store. */
    private static final Map<Integer, int[]> ITEM_BASES = new HashMap<>();

    // Buffered hand draws: composed modelview + material per node, replayed
    // into the pipeline when the hand pass opens (after the world, depth cleared).
    private static final float[][] HAND_MV = new float[64][];
    private static final float[][] HAND_COLOR = new float[64][];
    private static final float[][] HAND_OVERLAY = new float[64][];
    private static final float[] HAND_LU = new float[64];
    private static final float[] HAND_LV = new float[64];
    private static final int[] HAND_ALPHA_FUNC = new int[64];
    private static final float[] HAND_ALPHA_REF = new float[64];
    private static final int[] HAND_FLAGS = new int[64];
    private static final int[] HAND_TEXTURE = new int[64];
    private static final int[] HAND_SAMPLER = new int[64];
    private static final int[] HAND_BASE = new int[64];
    private static final int[] HAND_QUADS = new int[64];
    private static final int[] HAND_CULL = new int[64];
    private static final float[][] HAND_TEXMAT = new float[64][];
    private static final long[] HAND_KEY = new long[64];
    private static int handDraws;

    // Glowing-entity silhouettes for the outline mask (the vanilla outline
    // replay): flat team colour, texture alpha, no depth test - a glow shows
    // through walls. Drawn by drawOutlines in the probe's mask pass.
    private static final int MAX_OUTLINE = 1024;
    private static final float[][] OUTLINE_MV = new float[MAX_OUTLINE][];
    private static final float[][] OUTLINE_TEXMAT = new float[MAX_OUTLINE][];
    private static final float[] OUTLINE_COLOR = new float[MAX_OUTLINE * 4];
    private static final int[] OUTLINE_ALPHA_FUNC = new int[MAX_OUTLINE];
    private static final float[] OUTLINE_ALPHA_REF = new float[MAX_OUTLINE];
    private static final int[] OUTLINE_TEXTURE = new int[MAX_OUTLINE];
    private static final int[] OUTLINE_SAMPLER = new int[MAX_OUTLINE];
    private static final int[] OUTLINE_BASE = new int[MAX_OUTLINE];
    private static final int[] OUTLINE_QUADS = new int[MAX_OUTLINE];
    private static final int[] OUTLINE_CULL = new int[MAX_OUTLINE];
    private static final float[] outlineColor = {1.0F, 1.0F, 1.0F, 1.0F};
    private static final float[] WHITE = {1.0F, 1.0F, 1.0F, 1.0F};
    private static final float[] OUTLINE_SCRATCH = new float[4];
    private static final int[] NO_BLEND = {1, 0, 1, 0, 32774, 32774};
    private static int outlineDraws;

    /** The team colour of the entity whose outline poses come next (0xRRGGBB). */
    public static void outlineColor(int rgb) {
        outlineColor[0] = (rgb >> 16 & 255) / 255.0F;
        outlineColor[1] = (rgb >> 8 & 255) / 255.0F;
        outlineColor[2] = (rgb & 255) / 255.0F;
    }

    /** Whether the frame has silhouettes for the outline mask. */
    public static boolean outlineActive() {
        return pipeline != null && outlineDraws > 0;
    }

    /** The mask pass: every buffered silhouette in its team colour. The
     * overlay slot replaces the texture colour entirely (alpha 1), lighting
     * and fog are off, and depth always passes without writing. */
    public static void drawOutlines(java.lang.foreign.MemorySegment pass, java.lang.foreign.MemorySegment lightView) {
        EntityPipeline target = pipeline;
        if (target == null || outlineDraws == 0) {
            outlineDraws = 0;
            return;
        }
        target.beginFrame(PROJ, LIGHT0, LIGHT1, FOG);
        for (int i = 0; i < outlineDraws; i++) {
            System.arraycopy(OUTLINE_COLOR, i * 4, OUTLINE_SCRATCH, 0, 4);
            target.draw(OUTLINE_MV[i], WHITE, OUTLINE_SCRATCH, 240.0F, 240.0F, OUTLINE_ALPHA_FUNC[i],
                    OUTLINE_ALPHA_REF[i], 0, OUTLINE_TEXTURE[i], OUTLINE_BASE[i], OUTLINE_QUADS[i], OUTLINE_CULL[i],
                    OUTLINE_TEXMAT[i],
                    EntityPipeline.variantKey(OUTLINE_CULL[i] != 0, false, 519, false, NO_BLEND),
                    OUTLINE_SAMPLER[i]);
        }
        target.draw(pass, lightView);
        outlineDraws = 0;
    }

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

    /** {@code EntityModels.register}: the model's node list, so frame poses
     * (first-person hands) can resolve parents from the model id alone. */
    public static void modelRegistered(int id, java.util.List<EntityModels.Node> nodes) {
        NODES.put(id, nodes);
    }

    /** {@code ItemModels.register}: a flat item model's converted quads per
     * tint group — the hand's item geometry, registered into the pipeline
     * store lazily on first pose. */
    public static void itemRegistered(int id, int[] tints, java.util.Map<Integer, java.util.List<float[]>> groups) {
        float[][][] perGroup = new float[tints.length][][];
        for (int i = 0; i < tints.length; i++) {
            java.util.List<float[]> quads = groups.get(tints[i]);
            perGroup[i] = quads == null ? new float[0][] : quads.toArray(new float[0][]);
        }
        ITEM_QUADS.put(id, perGroup);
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
            shaderFlags |= (flags & EntityDrawState.FOG_BLACK) != 0 ? 2 | 4 : 2;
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
            if (visible && vertices[i] >= 0 && EntityCapture.outlining()) {
                // The glow replay: a silhouette for the outline mask, not a
                // scene draw. Buffered until the mask pass.
                if (outlineDraws < MAX_OUTLINE) {
                    int slot = outlineDraws++;
                    float[] mv = OUTLINE_MV[slot];
                    if (mv == null) {
                        mv = OUTLINE_MV[slot] = new float[16];
                    }
                    System.arraycopy(composed, 0, mv, 0, 16);
                    float[] tm = OUTLINE_TEXMAT[slot];
                    if (tm == null) {
                        tm = OUTLINE_TEXMAT[slot] = new float[16];
                    }
                    System.arraycopy(material.rawTex(), 0, tm, 0, 16);
                    System.arraycopy(outlineColor, 0, OUTLINE_COLOR, slot * 4, 4);
                    OUTLINE_ALPHA_FUNC[slot] = alphaFunc;
                    OUTLINE_ALPHA_REF[slot] = alphaRef;
                    OUTLINE_TEXTURE[slot] = com.rustvulkan.EntityTextures.glForHandle(material.texture());
                    OUTLINE_SAMPLER[slot] = material.sampler();
                    OUTLINE_BASE[slot] = vertices[i];
                    OUTLINE_QUADS[slot] = node.quads().size();
                    OUTLINE_CULL[slot] = cull;
                }
            } else if (visible && vertices[i] >= 0) {
                nodeDraws++;
                target.draw(composed, color, overlay, lightmap[0], lightmap[1], alphaFunc, alphaRef, shaderFlags,
                        com.rustvulkan.EntityTextures.glForHandle(material.texture()), vertices[i],
                        node.quads().size(), cull, material.rawTex(), keyFor(material, cull), material.sampler());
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

    /** {@code EntityModels.flatPose}: a world-space flat item model pose —
     * enchant glint redraws, item entities, item frames. Same composition as
     * {@link #pose} but keyed by flat model id with per-tint-group identity
     * transforms, so every group draws under the pose's base matrix. */
    public static void flatPose(int model, int entity, double x, double y, double z,
            float[] root, EntityModels.Material material, java.util.List<EntityModels.Transform> parts) {
        EntityPipeline target = pipeline;
        // Flat models redrawn by the glow replay would land in the scene a
        // second time; held items do not contribute to the silhouette yet.
        if (target == null || !frameOpen || EntityCapture.outlining()) {
            return;
        }
        int[] vertices = itemBases(target, model);
        if (vertices == null) {
            return;
        }
        translation(TMP, (float) (x - viewX), (float) (y - viewY), (float) (z - viewZ));
        multiply(BASE, MV, TMP);
        multiply(TMP, BASE, root);
        System.arraycopy(TMP, 0, BASE, 0, 16);

        int flags = material.flags();
        int shaderFlags = (flags & 16) != 0 ? 1 : 0;
        if ((flags & EntityDrawState.FOG) != 0) {
            shaderFlags |= (flags & EntityDrawState.FOG_BLACK) != 0 ? 2 | 4 : 2;
        }
        int alphaFunc = (flags & 32) != 0 ? material.alphaFunc() : 519;
        float alphaRef = material.alphaRef();
        int cull = (flags & 1) != 0 ? 1 : 0;
        float[] color = material.color();
        float[] overlay = material.overlay();
        float[] lightmap = material.lightmap();
        int gl = com.rustvulkan.EntityTextures.glForHandle(material.texture());
        for (int i = 0; i < parts.size() && i < vertices.length; i++) {
            if (!parts.get(i).visible() || vertices[i] < 0) {
                continue;
            }
            nodeDraws++;
            target.draw(BASE, color, overlay, lightmap[0], lightmap[1], alphaFunc, alphaRef, shaderFlags,
                    gl, vertices[i], itemQuadCount(model, vertices[i]), cull, material.rawTex(),
                    keyFor(material, cull), material.sampler());
        }
    }

    /** {@code EntityModels.framePose}: a frame-scoped pose outside the entity
     * pass — first-person hands. The entity id is {@code -1 - slot}; positions
     * are zero and the hand matrix chain supplies the whole transform. */
    public static void framePose(int model, int entity, float[] root, EntityModels.Material material,
            java.util.List<EntityModels.Transform> parts) {
        EntityPipeline target = pipeline;
        int slot = -1 - entity;
        if (target == null || slot < 0 || slot > 1 || handDraws + parts.size() > HAND_MV.length) {
            return;
        }
        JavaFirstPerson.Hand hand = JavaFirstPerson.hand(slot);
        if (!hand.present) {
            return;
        }
        // base = handMatrix · root, then the node chain exactly like the world path.
        float[] handMatrix = new float[16];
        JavaFirstPerson.matrix(hand, handMatrix);
        float[] base = new float[16];
        multiply(base, handMatrix, root);
        int[] vertices = itemBases(target, model);
        java.util.List<EntityModels.Node> nodes = null;
        if (vertices == null) {
            vertices = REGISTERED.get(model);
            nodes = NODES.get(model);
            if (vertices == null && nodes != null) {
                vertices = register(target, nodes);
                REGISTERED.put(model, vertices);
            }
        }
        if (vertices == null) {
            return;
        }

        int flags = material.flags();
        int shaderFlags = (flags & 16) != 0 ? 1 : 0;
        if ((flags & EntityDrawState.FOG) != 0) {
            shaderFlags |= (flags & EntityDrawState.FOG_BLACK) != 0 ? 2 | 4 : 2;
        }
        int alphaFunc = (flags & 32) != 0 ? material.alphaFunc() : 519;
        float alphaRef = material.alphaRef();
        int cull = (flags & 1) != 0 ? 1 : 0;
        float[] color = material.color();
        float[] overlay = material.overlay();
        float[] lightmap = material.lightmap();

        // Two passes like the world path: compose every node first (a hidden
        // parent's transform still carries its children), then emit the
        // chained-visible ones.
        boolean[] visible = new boolean[parts.size()];
        float[][] composed = new float[parts.size()][];
        for (int i = 0; i < parts.size(); i++) {
            EntityModels.Transform t = parts.get(i);
            float[] local = localMatrix(TMP, t.x(), t.y(), t.z(), t.rx(), t.ry(), t.rz(), t.sx(), t.sy(), t.sz());
            int parent = nodes != null && i < nodes.size() ? nodes.get(i).parent() : -1;
            composed[i] = new float[16];
            if (parent >= 0 && parent < i) {
                multiply(composed[i], composed[parent], local);
                visible[i] = t.visible() && visible[parent];
            } else {
                multiply(composed[i], base, local);
                visible[i] = t.visible();
            }
        }
        for (int i = 0; i < parts.size() && handDraws < HAND_MV.length; i++) {
            if (!visible[i] || i >= vertices.length || vertices[i] < 0) {
                continue;
            }
            int at = handDraws++;
            HAND_MV[at] = composed[i];
            HAND_COLOR[at] = color;
            HAND_OVERLAY[at] = overlay;
            HAND_LU[at] = lightmap[0];
            HAND_LV[at] = lightmap[1];
            HAND_ALPHA_FUNC[at] = alphaFunc;
            HAND_ALPHA_REF[at] = alphaRef;
            HAND_FLAGS[at] = shaderFlags;
            HAND_TEXTURE[at] = com.rustvulkan.EntityTextures.glForHandle(material.texture());
            HAND_SAMPLER[at] = material.sampler();
            HAND_BASE[at] = vertices[i];
            HAND_QUADS[at] = itemQuadCount(model, vertices[i]);
            HAND_CULL[at] = cull;
            float[] tm = HAND_TEXMAT[at];
            if (tm == null) {
                tm = HAND_TEXMAT[at] = new float[16];
            }
            System.arraycopy(material.rawTex(), 0, tm, 0, 16);
            HAND_KEY[at] = keyFor(material, cull);
        }
    }

    /** Pipeline variant key from the captured GL state: cull bit 1,
     * depth-test 2, depth-write 4, blend 8 in the material's flags. */
    private static long keyFor(EntityModels.Material material, int cull) {
        int f = material.flags();
        return com.rustvulkan.javagpu.EntityPipeline.variantKey(cull != 0, (f & 4) != 0,
                material.depth(), (f & 8) != 0, material.rawBlend());
    }

    /** Per-node base vertices for a flat item model, registering on first use. */
    private static int[] itemBases(EntityPipeline target, int model) {
        float[][][] groups = ITEM_QUADS.get(model);
        if (groups == null) {
            return null;
        }
        int[] bases = ITEM_BASES.get(model);
        if (bases != null) {
            return bases;
        }
        bases = new int[groups.length];
        for (int i = 0; i < groups.length; i++) {
            float[][] quads = groups[i];
            if (quads.length == 0) {
                bases[i] = -1;
                continue;
            }
            float[] flat = new float[quads.length * 32];
            for (int q = 0; q < quads.length; q++) {
                System.arraycopy(quads[q], 0, flat, q * 32, 32);
            }
            bases[i] = target.addVertices(flat);
        }
        ITEM_BASES.put(model, bases);
        return bases;
    }

    /** Quads behind a base vertex: grouped flat arrays are uniform per node,
     * recovered from the store registration maps. */
    private static int itemQuadCount(int model, int baseVertex) {
        float[][][] groups = ITEM_QUADS.get(model);
        if (groups != null) {
            int[] bases = ITEM_BASES.get(model);
            if (bases != null) {
                for (int i = 0; i < bases.length; i++) {
                    if (bases[i] == baseVertex) {
                        return groups[i].length;
                    }
                }
            }
        }
        // Entity models: the count was the node's own at registration time —
        // recovered from the node list.
        java.util.List<EntityModels.Node> nodes = NODES.get(model);
        if (nodes != null) {
            int[] bases = REGISTERED.get(model);
            if (bases != null) {
                for (int i = 0; i < bases.length; i++) {
                    if (bases[i] == baseVertex) {
                        return nodes.get(i).quads().size();
                    }
                }
            }
        }
        return 0;
    }

    /** Whether the frame produced any hand draws. */
    public static boolean handActive() {
        return handDraws > 0;
    }

    /** The hand pass, after the world with depth cleared: replays the buffered
     * hand nodes into the pipeline under the captured hand projection. The
     * projection of the main hand covers both — vanilla uses one projection
     * for the whole hand pass. */
    public static void drawHand(java.lang.foreign.MemorySegment pass, java.lang.foreign.MemorySegment lightView) {
        EntityPipeline target = pipeline;
        if (target == null || handDraws == 0) {
            handDraws = 0;
            return;
        }
        JavaFirstPerson.Hand hand = JavaFirstPerson.hand(0).present ? JavaFirstPerson.hand(0) : JavaFirstPerson.hand(1);
        target.beginFrame(hand.proj, LIGHT0, LIGHT1, FOG);
        for (int i = 0; i < handDraws; i++) {
            target.draw(HAND_MV[i], HAND_COLOR[i], HAND_OVERLAY[i], HAND_LU[i], HAND_LV[i],
                    HAND_ALPHA_FUNC[i], HAND_ALPHA_REF[i], HAND_FLAGS[i], HAND_TEXTURE[i], HAND_BASE[i],
                    HAND_QUADS[i], HAND_CULL[i], HAND_TEXMAT[i], HAND_KEY[i], HAND_SAMPLER[i]);
        }
        target.draw(pass, lightView);
        handDraws = 0;
        JavaFirstPerson.frameRendered();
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

    /** {@code JavaTerrain.endFrame}: the probe consumed the frame (presented
     * or skipped). Hand draws are buffered until {@link #drawHand}, which only
     * runs on presented frames; dropped here, or the hands of every skipped
     * frame replay on the next presented one (additive glint multiplied). */
    public static void endFrame() {
        frameOpen = false;
        handDraws = 0;
        outlineDraws = 0;
    }
}
